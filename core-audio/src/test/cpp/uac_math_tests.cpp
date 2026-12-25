#include "feedback.h"
#include "packet_sizer.h"

#include <cstdio>
#include <cstdlib>

namespace {

// Keep checks active in release builds too.
void check(bool ok, const char* message) {
    if (ok) return;
    std::fprintf(stderr, "FAIL: %s\n", message);
    std::exit(EXIT_FAILURE);
}

void testPacketSizing() {
    // Both possible intervals for bInterval=1. Neither implies measured USB speed.
    libuac::PacketSizer fullSpeed{48000, 1000, 4, 384};
    libuac::PacketSizer highSpeed{48000, 8000, 4, 384};
    check(fullSpeed.Next(false, 0) == 192, "48 kHz stereo S16LE, 1 ms");
    check(highSpeed.Next(false, 0) == 24, "48 kHz stereo S16LE, 125 us");

    libuac::PacketSizer fractional{44100, 1000, 4, 384};
    int totalBytes = 0;
    for (int i = 0; i < 10000; ++i) {
        const int bytes = fractional.Next(false, 0);
        check(bytes == 176 || bytes == 180, "44.1 kHz packet size");
        totalBytes += bytes;
    }
    check(totalBytes == 441000 * 4 && fractional.remainder == 0, "fractional rate total");
    libuac::PacketSizer limited{48000, 1000, 4, 191};
    check(limited.Next(false, 0) == 188 && limited.clamp_count == 1, "whole-frame clamp");
}

void testFeedback() {
    constexpr uint8_t fs[] = {0, 0, 12};     // 48 frames in 10.14
    constexpr uint8_t hs[] = {0, 0, 6, 0};   // 6 frames in 16.16
    check(libuac::DecodeFeedbackSample(fs, 3) == 48000, "FS feedback");
    check(libuac::DecodeFeedbackSample(hs, 4) == 48000, "HS feedback");
    check(libuac::DecodeFeedbackSample(fs, 2) == 0, "short feedback");

    libuac::FeedbackTracker tracker;
    tracker.Sample(0, 3, fs, 44100);
    check(tracker.anomalies == 1 && !tracker.trusted, "out-of-band feedback");
    for (int i = 1; i < libuac::kFeedbackConvergenceThreshold; ++i) {
        tracker.Sample(0, 3, fs, 48000);
        check(!tracker.trusted, "premature feedback trust");
    }
    check(tracker.Sample(0, 3, fs, 48000).trust_established, "feedback convergence");
    libuac::PacketSizer paced{48000, 1000, 4, 384};
    paced.SeedAccumulatorFromRemainder();
    check(paced.Next(tracker.trusted, tracker.smoothed_hz) == 192, "trusted feedback sizing");
    tracker.Reset();
    check(!tracker.trusted && tracker.smoothed_hz == 0 && tracker.anomalies == 0, "tracker reset");
}

}  // namespace

int main() {
    testPacketSizing();
    testFeedback();
    std::puts("PASS: packet sizing and synthetic feedback (no USB I/O)");
}
