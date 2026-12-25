#pragma once
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <poll.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <functional>
#include <thread>
#include <vector>

// Exact-rate packet framing for isochronous USB audio.
//
// A USB audio OUT endpoint consumes one packet per service interval (1 ms on
// full-speed, 125 us on high-speed). The source rate rarely divides evenly:
// 44100 Hz is 5.5125 frames per high-speed microframe. The sizer carries the
// fractional remainder to the next packet (Q16.16 phase accumulator), so the
// long-term average is exactly the nominal rate. It never upsamples or
// downsamples the audio itself; with no feedback it paces to the nominal
// rate, which is correct for synchronous endpoints.
//
// Asynchronous endpoints are driven by their DAC clock. Their explicit
// feedback endpoint reports how many frames the DAC actually consumed per
// reference interval (USB frame on FS, microframe on HS). updateFromFeedback
// converts that report to the same Q16.16 domain, auto-aligning the wire
// format once (devices in the wild use several: FS 10.14 in 3 bytes, HS
// 16.16 in 4 bytes, and HS 12.13-style encodings that are off by a power of
// two), then steers the packet cadence within a sanity clamp around nominal.
class IsoPacketSizer {
    uint32_t rate = 0, serviceRate = 0, referenceRate = 0;
    // Accumulate in exact rate-Hz Q16: nominal cadence sums to precisely the
    // source rate over any whole second. (Accumulating a truncated Q16
    // frames-per-packet instead loses up to a frame per second at 44.1kHz.)
    uint64_t acc = 0;
    uint64_t targetRateQ16 = 0;  // frames/second in Q16.16, feedback-steered
    int feedbackShift = 0;
    int feedbackCandidateShift = 0;
    int feedbackCandidateHits = 0;
    uint32_t feedbackRejected = 0;
    bool feedbackShiftLocked = false;
    uint64_t denom() const { return static_cast<uint64_t>(serviceRate) << 16; }
public:
    void resetFeedback() {
        feedbackShift = 0;
        feedbackCandidateShift = 0;
        feedbackCandidateHits = 0;
        feedbackRejected = 0;
        feedbackShiftLocked = false;
        if (rate) targetRateQ16 = static_cast<uint64_t>(rate) << 16;
    }
    uint32_t rejectedFeedbackCount() const { return feedbackRejected; }
    // packetsPerSecond: data packets per second (1000 FS, 8000>>shift HS).
    // referencePerSecond: feedback reference cadence (1000 FS, 8000 HS).
    // shift is retained for call-site symmetry; the rate-domain accumulator
    // makes the packet cadence independent of it.
    void configure(uint32_t sourceRate, uint32_t packetsPerSecond,
                   uint32_t referencePerSecond, uint32_t /*shift*/) {
        rate = sourceRate;
        serviceRate = packetsPerSecond;
        referenceRate = referencePerSecond;
        acc = 0;
        resetFeedback();
        targetRateQ16 = static_cast<uint64_t>(rate) << 16;
    }
    void configure(uint32_t sourceRate, uint32_t packetsPerSecond) {
        configure(sourceRate, packetsPerSecond, packetsPerSecond, 0);
    }
    uint32_t next() {
        if (!targetRateQ16 || !serviceRate) return 0;
        acc += targetRateQ16;
        const uint32_t frames = static_cast<uint32_t>(acc / denom());
        acc %= denom();
        return frames;
    }
    uint32_t peak() const {
        return targetRateQ16 && serviceRate
            ? static_cast<uint32_t>((targetRateQ16 + denom() - 1) / denom()) : 0;
    }
    uint32_t average() const {
        return targetRateQ16 && serviceRate ? static_cast<uint32_t>(targetRateQ16 / denom()) : 0;
    }
    bool configured() const { return rate && serviceRate; }
    // One explicit-feedback report. wireBytes is the payload length actually
    // received (3 on FS, 4 on HS). Values that cannot be aligned to within
    // the nominal rate's plausible clock error are ignored.
    void updateFromFeedback(uint32_t wireValue, uint32_t wireBytes) {
        if (!configured() || !wireValue) return;
        const uint64_t nominalRefQ16 = (static_cast<uint64_t>(rate) << 16) / referenceRate;
        uint64_t f = wireBytes == 3 ? (static_cast<uint64_t>(wireValue) << 2) : wireValue;
        if (!feedbackShiftLocked) {
            int shift = 0;
            while (f < nominalRefQ16 - nominalRefQ16 / 4 && shift < 24) { f <<= 1; shift++; }
            while (f > nominalRefQ16 + nominalRefQ16 / 2 && shift > -24) { f >>= 1; shift--; }
            const uint64_t lo = nominalRefQ16 * 95 / 100, hi = nominalRefQ16 * 105 / 100;
            if (!f || f < lo || f > hi) {
                feedbackRejected++;
                feedbackCandidateHits = 0;
                return;
            }
            if (feedbackCandidateHits > 0 && feedbackCandidateShift == shift) {
                feedbackCandidateHits++;
                if (feedbackCandidateHits >= 2) {
                    feedbackShift = shift;
                    feedbackShiftLocked = true;
                }
            } else {
                feedbackCandidateShift = shift;
                feedbackCandidateHits = 1;
            }
            // Apply valid in-range feedback immediately, but only lock the shift
            // after two consecutive agreeing reports.
            targetRateQ16 = f * referenceRate;
            return;
        } else if (feedbackShift >= 0) {
            f <<= feedbackShift;
        } else {
            f >>= -feedbackShift;
        }
        if (!f) { feedbackRejected++; return; }
        // A real DAC crystal is within a few hundred ppm; anything beyond a
        // few percent is a misaligned/garbled report, not a clock.
        const uint64_t lo = nominalRefQ16 * 95 / 100, hi = nominalRefQ16 * 105 / 100;
        if (f < lo || f > hi) { feedbackRejected++; return; }
        // f is frames per reference interval in Q16.16; scale to frames/sec.
        targetRateQ16 = f * referenceRate;
    }
    uint32_t nominalPerPacketQ16() const {
        return serviceRate ? static_cast<uint32_t>(((static_cast<uint64_t>(rate) << 16) / serviceRate)) : 0;
    }
    uint32_t measuredPerPacketQ16() const {
        return serviceRate ? static_cast<uint32_t>(targetRateQ16 / serviceRate) : 0;
    }
};

// Isochronous USB audio output through usbdevfs URBs.
//
// The Java USB host API cannot do isochronous transfers, so this drives the
// USBDEVFS URB ioctls on the file descriptor from
// UsbDeviceConnection.getFileDescriptor(). The Kotlin side claims the audio
// interface (detaching the kernel driver) and selects the alternate setting;
// this class paces packets at the exact source rate (steered by the explicit
// feedback endpoint when the device provides one) and pulls packed PCM from
// the decoder ring on a dedicated feeder thread.
//
// Lifecycle: every submitted URB is counted, and stop()/flush() discard all
// in-flight URBs and reap them (bounded) before they are resubmitted or the
// buffers are freed. The kernel must never be left holding a usercontext or
// buffer whose owner has been destroyed.
class UsbIsoSink {
public:
    static constexpr int kUrbs = 8;
    static constexpr int kPackets = 8;
    static constexpr int kFeedbackUrbs = 4;
    // Fills up to `frames` frames of packed PCM; returns how many it produced.
    using Pull = std::function<int(uint8_t*, uint32_t)>;

    UsbIsoSink() = default;
    ~UsbIsoSink() { close(); }
    UsbIsoSink(const UsbIsoSink&) = delete;
    UsbIsoSink& operator=(const UsbIsoSink&) = delete;

    const char* reason = "none";
    std::atomic<uint64_t> framesReaped{0};
    std::atomic<uint64_t> errors{0};
    std::atomic<uint64_t> shortPackets{0};
    std::atomic<bool> failed{false};
    bool highSpeed = false;

    bool open(int descriptor, int endpointAddress, uint32_t sourceRate, uint32_t channelCount,
              int bytesPerSample, int rawMaxPacketSize, int endpointInterval,
              int feedbackEndpointAddress = 0, int feedbackMaxPacketSize = 0) {
        close();
        submittedCount.store(0);
        reapedCount.store(0);
        failed.store(false);
        feedbackShiftLockedReset();
        fd = descriptor;
        endpoint = endpointAddress;
        feedbackEndpoint = feedbackEndpointAddress & 0xff;
        channels = channelCount;
        frameBytes = channels * static_cast<uint32_t>(std::max(0, bytesPerSample));
        if (fd < 0 || frameBytes == 0 || sourceRate == 0) {
            reason = "Invalid USB audio parameters";
            fd = -1;
            return false;
        }
        usbdevfs_connectinfo info{};
        if (ioctl(fd, USBDEVFS_CONNECTINFO, &info) < 0) {
            reason = "USBDEVFS_CONNECTINFO failed";
            fd = -1;
            return false;
        }
        // CONNECTINFO reports "slow" for low/full-speed buses. High-speed and
        // SuperSpeed schedule isochronous endpoints every 125 us microframe.
        highSpeed = info.slow == 0;
        const uint32_t shift = highSpeed ? static_cast<uint32_t>(std::min(3, std::max(0, endpointInterval - 1))) : 0;
        const uint32_t packetsPerSecond = highSpeed ? (8000u >> shift) : 1000u;
        const uint32_t referencePerSecond = highSpeed ? 8000u : 1000u;
        sizer.configure(sourceRate, packetsPerSecond, referencePerSecond, shift);
        // wMaxPacketSize bits 12:11 hold the additional high-speed transactions.
        const uint32_t base = static_cast<uint32_t>(rawMaxPacketSize) & 0x7ff;
        const uint32_t transactions = highSpeed ? 1u + ((static_cast<uint32_t>(rawMaxPacketSize) >> 11) & 0x3) : 1u;
        packetCapacity = base * transactions;
        if (packetCapacity == 0 || sizer.peak() * frameBytes > packetCapacity) {
            // Refuse instead of resampling: the source rate must fit exactly.
            reason = "Source rate does not fit the USB endpoint packet size";
            fd = -1;
            return false;
        }
        if (feedbackEndpoint) {
            feedbackPacketLength = std::min<uint32_t>(16, std::max<uint32_t>(3, static_cast<uint32_t>(feedbackMaxPacketSize)));
            if (!highSpeed) feedbackPacketLength = 3;
        }
        for (auto& u : urbs) {
            u.data.assign(static_cast<size_t>(kPackets) * packetCapacity, 0);
            u.urb.type = USBDEVFS_URB_TYPE_ISO;
            u.urb.endpoint = static_cast<unsigned char>(endpointAddress);
            u.urb.flags = USBDEVFS_URB_ISO_ASAP;
            u.urb.buffer = u.data.data();
            u.urb.number_of_packets = kPackets;
            u.urb.usercontext = &u;
        }
        for (auto& u : feedbackUrbs) {
            u.urb.type = USBDEVFS_URB_TYPE_ISO;
            u.urb.endpoint = static_cast<unsigned char>(feedbackEndpoint);
            u.urb.flags = USBDEVFS_URB_ISO_ASAP;
            u.urb.buffer = u.data.data();
            u.urb.number_of_packets = 1;
            u.urb.usercontext = &u;
        }
        // REAPURB hands back &wrapper.urb; the casts in loop() are only
        // sound while each wrapper starts with its urb. Fail loudly here
        // rather than corrupting memory if that ever stops being true.
        if (reinterpret_cast<void*>(&urbs[0]) != reinterpret_cast<void*>(&urbs[0].urb) ||
            reinterpret_cast<void*>(&feedbackUrbs[0]) != reinterpret_cast<void*>(&feedbackUrbs[0].urb)) {
            reason = "USB URB wrapper layout is unsafe";
            fd = -1;
            return false;
        }
        ready = true;
        reason = "none";
        return true;
    }

    bool start(Pull puller) {
        if (!ready || running.load(std::memory_order_acquire)) return false;
        pull = std::move(puller);
        framesReaped.store(0);
        errors.store(0);
        shortPackets.store(0);
        failed.store(false);
        submittedCount.store(0);
        reapedCount.store(0);
        return submitAll();
    }

    // Discard every in-flight URB and refill from the current ring position.
    // Used on seek: the caller has already gated the decoder, so the fresh
    // packets are silence until resume, exactly like flushing an AudioTrack.
    bool flush() {
        if (!ready || failed.load(std::memory_order_acquire)) return false;
        stop();
        if (reapedCount.load(std::memory_order_acquire) < submittedCount.load(std::memory_order_acquire)) {
            reason = "Timed out draining in-flight USB URBs";
            failed.store(true, std::memory_order_release);
            return false;
        }
        feedbackShiftLockedReset();
        return submitAll();
    }

    void stop() {
        const bool wasRunning = running.exchange(false, std::memory_order_acq_rel);
        const uint64_t submitted = submittedCount.load(std::memory_order_acquire);
        if (!wasRunning && !submitted) return;
        discardAll();
        if (worker.joinable()) worker.join();
        drainReaped(submitted);
    }

    void close() {
        stop();
        ready = false;
        pull = nullptr;
        fd = -1;
    }

private:
    // usbdevfs_urb MUST be the first member at offset 0: USBDEVFS_REAPURB
    // returns the address of the usbdevfs_urb passed to SUBMITURB, not the
    // usercontext value, so the completed pointer is cast back to the
    // wrapper. Any field in front of urb shifts that cast and corrupts
    // every access. Data vs feedback URBs are told apart by comparing the
    // returned pointer against the known urb addresses (see loop()).
    struct IsoUrb {
        usbdevfs_urb urb;
        // The kernel reads iso_frame_desc[] directly after usbdevfs_urb, so this
        // array must stay adjacent to it with no padding in between.
        usbdevfs_iso_packet_desc packets[kPackets];
        std::vector<uint8_t> data;
    };
    struct FeedbackUrb {
        usbdevfs_urb urb;
        usbdevfs_iso_packet_desc packet;
        std::array<uint8_t, 16> data{};
    };

    std::array<IsoUrb, kUrbs> urbs{};
    std::array<FeedbackUrb, kFeedbackUrbs> feedbackUrbs{};
    IsoPacketSizer sizer;
    Pull pull;
    std::thread worker;
    std::atomic<bool> running{false};
    std::atomic<uint64_t> submittedCount{0}, reapedCount{0};
    int fd = -1;
    int endpoint = 0;
    int feedbackEndpoint = 0;
    uint32_t feedbackPacketLength = 0;
    uint32_t channels = 0, frameBytes = 0, packetCapacity = 0;
    bool ready = false;
    bool primed = false;

    void feedbackShiftLockedReset() {
        primed = false;
        sizer.resetFeedback();
    }
public:
    uint32_t rejectedFeedback() const { return sizer.rejectedFeedbackCount(); }
private:

    bool submitData(IsoUrb& u) {
        if (ioctl(fd, USBDEVFS_SUBMITURB, &u.urb) < 0) {
            errors.fetch_add(1, std::memory_order_relaxed);
            return false;
        }
        submittedCount.fetch_add(1, std::memory_order_relaxed);
        return true;
    }
    bool submitFeedback(FeedbackUrb& u) {
        u.urb.buffer_length = static_cast<int>(feedbackPacketLength);
        u.urb.actual_length = 0;
        u.urb.error_count = 0;
        u.packet.length = feedbackPacketLength;
        u.packet.actual_length = 0;
        u.packet.status = 0;
        if (ioctl(fd, USBDEVFS_SUBMITURB, &u.urb) < 0) {
            errors.fetch_add(1, std::memory_order_relaxed);
            return false;
        }
        submittedCount.fetch_add(1, std::memory_order_relaxed);
        return true;
    }

    void discardAll() {
        if (fd < 0) return;
        for (auto& u : urbs) ioctl(fd, USBDEVFS_DISCARDURB, &u.urb);
        if (feedbackEndpoint) for (auto& u : feedbackUrbs) ioctl(fd, USBDEVFS_DISCARDURB, &u.urb);
    }

    // Reap discarded URBs until every submitted URB has come back (bounded).
    // DISCARDURB completes URBs promptly; the poll keeps this from spinning
    // or hanging if the device vanished mid-drain.
    void drainReaped(uint64_t target) {
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1000);
        while (reapedCount.load(std::memory_order_acquire) < target &&
               std::chrono::steady_clock::now() < deadline) {
            pollfd p{fd, POLLIN, 0};
            const int readyCount = poll(&p, 1, 50);
            if (readyCount > 0) {
                void* completed = nullptr;
                if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &completed) == 0)
                    reapedCount.fetch_add(1, std::memory_order_relaxed);
            } else if (readyCount < 0 && errno != EINTR) {
                break;
            }
        }
    }

    bool submitAll() {
        primed = false;
        for (auto& u : urbs) {
            refill(u, false);
            if (!submitData(u)) {
                reason = "USBDEVFS_SUBMITURB failed";
                failed.store(true, std::memory_order_release);
                discardAll();
                drainReaped(submittedCount.load(std::memory_order_acquire));
                return false;
            }
        }
        primed = true;
        if (feedbackEndpoint) {
            for (auto& u : feedbackUrbs) {
                if (!submitFeedback(u)) {
                    reason = "USBDEVFS_SUBMITURB feedback failed";
                    failed.store(true, std::memory_order_release);
                    discardAll();
                    drainReaped(submittedCount.load(std::memory_order_acquire));
                    return false;
                }
            }
        }
        running.store(true, std::memory_order_release);
        worker = std::thread([this] { loop(); });
        return true;
    }

    void refill(IsoUrb& u, bool countShort) {
        const uint32_t capacityFrames = packetCapacity / frameBytes;
        uint32_t offset = 0;
        for (int p = 0; p < kPackets; ++p) {
            uint32_t want = sizer.next();
            // Feedback steering is clamped near nominal, but never submit a
            // packet larger than the endpoint can carry.
            if (want > capacityFrames) want = capacityFrames;
            const uint32_t bytes = want * frameBytes;
            uint32_t got = 0;
            if (want && pull) got = static_cast<uint32_t>(std::max(0, pull(u.data.data() + offset, want)));
            if (got < want) {
                if (countShort) shortPackets.fetch_add(1, std::memory_order_relaxed);
                std::memset(u.data.data() + offset + got * frameBytes, 0, (want - got) * frameBytes);
            }
            u.urb.iso_frame_desc[p].length = bytes;
            u.urb.iso_frame_desc[p].actual_length = 0;
            u.urb.iso_frame_desc[p].status = 0;
            offset += bytes;
        }
        u.urb.buffer_length = static_cast<int>(offset);
        u.urb.error_count = 0;
    }

    void handleFeedback(FeedbackUrb& u) {
        if (u.urb.status != 0 || u.packet.status != 0 || u.packet.actual_length < 3) {
            errors.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        const uint32_t len = std::min<uint32_t>(u.packet.actual_length, 4);
        uint32_t wire = 0;
        for (uint32_t i = 0; i < len; ++i) wire |= static_cast<uint32_t>(u.data[i]) << (8 * i);
        wire &= len == 3 ? 0xffffffu : 0x0fffffffu;
        sizer.updateFromFeedback(wire, len);
    }

    void loop() {
        while (running.load(std::memory_order_acquire)) {
            void* completed = nullptr;
            if (ioctl(fd, USBDEVFS_REAPURB, &completed) < 0) {
                if (errno == EINTR) continue;
                if (!running.load(std::memory_order_acquire)) break;
                reason = "USBDEVFS_REAPURB failed";
                errors.fetch_add(1, std::memory_order_relaxed);
                failed.store(true, std::memory_order_release);
                break;
            }
            reapedCount.fetch_add(1, std::memory_order_relaxed);
            // REAPURB returns the usbdevfs_urb address given to SUBMITURB.
            // With urb at offset 0 that address is also the wrapper's, and
            // feedback URBs are identified by pointer equality with the
            // known feedback set — never by reading wrapper fields through
            // it before the comparison.
            FeedbackUrb* feedback = nullptr;
            for (auto& fb : feedbackUrbs) {
                if (static_cast<void*>(&fb.urb) == completed) { feedback = &fb; break; }
            }
            if (feedback) {
                handleFeedback(*feedback);
                if (!running.load(std::memory_order_acquire)) break;
                if (!submitFeedback(*feedback)) {
                    failed.store(true, std::memory_order_release);
                    break;
                }
                continue;
            }
            auto* u = static_cast<IsoUrb*>(completed);
            if (u->urb.status != 0 && u->urb.status != -EXDEV) {
                // -ESHUTDOWN/-ENODEV and friends mean the device is going away.
                errors.fetch_add(1, std::memory_order_relaxed);
                if (u->urb.status == -ENODEV || u->urb.status == -ESHUTDOWN || u->urb.status == -ECONNRESET) {
                    failed.store(true, std::memory_order_release);
                    break;
                }
            } else {
                uint32_t played = 0;
                for (int p = 0; p < kPackets; ++p) {
                    const auto& desc = u->urb.iso_frame_desc[p];
                    if (desc.status == 0) played += desc.actual_length / frameBytes;
                    else errors.fetch_add(1, std::memory_order_relaxed);
                }
                framesReaped.fetch_add(played, std::memory_order_relaxed);
            }
            if (!running.load(std::memory_order_acquire)) break;
            refill(*u, true);
            if (!submitData(*u)) {
                failed.store(true, std::memory_order_release);
                break;
            }
        }
    }
};
