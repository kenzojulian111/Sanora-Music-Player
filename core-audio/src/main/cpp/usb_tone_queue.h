#pragma once

#include "usb_tone_generator.h"
#include <atomic>
#include <cerrno>

namespace sonora::uac {

// One native worker owns the queue. Only stop/detach and telemetry cross threads.
static_assert(std::atomic<int>::is_always_lock_free);
struct ToneStats {
    std::atomic<int> stop{0};  // 0=running, 1=fade and drain, 2=device detached
    std::atomic<int> submitted{0}, completed{0}, errors{0}, cancelled{0};
    std::atomic<int> elapsedMs{0}, xruns{0}, underruns{0}, pending{0};
    std::atomic<int> fifo{0}, nice{0}, discardError{0};

    void reset() {
        stop = submitted = completed = errors = cancelled = elapsedMs = 0;
        xruns = underruns = pending = fifo = nice = discardError = 0;
    }
};

constexpr int kToneSlots = 8;
constexpr int kTonePackets = 8;
struct ToneCompletion {
    int slot = -1;
    int status = 0;
    bool cancelled = false;
    bool underrun = false;
};

// Transport::reap returns 1 for an owned completion, 0 for no progress or a
// negative errno. No allocation, blocking reap, logging or JNI on this path.
template<class Transport>
int runToneQueue(Transport& io, ToneGenerator& tone, ToneStats& stats) {
    int packets[kToneSlots]{};
    int pending = 0;
    const auto start = io.nowMs();
    auto lastProgress = start;
    auto deadline = start + 62000;
    bool stopping = false;
    auto accept = [&](const ToneCompletion& c) {
        if (c.slot < 0 || c.slot >= kToneSlots || !packets[c.slot]) {
            ++stats.errors;
            return -EINVAL;
        }
        const int count = packets[c.slot];
        packets[c.slot] = 0;
        stats.pending = --pending;
        if (c.cancelled) {
            ++stats.cancelled;
            return c.status ? c.status : -EIO;
        }
        if (c.status || c.underrun) {
            ++stats.errors;
            ++stats.xruns;
            if (c.underrun) ++stats.underruns;
            return c.status ? c.status : -EIO;
        }
        ++stats.completed;
        stats.elapsedMs += count;  // Exactly one completed FS packet per millisecond.
        return 0;
    };
    auto stream = [&]() -> int {
        for (;;) {
            const int request = stats.stop.load();
            if (request == 2) return -ENODEV;
            const auto now = io.nowMs();
            if (request && !stopping) {
                stopping = true;
                tone.requestStop();
                deadline = now + 350;  // 64 ms queued + 20 ms fade and scheduling margin
            }
            if (now >= deadline || now - lastProgress >= 300) {
                ++stats.xruns;
                ++stats.underruns;
                return -ETIMEDOUT;
            }
            for (int i = 0; i < kToneSlots && !tone.done(); ++i) {
                if (packets[i]) continue;
                int count = 0;
                uint8_t* dst = io.buffer(i);
                while (count < kTonePackets && !tone.done()) {
                    if (tone.renderPacket(dst) != ToneGenerator::kPacketBytes) return -EINVAL;
                    dst += ToneGenerator::kPacketBytes;
                    ++count;
                }
                const int signal = stats.stop.load();
                if (signal == 2) return -ENODEV;
                if (signal && !stats.submitted.load()) return 0;  // Stop raced initial render.
                const int rc = io.submit(i, count);
                if (rc < 0) { ++stats.errors; return rc; }
                packets[i] = count;
                ++stats.submitted;
                stats.pending = ++pending;
            }
            if (!pending) return 0;  // Normal stop always plays the last fade packet.
            ToneCompletion c;
            const int reaped = io.reap(c, 5);
            if (reaped < 0) { ++stats.errors; return reaped; }
            if (!reaped) continue;
            const int status = accept(c);
            if (status < 0) return status;
            const auto finishedAt = io.nowMs();
            // A delayed worker may reap an intact URB after the *whole* queue
            // has run dry. Never restart at steady gain across such a gap.
            if (!tone.done() && finishedAt - lastProgress > kToneSlots * kTonePackets) {
                ++stats.xruns;
                ++stats.underruns;
                return -ETIMEDOUT;
            }
            lastProgress = finishedAt;
        }
    };

    const int result = stream();
    if (pending) {
        // Every live slot gets a discard attempt, including after a partial prime.
        // A completed URB may win the race. Only a reap confirms cancellation.
        const auto until = io.nowMs() + 150;
        for (int i = 0; i < kToneSlots; ++i) if (packets[i]) {
            const int rc = io.discard(i);
            if (rc < 0 && rc != -EINVAL && !stats.discardError.load()) stats.discardError = rc;
        }
        while (pending && io.nowMs() < until) {
            ToneCompletion c;
            const int rc = io.reap(c, 5);
            if (rc < 0) break;
            if (rc == 1) accept(c);
        }
    }
    // Any unreapable slots stay allocated through UsbDeviceConnection.close().
    return result;
}

}  // namespace sonora::uac
