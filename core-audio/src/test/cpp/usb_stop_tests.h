#pragma once

#include "../../main/cpp/usb_tone_queue.h"
#include <cstdio>
#include <cstdlib>

namespace {

// Inject a stalled poll, explicit close escalation or a physical disconnect
// after submission. Use the production queue and count every discarded slot.
void checkUsbStopDrain() {
    using namespace sonora::uac;
    auto require = [](bool ok, const char* message) {
        if (ok) return;
        std::fprintf(stderr, "FAIL: %s\n", message);
        std::exit(EXIT_FAILURE);
    };
    struct Feed {
        int packets = 0, limit = 500;
        int renderPacket(uint8_t* dst) { *dst = 0; ++packets; return 1; }
        int peakBytes() const { return 1; }
        bool done() const { return packets >= limit; }
        void requestStop() { limit = packets; }
        void restartAfterGap(uint8_t*, int) { std::abort(); }
        int underruns() const { return 0; }
        int recoveries() const { return 0; }
        uint64_t renderedSourceFrames() const { return packets; }
        void complete(uint64_t) {}
    };
    enum Mode { UserStop, Eof, Escalate, KernelTimeout, Unplug, Shutdown, VerySlow, Reopen };
    struct Bus {
        Mode mode;
        ToneStats& stats;
        int clock = 0, discarded = 0;
        bool live[kMusicSlots]{};
        uint8_t bytes[kMusicSlots][8]{};
        int nowMs() const { return clock; }
        uint8_t* buffer(int slot) { return bytes[slot]; }
        void setLength(int, int, int) {}
        int submit(int slot, int) { live[slot] = true; return 0; }
        int discard(int slot) { if (!live[slot]) std::abort(); ++discarded; return 0; }
        int reap(ToneCompletion& c, int timeout) {
            if (!discarded && mode != Reopen) {
                clock += timeout;
                if (mode != Eof && !stats.stop) stats.stop = 1;
                if (mode == Escalate) stats.abortDrain();
                if (mode == Unplug) { stats.stop = 2; stats.abortDrain(); }
                if (mode == Shutdown) return -kUsbShutdown;
                if (mode == KernelTimeout) return -ETIMEDOUT;
                if (mode != VerySlow || clock % 50 != 0) return 0;
            }
            for (int slot = 0; slot < kMusicSlots; ++slot) if (live[slot]) {
                live[slot] = false;
                c = {slot, 0, discarded > 0, false};
                return 1;
            }
            std::abort();
        }
    };
    ToneStats stats;
    for (Mode mode : {UserStop, Eof, Escalate, KernelTimeout, Unplug, Shutdown, VerySlow}) {
        stats.reset();
        Bus io{mode, stats};
        Feed feed;
        if (mode == Eof) feed.limit = 10;
        const int result = runIsoQueue(io, feed, stats, 1000);
        if (mode == Unplug || mode == Shutdown) {
            require(result == (mode == Shutdown ? -kUsbShutdown : -ENODEV) &&
                    stats.event == static_cast<int>(IsoEvent::Detached), "detach wins over a pending Stop");
        } else {
            require(result == -ETIMEDOUT && stats.eventErrno == ETIMEDOUT &&
                    stats.event == static_cast<int>(IsoEvent::StopDeadline), "attached drain is never unplug");
        }
        require(!stats.pending && io.discarded && io.discarded == stats.cancelled &&
                stats.cancelled + stats.completed == stats.submitted && io.clock <= 355,
                "drain or discard every owned URB within deadline");
        if (mode == UserStop || mode == Eof) require(io.clock == 300, "stalled drain bound");
        if (mode == VerySlow) require(io.clock == 355, "slow progress cannot extend Stop forever");
        if (mode == Escalate) require(io.clock == 5, "abort drain bypasses watchdog");
        stats.reset();
        Bus fresh{Reopen, stats};
        Feed next{0, 10};
        require(!runIsoQueue(fresh, next, stats, 1000) && !stats.event && !stats.pending &&
                stats.completed == 2 && !stats.cancelled, "fresh queue after previous lease is closed");
    }
}

}  // namespace
