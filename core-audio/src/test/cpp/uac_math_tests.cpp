#include "feedback.h"
#include "packet_sizer.h"
#include "../../main/cpp/usb_packet_plan.h"
#include "../../main/cpp/usb_tone_queue.h"

#include <algorithm>
#include <cmath>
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

    libuac::PacketSizer limited{48000, 1000, 4, 191};
    check(limited.Next(false, 0) == 188 && limited.clamp_count == 1, "whole-frame clamp");
}

using sonora::uac::PacketPlan;
using sonora::uac::PacketSpeed;

void testPacketMatrix() {
    // Synthetic descriptors only. Compute the reference from elapsed microseconds
    // independently of PacketSizer's integer remainder and packet-rate inputs.
    for (auto speed : {PacketSpeed::Full, PacketSpeed::High}) {
        const bool full = speed == PacketSpeed::Full;
        const int capacity = full ? 1023 : 1024;
        for (int interval = 1; interval <= 16; ++interval) {
            const auto us = (full ? 1000LL : 125LL) << (interval - 1);
            for (int rate : {44100, 48000, 88200, 96000, 176400, 192000}) {
                for (int subslot : {2, 3, 4}) {
                    const int stride = 2 * subslot;
                    const auto peak = ((us * rate + 999999) / 1000000) * stride;
                    auto plan = PacketPlan::create(speed, interval, capacity, rate, subslot, {rate});
                    check(plan.has_value() == (peak <= capacity), "endpoint bandwidth admission");
                    if (!plan) continue;
                    check(plan->peakBytes == peak && plan->capacityBytes == capacity &&
                          plan->packetsPerSecond * us == 1000000 && plan->frameBytes == stride,
                          "stereo cadence, stride and capacity");
                    check(!PacketPlan::create(speed, interval, plan->peakBytes - 1, rate, subslot, {rate}),
                          "refuse one byte short before streaming");
                    long long frames = 0;
                    for (int n = 1; n <= 16000; ++n) {
                        const int bytes = plan->nextBytes();
                        check(bytes > 0 && bytes <= peak && bytes % stride == 0, "whole PCM frames only");
                        frames += bytes / stride;
                        check(frames == n * us * rate / 1000000, "exact frame count after every packet");
                    }
                    check(frames * 1000000 == 16000 * us * rate, "zero cumulative drift after 16000 packets");
                }
            }
        }
    }
}

void testPacketGuards() {
    constexpr auto fs = PacketSpeed::Full, hs = PacketSpeed::High;
    auto ab13x = PacketPlan::create(fs, 1, 384, 48000, 2, {48000});
    check(ab13x && ab13x->nextBytes() == 192 && ab13x->capacityBytes == 384, "AB13X 192-byte payload");
    check(!PacketPlan::create(fs, 1, 384, 44100, 2, {48000}) &&
          !PacketPlan::create(fs, 1, 384, 96000, 2, {48000}) &&
          !PacketPlan::create(fs, 1, 384, 48000, 2, {}), "capacity alone cannot authorize a rate");
    auto fraction = PacketPlan::create(fs, 1, 180, 44100, 2, {48000, 44100});
    check(fraction.has_value(), "exact capacity for fractional carry");
    for (int i = 1; i <= 10; ++i) {
        check(fraction->nextBytes() == (i == 10 ? 180 : 176), "nine 44-frame packets then one 45-frame packet");
    }
    check(!PacketPlan::create(PacketSpeed::Unknown, 1, 384, 48000, 2, {48000}), "unknown speed");
    for (int interval : {-1, 0, 17, 32})
        check(!PacketPlan::create(hs, interval, 384, 48000, 2, {48000}), "invalid bInterval");
    for (int slot : {-1, 0, 1, 5})
        check(!PacketPlan::create(fs, 1, 384, 48000, slot, {48000}), "invalid subslot");
    for (int rate : {-1, 0, 44099, 192001})
        check(!PacketPlan::create(hs, 1, 384, rate, 2, {rate}), "invalid rate");
    check(!PacketPlan::create(fs, 1, 1024, 48000, 2, {48000}) &&
          !PacketPlan::create(fs, 1, 0x0c00, 48000, 2, {48000}), "FS transaction limit");
    for (int raw : {-1, 0, 1025, 0x0a00, 0x12aa, 0x1c00, 0x2400})
        check(!PacketPlan::create(hs, 1, raw, 48000, 2, {48000}), "invalid HS wMaxPacketSize");
    auto multi = PacketPlan::create(hs, 1, 0x1400, 192000, 4, {192000});
    check(multi && multi->capacityBytes == 3072 && multi->nextBytes() == 192 &&
          !PacketPlan::create(hs, 2, 0x1400, 192000, 4, {192000}), "HS high-bandwidth transaction bits");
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

using sonora::uac::ToneGenerator;

int stereoSample(const uint8_t* frame) {
    check(frame[0] == frame[2] && frame[1] == frame[3], "S16LE stereo channel mismatch");
    const int word = frame[0] | (frame[1] << 8);
    return word >= 32768 ? word - 65536 : word;
}

void checkPcm(const uint8_t* bytes, int frame, double envelope) {
    const double expected = 327.67 * envelope * std::sin(2 * std::acos(-1.0) * 440 * frame / 48000);
    check(std::abs(stereoSample(bytes) - expected) <= 0.500001, "440 Hz continuous phase and 20 ms ramps");
}

void testToneGain() {
    const auto peak = [](ToneGenerator tone) {
        int largest = 0;
        uint8_t packet[192];
        for (int n = 0; n < 45; ++n) {  // Fade-in + one complete waveform period
            check(tone.renderPacket(packet) == 192, "Full-Speed payload, not endpoint capacity");
            for (int i = 0; i < 192; i += 4) {
                largest = std::max(largest, std::abs(stereoSample(packet + i)));
            }
        }
        return largest;
    };
    check(peak(ToneGenerator{}) == 328, "safe gain on every fresh start");
    check(peak(ToneGenerator{-40}) == 328, "-40 dB peak");
    check(peak(ToneGenerator{-35}) == 583, "-35 dB peak");
    check(peak(ToneGenerator{-30}) == 1036, "-30 dB peak");
    check(peak(ToneGenerator{-25}) == 1843, "-25 dB ceiling");
    check(peak(ToneGenerator{0}) == 1843 && peak(ToneGenerator{99}) == 1843, "native gain clamp");
}

// Compare every generated frame, including packet and URB boundaries, with
// an analytic reference. Accept only half an LSB of quantization error.
void checkTone(int stopAfterPackets = 60000) {
    ToneGenerator tone;
    const int expectedPackets = std::min(60000, stopAfterPackets + 20);
    const double startOfFadeOut = std::min(1.0, (stopAfterPackets * 48 - 1) / 959.0);
    uint8_t buffer[194]{};
    buffer[0] = buffer[193] = 0xA5;
    for (int n = 0; n < expectedPackets; ++n) {
        if (n >= stopAfterPackets) tone.requestStop();  // Repeated stop must be idempotent
        check(!tone.done() && tone.renderPacket(buffer + 1) == 192, "48 frames per ms until stop");
        check(buffer[0] == 0xA5 && buffer[193] == 0xA5, "192-byte packet bounds");
        for (int i = 0; i < 48; ++i) {
            const int frame = n * 48 + i;
            const int left = expectedPackets * 48 - frame - 1;
            const double envelope = left < 960 ? startOfFadeOut * left / 959.0
                                               : std::min(1.0, frame / 959.0);
            checkPcm(buffer + 1 + 4 * i, frame, envelope);
        }
    }
    tone.requestStop();
    check(tone.done() && tone.renderPacket(buffer + 1) == 0, "no packets after final fade");
}

void testToneDurationAndStop() {
    ToneGenerator tone;
    uint8_t packet[192];
    check(tone.renderPacket(nullptr) == -1, "reject null packet destination");
    tone.requestStop();
    check(tone.done() && tone.renderPacket(packet) == 0, "stop before first packet");
    checkTone();       // 60,000 packets with natural fade-out
    checkTone(1);      // Stop during first ms of fade-in
    checkTone(12);     // Stop mid fade-in
    checkTone(137);    // Steady state, not at a waveform boundary
    checkTone(59995);  // Never extend a fade already underway
}

// Simulate a serial Full-Speed bus. Time only advances during bounded polls.
struct FakeBus {
    enum Event { Normal, Stop, StopBeforeSubmit, Detach, PartialPrime, Stuck, LateReap,
                 Underrun, UrbError, ReapError, DiscardRace } event;
    struct Slot {
        uint8_t data[8 * 192];
        int packets = 0, due = 0;
        bool discarded = false;
    } slots[8]{};
    sonora::uac::ToneStats stats{};
    int now = 0, tail = 0, discards = 0;

    int run() {
        ToneGenerator tone;
        return sonora::uac::runToneQueue(*this, tone, stats);
    }
    int nowMs() const { return now; }
    uint8_t* buffer(int i) {
        check(i >= 0 && i < 8 && !slots[i].packets, "never overwrite a pending URB");
        if (event == StopBeforeSubmit) stats.stop = 1;
        return slots[i].data;
    }
    int submit(int i, int count) {
        check(!discards && count >= 1 && count <= 8, "valid URB submitted before teardown");
        if (event == PartialPrime && stats.submitted == 3) return -EIO;
        slots[i].packets = count;
        slots[i].due = tail += count;
        return 0;
    }
    int discard(int i) {
        check(slots[i].packets && !slots[i].discarded, "discard each live URB exactly once");
        ++discards;
        if (event == Stuck) return -EPERM;
        if (event == DiscardRace && i == 1) return -EINVAL;  // Normal completion already queued
        slots[i].discarded = true;
        return 0;
    }
    int reap(sonora::uac::ToneCompletion& c, int waitMs) {
        check(waitMs > 0 && waitMs <= 5 && now < 62000, "bounded poll");
        if (event == Stuck) {
            now += waitMs;
            check(now <= 450, "stall timeout plus bounded cancellation window");
            return 0;
        }
        if (event == ReapError && !discards) return -EIO;
        int first = -1;
        for (int i = 0; i < 8; ++i) {
            if (slots[i].packets && (first < 0 || slots[i].due < slots[first].due)) first = i;
        }
        check(first >= 0, "only reap pending URBs");
        auto& slot = slots[first];
        if (!slot.discarded) {
            now = std::min(now + waitMs, slot.due);
            if (now < slot.due) return 0;
            if (event == LateReap) now += 100;
            if (!discards && (event == Detach || event == DiscardRace)) stats.stop = 2;
            if (event == Stop) {
                stats.stop = 1;  // First completion, 64 ms already submitted
                for (int i = 0; i < slot.packets * 48; ++i) {
                    const int frame = (slot.due - slot.packets) * 48 + i;
                    if (frame < 64 * 48) continue;
                    checkPcm(slot.data + 4 * i, frame, (84 * 48 - 1 - frame) / 959.0);
                }
            }
        }
        c = {first, event == UrbError && !discards ? -EPIPE : 0, slot.discarded, event == Underrun && !discards};
        slot.packets = 0;
        return 1;
    }
};

void testToneQueue() {
    FakeBus normal{FakeBus::Normal};
    check(normal.run() == 0 && normal.now == 60000 && normal.stats.elapsedMs == 60000, "60 s on bus");
    check(normal.stats.submitted == 7500 && normal.stats.completed == 7500 && normal.stats.pending == 0 &&
          !normal.stats.errors && !normal.stats.xruns && !normal.discards, "drain all 7500 URBs");
    FakeBus stop{FakeBus::Stop};
    check(stop.run() == 0 && stop.stats.elapsedMs == 84 && stop.now == 84 && !stop.discards &&
          stop.stats.completed == 11 && !stop.stats.pending, "64 ms primed plus 8+8+4 ms fade, no discard");
    stop.stats.reset();
    stop.stats.stop = 1;
    check(stop.run() == 0 && !stop.stats.submitted && !stop.stats.elapsedMs, "stop before prime is silent");
    FakeBus early{FakeBus::StopBeforeSubmit};
    check(early.run() == 0 && !early.stats.submitted, "stop during first render stays silent");
    FakeBus late{FakeBus::LateReap};
    check(late.run() == -ETIMEDOUT && late.stats.submitted == 8 && late.stats.completed == 1 &&
          late.stats.xruns == 1 && late.stats.underruns == 1 && late.discards == 7,
          "worker resumed after queue starvation must not restart at steady gain");
    FakeBus detach{FakeBus::Detach};
    check(detach.run() == -ENODEV && detach.discards == 7 && detach.stats.cancelled == 7 &&
          detach.stats.completed == 1 && detach.stats.elapsedMs == 8 && !detach.stats.pending, "abort on detach");
    FakeBus partial{FakeBus::PartialPrime};
    check(partial.run() == -EIO && partial.discards == 3 && partial.stats.cancelled == 3 &&
          partial.stats.errors == 1 && !partial.stats.pending, "submit failure cancels only primed URBs");
    FakeBus stuck{FakeBus::Stuck};
    check(stuck.run() == -ETIMEDOUT && stuck.now == 450 && stuck.discards == 8 && stuck.stats.pending == 8 &&
          stuck.stats.discardError == -EPERM && !stuck.stats.cancelled && stuck.stats.xruns == 1 &&
          stuck.stats.underruns == 1, "stuck URBs stay owned through close, never counted as cancelled");
    FakeBus underrun{FakeBus::Underrun};
    check(underrun.run() == -EIO && underrun.stats.errors == 1 && underrun.stats.xruns == 1 &&
          underrun.stats.underruns == 1 && underrun.stats.cancelled == 7 && !underrun.stats.elapsedMs,
          "underrun excludes failed URB from elapsed time");
    FakeBus failedUrb{FakeBus::UrbError};
    check(failedUrb.run() == -EPIPE && failedUrb.stats.errors == 1 && !failedUrb.stats.underruns &&
          failedUrb.stats.cancelled == 7 && !failedUrb.stats.pending, "preserve URB error code");
    FakeBus failure{FakeBus::ReapError};
    check(failure.run() == -EIO && failure.stats.errors == 1 && failure.stats.cancelled == 8 &&
          !failure.stats.pending, "failed reap teardown");
    FakeBus race{FakeBus::DiscardRace};
    check(race.run() == -ENODEV && race.discards == 7 && race.stats.cancelled == 6 && race.stats.completed == 2 &&
          race.stats.elapsedMs == 16 && !race.stats.discardError && !race.stats.pending, "completion beats discard");
}

}  // namespace

int main() {
    testPacketSizing();
    testPacketMatrix();
    testPacketGuards();
    testFeedback();
    testToneGain();
    testToneDurationAndStop();
    testToneQueue();
    std::puts("PASS: packet sizing, synthetic feedback, 440 Hz PCM and fake URB queue (no USB I/O)");
}
