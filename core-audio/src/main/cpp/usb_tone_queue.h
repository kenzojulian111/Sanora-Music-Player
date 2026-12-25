#pragma once

#include "usb_tone_generator.h"
#include "usb_feedback.h"
#include <atomic>
#include <cerrno>
#include <cstdint>
#include <limits>
#include <type_traits>

namespace sonora::uac {

// Stable values shared with DirectUsbSink through usbToneStats[11..15].
enum class IsoEvent {
    None = 0, LateCompletion = 1, NoProgress = 2, StopDeadline = 3, Submit = 4,
    Reap = 5, Completion = 6, Detached = 7, Render = 8, RecoveryExhausted = 9, Feedback = 10,
};

#ifdef ESHUTDOWN
constexpr int kUsbShutdown = ESHUTDOWN;
#else
constexpr int kUsbShutdown = 108;  // Linux usbfs errno in the Windows simulator.
#endif

// One native worker owns the queue. Only stop/detach and telemetry cross threads.
static_assert(std::atomic<int>::is_always_lock_free);
struct ToneStats {
    FeedbackStats feedback;
    std::atomic<int> stop{0};  // 0=running, 1=fade and drain, 2=device detached, 3=drain expired
    std::atomic<int> submitted{0}, completed{0}, errors{0}, cancelled{0};
    std::atomic<int> elapsedMs{0}, xruns{0}, underruns{0}, pending{0};
    std::atomic<int> fifo{0}, nice{0}, discardError{0};
    std::atomic<int> event{0}, eventGapMs{0}, recoveries{0}, eventErrno{0}, affectedFrames{0};

    // Monotonic time since this queue started, independent of the PCM clock.
    std::atomic<int> lastSubmitMs{-1}, lastCompleteMs{-1};

    // Source frames, excluding zero fill, lookahead and packet padding.
    static_assert(std::atomic<uint64_t>::is_always_lock_free);
    std::atomic<uint64_t> submittedFrames{0}, completedFrames{0}, discardedFrames{0}, timelineFrames{0};

    void abortDrain() {
        // Only escalate a requested Stop. A simultaneous physical detach always wins.
        int draining = 1;
        stop.compare_exchange_strong(draining, 3);
    }

    void reset() {
        feedback.reset();
        stop = submitted = completed = errors = cancelled = elapsedMs = 0;
        xruns = underruns = pending = fifo = nice = discardError = 0;
        event = eventGapMs = recoveries = eventErrno = affectedFrames = 0;
        lastSubmitMs = lastCompleteMs = -1;
        submittedFrames = completedFrames = discardedFrames = timelineFrames = 0;
    }
};

constexpr int kToneSlots = 8;
// A/B tuning for music only. Keep the U4 proof and its 8 ms batches unchanged.
constexpr int kMusicSlots = 16;
constexpr int kMusicUrbMs = 8;
static_assert(kMusicSlots <= 16 && kMusicUrbMs >= 1 && kMusicUrbMs <= 8);
constexpr int kTonePackets = 8;
static_assert(kMusicSlots >= kToneSlots);
// Up to one 8 ms transfer at 8,000 packets/s. Even at 192 kHz stereo
// with 4-byte subslots it fits in 12,288 bytes plus fractional carry.
constexpr int kMaxPackets = 64;
constexpr int kTransferBytes = 16 * 1024;
struct ToneCompletion {
    int slot = -1;
    int status = 0;
    bool cancelled = false;
    bool underrun = false;
};

// Transport::reap returns 1 for an owned completion, 0 for no progress or a
// negative errno. No allocation, blocking reap, logging or JNI on this path.
template<class Transport, class Generator, bool music = !std::is_same_v<Generator, ToneGenerator>>
int runIsoQueue(Transport& io, Generator& tone, ToneStats& stats, int cadence) {
    if (cadence < 1000 || cadence > 8000 || cadence % 1000 != 0) return -EINVAL;
    constexpr int slots = music ? kMusicSlots : kToneSlots;
    constexpr int watchdogMs = 300;
    constexpr int batchMs = music ? kMusicUrbMs : kTonePackets;
    const int batch = batchMs * cadence / 1000;
    int packets[slots]{};
    uint64_t frames[slots]{};
    uint64_t elapsedPackets = 0;
    int pending = 0;
    const auto start = io.nowMs();
    const auto relativeMs = [start](int64_t now) {
        return static_cast<int>(std::min<int64_t>(now - start, std::numeric_limits<int>::max()));
    };
    auto lastProgress = start;
    int64_t deadline = music ? std::numeric_limits<int64_t>::max() : start + 62000;
    bool stopping = false;
    bool drainingGap = false, protocolError = false;
    int rendererMisses = 0, rendererRecoveries = 0, stableCompletions = slots;
    int consecutiveGaps = 0;
    // At most one fully rendered slot may be held back for re-priming. It
    // stays in the existing pool and cannot be reaped or overwritten.
    struct Staged { uint8_t* data = nullptr; int slot = 0, count = 0, length = 0; } staged;
    int64_t drainDeadline = std::numeric_limits<int64_t>::max();
    uint64_t skippedFrames = 0;
    auto report = [&](IsoEvent event, int rc) {
        const int signal = stats.stop.load();
        if (rc == -ENODEV || rc == -kUsbShutdown || signal == 2) {
            event = IsoEvent::Detached;
            if (rc != -kUsbShutdown) rc = -ENODEV;
        } else if (music && (signal == 3 || (rc == -ETIMEDOUT &&
                   (stopping || signal == 1 || (tone.done() && !staged.data))))) {
            event = IsoEvent::StopDeadline;
            rc = -ETIMEDOUT;
        }
        const int64_t gap = io.nowMs() - lastProgress;
        stats.eventGapMs = static_cast<int>(std::min<int64_t>(gap, std::numeric_limits<int>::max()));
        stats.eventErrno = rc < 0 ? -rc : rc;
        stats.event = static_cast<int>(event);
        return rc;
    };
    auto accept = [&](const ToneCompletion& c, int64_t finishedAt) {
        if (c.slot < 0 || c.slot >= slots || !packets[c.slot]) {
            ++stats.errors;
            return -EINVAL;
        }
        const int count = packets[c.slot];
        packets[c.slot] = 0;
        stats.pending = --pending;
        if constexpr (music) {
            if (c.cancelled || c.status || c.underrun) stats.discardedFrames += frames[c.slot];
        }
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
        stats.lastCompleteMs.store(relativeMs(finishedAt), std::memory_order_relaxed);
        ++stats.completed;
        elapsedPackets += count;
        stats.elapsedMs = static_cast<int>(elapsedPackets * 1000 / cadence);
        if constexpr (music) {
            // Only a subsequent successful completion proves that the source
            // timeline passed a failed URB. Do not count it as delivered audio.
            tone.complete(frames[c.slot] + skippedFrames);
            stats.completedFrames += frames[c.slot];
            stats.timelineFrames += frames[c.slot] + skippedFrames;
            skippedFrames = 0;
        }
        return 0;
    };
    auto submit = [&](int slot, int count) {
        // Each live slot buys at most 8 ms, including while initially priming.
        if (!pending) lastProgress = io.nowMs();
        const int rc = io.submit(slot, count);
        if (rc < 0) { ++stats.errors; return report(IsoEvent::Submit, rc); }
        if constexpr (music) stats.submittedFrames += frames[slot];
        packets[slot] = count;
        stats.lastSubmitMs.store(relativeMs(io.nowMs()), std::memory_order_relaxed);
        ++stats.submitted;
        stats.pending = ++pending;
        return 0;
    };
    auto stream = [&]() -> int {
        for (;;) {
            const int request = stats.stop.load();
            if (request == 2) return report(IsoEvent::Detached, -ENODEV);
            if (request == 3) return report(IsoEvent::StopDeadline, -ETIMEDOUT);
            const auto now = io.nowMs();
            if (request && !stopping) {
                stopping = true;
                if (!drainingGap) tone.requestStop();
                deadline = now + 350;  // Up to 128 ms queued + 20 ms fade and scheduling margin.
            }
            if (music && tone.done() && !staged.data && !stopping) {
                stopping = true;  // EOF still owns pending URBs and needs a bounded drain.
                deadline = now + 350;
            }
            if (now >= deadline || now - lastProgress >= watchdogMs || now >= drainDeadline) {
                ++stats.xruns;
                ++stats.underruns;
                return report(now >= deadline ? IsoEvent::StopDeadline : IsoEvent::NoProgress, -ETIMEDOUT);
            }
            if constexpr (music) {
                if (drainingGap && !pending) {
                    if (stopping || (tone.done() && !staged.data)) return 0;
                    tone.restartAfterGap(staged.data, staged.length);
                    if (staged.data) {
                        const int signal = stats.stop.load();
                        if (signal == 2) return report(IsoEvent::Detached, -ENODEV);
                        if (signal == 3) return report(IsoEvent::StopDeadline, -ETIMEDOUT);
                        if (signal) return 0;
                        const int rc = submit(staged.slot, staged.count);
                        if (rc < 0) return rc;
                        staged = {};
                    }
                    drainingGap = false;
                    drainDeadline = std::numeric_limits<int64_t>::max();
                    stableCompletions = 0;
                }
            }
            for (int i = 0; i < slots && !drainingGap && !tone.done(); ++i) {
                if (packets[i]) continue;
                if constexpr (music) {
                    // Reap before rendering if descheduled between iterations.
                    if (pending && io.nowMs() - lastProgress > pending * batchMs) break;
                }
                int count = 0;
                uint8_t* dst = io.buffer(i);
                int length = 0;
                uint64_t first = 0;
                if constexpr (music) first = tone.renderedSourceFrames();
                while (count < batch && !tone.done()) {
                    if constexpr (music) {
                        if (length + tone.peakBytes() > kTransferBytes) return report(IsoEvent::Render, -EOVERFLOW);
                    }
                    const int bytes = tone.renderPacket(dst + length);
                    if constexpr (music) {
                        if (!bytes && tone.done()) break;
                        if (bytes <= 0 || bytes > tone.peakBytes()) return report(IsoEvent::Render, -EIO);
                        io.setLength(i, count, bytes);
                    } else if (bytes != ToneGenerator::kPacketBytes) return -EINVAL;
                    length += bytes;
                    ++count;
                }
                if (!count) break;
                if constexpr (music) {
                    frames[i] = tone.renderedSourceFrames() - first;
                    const int misses = tone.underruns();
                    if (misses > rendererMisses) {
                        stats.underruns += misses - rendererMisses;
                        stats.xruns += misses - rendererMisses;
                        rendererMisses = misses;
                    }
                    const int recoveries = tone.recoveries();
                    if (recoveries > rendererRecoveries) {
                        stats.recoveries += recoveries - rendererRecoveries;
                        rendererRecoveries = recoveries;
                    }
                }
                const int signal = stats.stop.load();
                if (signal == 2) return report(IsoEvent::Detached, -ENODEV);
                if (signal == 3) return report(IsoEvent::StopDeadline, -ETIMEDOUT);
                if (signal && !pending && !stopping) return 0;  // Stop raced initial render or re-prime.
                if constexpr (music) {
                    if (pending && io.nowMs() - lastProgress > pending * batchMs) {
                        staged = {dst, i, count, length};
                        break;
                    }
                }
                const int rc = submit(i, count);
                if (rc < 0) return rc;
            }
            if (!pending) return 0;  // Normal stop always plays the last fade packet.
            ToneCompletion c;
            const int reaped = io.reap(c, 5);
            if (reaped < 0) { ++stats.errors; return report(IsoEvent::Reap, reaped); }
            if (!reaped) continue;
            const int queuedMs = (music ? pending : slots) * batchMs;
            const auto finishedAt = io.nowMs();
            const int status = accept(c, finishedAt);
            const auto gap = finishedAt - lastProgress;
            if (status < 0) {
                // Only a positively identified, returned slot can tolerate a
                // single EPROTO. Never replay a possibly partial USB payload.
                if constexpr (!music) return report(IsoEvent::Completion, status);
                if (status != -EPROTO || c.cancelled || protocolError || !pending ||
                    drainingGap || stableCompletions < slots || gap >= watchdogMs) {
                    return report(IsoEvent::Completion, status);
                }
                protocolError = true;
                skippedFrames = frames[c.slot];
                stats.affectedFrames = static_cast<int>(skippedFrames);
                report(IsoEvent::Completion, status);
                drainingGap = true;
                drainDeadline = finishedAt + watchdogMs;
            } else if (!drainingGap && (staged.data || (!tone.done() && gap > queuedMs))) {
                // The worker can reap an intact URB after every slot has run
                // dry. Preserve the U4 fail-safe. Music drains owned slots and
                // re-primes at silence only after a short, isolated delay.
                ++stats.xruns;
                ++stats.underruns;
                if constexpr (!music) return report(IsoEvent::LateCompletion, -ETIMEDOUT);
                if (gap >= watchdogMs) return report(IsoEvent::LateCompletion, -ETIMEDOUT);
                // Two nearby delays can still return intact audio. Bound bursts
                // to three re-primes until a full queue has completed on time.
                if (++consecutiveGaps > 3) return report(IsoEvent::RecoveryExhausted, -ETIMEDOUT);
                report(IsoEvent::LateCompletion, 0);
                drainingGap = true;
                drainDeadline = finishedAt + watchdogMs;
            } else if (!drainingGap && stableCompletions < slots) {
                // A re-prime is successful only once the bus returns audio.
                if (stableCompletions == 0) ++stats.recoveries;
                if (++stableCompletions == slots) consecutiveGaps = 0;
            }
            lastProgress = finishedAt;
        }
    };

    const int result = stream();
    if (pending) {
        // Every live slot gets a discard attempt, including after a partial prime.
        // A completed URB may win the race. Only a reap confirms cancellation.
        const auto until = io.nowMs() + 150;
        for (int i = 0; i < slots; ++i) if (packets[i]) {
            const int rc = io.discard(i);
            if (rc < 0 && rc != -EINVAL && !stats.discardError.load()) stats.discardError = rc;
        }
        while (pending && io.nowMs() < until) {
            ToneCompletion c;
            const int rc = io.reap(c, 5);
            if (rc < 0) break;
            if (rc == 1) accept(c, io.nowMs());
        }
    }
    // Any unreapable slots stay allocated through UsbDeviceConnection.close().
    return result;
}

template<class Transport>
int runToneQueue(Transport& io, ToneGenerator& tone, ToneStats& stats) {
    return runIsoQueue(io, tone, stats, ToneGenerator::kPacketsPerSecond);
}

}  // namespace sonora::uac
