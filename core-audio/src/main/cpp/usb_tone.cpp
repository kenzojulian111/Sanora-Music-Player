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
ToneStats stats;

struct UsbfsOut {
    int fd;
    int endpoint = 0x03;
    bool music = false;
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
        return ioctl(fd, USBDEVFS_DISCARDURB, pool[i].urb) == 0 ? 0 : -errno;
    }

    int reap(ToneCompletion& result, int waitMs) const {
        pollfd pfd{fd, POLLOUT, 0};  // usbfs signals writable on completion, also after discard.
        if (poll(&pfd, 1, waitMs) < 0) return errno == EINTR ? 0 : -errno;
        usbdevfs_urb* urb = nullptr;
        if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &urb) < 0) {
            if (errno != EAGAIN && errno != EINTR) return -errno;
            return (pfd.revents & (POLLHUP | POLLERR | POLLNVAL)) ? -ENODEV : 0;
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
    return runWorker(UsbfsOut{fd, feed.endpoint, true}, feed, feed.cadence);
}

// Called by the monitor only, never by the realtime loop. See UsbToneCounters.
extern "C" JNIEXPORT jintArray JNICALL JNI_FN(usbToneStats)(JNIEnv* env, jobject) {
    const jint values[] = {stats.elapsedMs, stats.submitted, stats.completed, stats.errors,
        stats.cancelled, stats.xruns, stats.underruns, stats.pending, stats.fifo, stats.nice, stats.discardError,
        stats.event, stats.eventGapMs, stats.recoveries, stats.eventErrno, stats.affectedFrames,
        stats.lastSubmitMs, stats.lastCompleteMs};
    constexpr int size = sizeof(values) / sizeof(values[0]);
    auto result = env->NewIntArray(size);
    if (result) env->SetIntArrayRegion(result, 0, size, values);
    return result;
}
