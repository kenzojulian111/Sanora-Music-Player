#include <jni.h>
#include <chrono>
#include <new>
#include <poll.h>
#include <sched.h>
#include <sys/resource.h>
#include "usb_speed.h"
#include "usb_tone_queue.h"
#include "usb_music_feed.h"

// U4 and U7 share a single exclusive pool. Android owns the FD through close.
namespace {
using namespace sonora::uac;
struct Slot {
    alignas(usbdevfs_urb) unsigned char storage[sizeof(usbdevfs_urb) +
        kMaxPackets * sizeof(usbdevfs_iso_packet_desc)]{};
    uint8_t samples[kTransferBytes]{};
    unsigned lengths[kMaxPackets]{};
    usbdevfs_urb* const urb = new (storage) usbdevfs_urb{};
};

// The process-wide USB test mutex covers reset, run, cleanup and FD close.
// A disconnected kernel may stop accepting reaps. Keep the entire pool alive
// even in that case, with no reuse until the previous FD has been closed.
Slot pool[kMusicSlots];
struct FeedbackSlot {
    alignas(usbdevfs_urb) unsigned char storage[sizeof(usbdevfs_urb) +
        FeedbackPlan::maxPackets * sizeof(usbdevfs_iso_packet_desc)]{};
    uint8_t samples[4 * FeedbackPlan::maxPackets]{};
    usbdevfs_urb* const urb = new (storage) usbdevfs_urb{};
};
FeedbackSlot inPool[FeedbackQueue::depth];
ToneStats stats;

struct UsbfsOut {
    int fd;
    int endpoint = 0x03;
    bool music = false;
    FeedbackQueue* feedback = nullptr;
    MusicFeed* feed = nullptr;
    static void setLength(int i, int packet, int bytes) {
        pool[i].lengths[packet] = static_cast<unsigned>(bytes);
    }
    static int64_t nowMs() {
        using namespace std::chrono;
        return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
    }
    static uint8_t* buffer(int i) { return pool[i].samples; }

    int submit(int i, int packets) const {
        auto* urb = pool[i].urb;
        *urb = {};
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = static_cast<unsigned char>(endpoint);
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->number_of_packets = packets;
        urb->buffer = buffer(i);
        for (int j = 0; j < packets; ++j) {
            const unsigned bytes = music ? pool[i].lengths[j] : ToneGenerator::kPacketBytes;
            urb->iso_frame_desc[j] = {bytes, 0, 0};
            urb->buffer_length += bytes;
        }
        return ioctl(fd, USBDEVFS_SUBMITURB, urb) == 0 ? 0 : -errno;
    }

    int discard(int i) const {
        if (feedback) feedback->stop();
        return ioctl(fd, USBDEVFS_DISCARDURB, pool[i].urb) == 0 ? 0 : -errno;
    }

    int submitIn(int slot, FeedbackPlan plan) const {
        auto* urb = inPool[slot].urb;
        *urb = {};
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = static_cast<unsigned char>(plan.endpoint);
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->number_of_packets = plan.packets();
        urb->buffer = inPool[slot].samples;
        urb->buffer_length = plan.width * urb->number_of_packets;
        for (int i = 0; i < urb->number_of_packets; ++i) {
            urb->iso_frame_desc[i] = {static_cast<unsigned>(plan.width), 0, 0};
        }
        return ioctl(fd, USBDEVFS_SUBMITURB, urb) == 0 ? 0 : -errno;
    }

    int discardIn(int slot) const {
        return ioctl(fd, USBDEVFS_DISCARDURB, inPool[slot].urb) == 0 ? 0 : -errno;
    }

    int acceptIn(int slot, const usbdevfs_urb& urb, int64_t now) const {
        if (!feedback->returned(slot)) return feedback->failure(-EPROTO);
        if (feedback->closing()) return 0;
        if (urb.status == -ENODEV || urb.status == -ESHUTDOWN) return feedback->failure(urb.status);
        if (urb.number_of_packets != feedback->plan.packets()) return feedback->failure(-EPROTO);
        const int width = feedback->plan.width;
        for (int j = 0; j < urb.number_of_packets; ++j) {
            const auto& p = urb.iso_frame_desc[j];
            const int status = urb.status ? urb.status : static_cast<int>(p.status);
            if (status == -ENODEV || status == -ESHUTDOWN) return feedback->failure(status);
            // usbfs leaves short packets in fixed-size slots. Never read padding.
            feedback->clock.accept(status, inPool[slot].samples + j * width,
                                   static_cast<int>(p.actual_length), now);
        }
        feed->setFeedback(feedback->clock.rateHz());
        if (stats.stop.load() >= 2) return 0;
        return feedback->submit(*this, slot);
    }

    int reap(ToneCompletion& result, int waitMs) const {
        pollfd pfd{fd, POLLOUT, 0};  // usbfs signals writable on completion, also after discard.
        if (poll(&pfd, 1, waitMs) < 0) return errno == EINTR ? 0 : -errno;
        const auto now = nowMs();
        if (feedback && !feedback->closing()) {
            feedback->clock.expire(now);
            feed->setFeedback(feedback->clock.rateHz());
        }
        usbdevfs_urb* urb = nullptr;
        if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &urb) < 0) {
            if (errno != EAGAIN && errno != EINTR) return -errno;
            return (pfd.revents & (POLLHUP | POLLERR | POLLNVAL)) ? -ENODEV : 0;
        }
        if (feedback) {
            for (int i = 0; i < FeedbackQueue::depth; ++i) {
                if (urb == inPool[i].urb) return acceptIn(i, *urb, now);
            }
        }
        const int slots = music ? kMusicSlots : kToneSlots;
        for (int i = 0; i < slots; ++i) if (pool[i].urb == urb) result.slot = i;
        if (result.slot < 0 || urb->number_of_packets < 1 || urb->number_of_packets > kMaxPackets) return -EPROTO;
        result.status = urb->status;
        if (urb->status == -ENOENT || urb->status == -ECONNRESET || urb->status == -ESHUTDOWN || urb->status == -ENODEV) {
            result.cancelled = true;
            return 1;
        }
        for (int i = 0; i < urb->number_of_packets; ++i) {
            const auto& packet = urb->iso_frame_desc[i];
            if (packet.status && !result.status) result.status = static_cast<int>(packet.status);
            if (packet.actual_length < packet.length) result.underrun = true;
        }
        if (urb->error_count && !result.status) result.status = -EIO;
        return 1;
    }
};
}  // namespace

#define JNI_FN(name) Java_com_sonora_core_audio_NativeEngine_##name
extern "C" JNIEXPORT void JNICALL JNI_FN(usbToneReset)(JNIEnv*, jobject) {
    stats.reset();
}

extern "C" JNIEXPORT void JNICALL JNI_FN(usbToneStop)(JNIEnv*, jobject, jboolean detach) {
    if (detach) stats.stop.store(2);
    else {
        int running = 0;
        stats.stop.compare_exchange_strong(running, 1);  // Never downgrade detach to fade.
    }
}

extern "C" JNIEXPORT void JNICALL JNI_FN(usbMusicAbortDrain)(JNIEnv*, jobject) {
    stats.abortDrain();
}

template<class Generator>
static int runWorker(UsbfsOut out, Generator& generator, int cadence) {
    // Dedicated single-use worker. Android normally denies FIFO to apps.
    sched_param priority{};
    priority.sched_priority = 1;
    const bool fifo = sched_setscheduler(0, SCHED_FIFO, &priority) == 0;
    if (fifo) stats.fifo = 1;
    else {
        stats.fifo = -errno;
        stats.nice = setpriority(PRIO_PROCESS, 0, -19) == 0 ? 1 : -errno;
    }
    const int rc = runIsoQueue(out, generator, stats, cadence);
    if (fifo) {
        priority.sched_priority = 0;
        sched_setscheduler(0, SCHED_OTHER, &priority);
    }
    return rc;
}

extern "C" JNIEXPORT jint JNICALL JNI_FN(usbToneRun)(JNIEnv*, jobject, jint fd, jint gainDb) {
    if (fd < 0 || (gainDb != -40 && gainDb != -35 && gainDb != -30)) return -EINVAL;
    ToneGenerator tone{gainDb};
    return runWorker(UsbfsOut{fd}, tone, ToneGenerator::kPacketsPerSecond);
}

int sonora::uac::runMusic(int fd, MusicFeed& feed) {
    UsbfsOut io{fd, feed.endpoint, true};
    if (!feed.feedback.endpoint) return runWorker(io, feed, feed.cadence);
    FeedbackQueue feedback(feed.feedback, feed.nominalRate, stats.feedback, io.nowMs());
    io.feedback = &feedback;
    io.feed = &feed;
    int rc = 0;
    for (int i = 0; i < FeedbackQueue::depth && !stats.stop.load(); ++i) {
        rc = feedback.submit(io, i);
        if (rc < 0) break;
    }
    if (!rc) rc = runWorker(io, feed, feed.cadence);
    // No outstanding URB contains a pointer to a stack object. Unreapable
    // IN storage stays alive through FD close, just like the OUT buffer pool.
    const auto deadline = io.nowMs() + 100;
    feedback.cancel(io);
    while (stats.feedback.pending && io.nowMs() < deadline) {
        ToneCompletion unused;
        const int result = io.reap(unused, 5);
        if (result < 0) {
            feedback.failure(result);
            if (!rc) rc = result;
            break;
        }
    }
    if (!rc && stats.feedback.pending) {
        rc = feedback.failure(-ETIMEDOUT);
        stats.event = static_cast<int>(IsoEvent::StopDeadline);
        stats.eventErrno = ETIMEDOUT;
    } else if (rc && stats.feedback.lastErrno == -rc) {
        stats.event = static_cast<int>(rc == -ENODEV || rc == -ESHUTDOWN ? IsoEvent::Detached : IsoEvent::Feedback);
        stats.eventErrno = -rc;
    }
    return rc;
}

// Called by the monitor only, never by the realtime loop. See UsbToneCounters.
extern "C" JNIEXPORT jintArray JNICALL JNI_FN(usbToneStats)(JNIEnv* env, jobject) {
    // Sample counters once in reverse publication order before splitting for JNI.
    const uint64_t timeline = stats.timelineFrames.load();
    const uint64_t completed = stats.completedFrames.load();
    const uint64_t discarded = stats.discardedFrames.load();
    const uint64_t submitted = stats.submittedFrames.load();
    const jint values[] = {stats.elapsedMs, stats.submitted, stats.completed, stats.errors,
        stats.cancelled, stats.xruns, stats.underruns, stats.pending, stats.fifo, stats.nice, stats.discardError,
        stats.event, stats.eventGapMs, stats.recoveries, stats.eventErrno, stats.affectedFrames,
        stats.lastSubmitMs, stats.lastCompleteMs,
        static_cast<jint>(submitted), static_cast<jint>(submitted >> 32),
        static_cast<jint>(completed), static_cast<jint>(completed >> 32),
        static_cast<jint>(discarded), static_cast<jint>(discarded >> 32),
        static_cast<jint>(timeline), static_cast<jint>(timeline >> 32),
        stats.feedback.submitted, stats.feedback.returned, stats.feedback.pending, stats.feedback.invalid,
        stats.feedback.losses, stats.feedback.recoveries, stats.feedback.rateMilliHz, stats.feedback.lastErrno,
        kMusicSlots, kMusicUrbMs};
    constexpr int size = sizeof(values) / sizeof(values[0]);
    auto result = env->NewIntArray(size);
    if (result) env->SetIntArrayRegion(result, 0, size, values);
    return result;
}
