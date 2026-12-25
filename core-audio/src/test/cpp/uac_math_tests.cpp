#include "feedback.h"
#include "packet_sizer.h"
#include "../../main/cpp/usb_music_renderer.h"
#include "../../main/cpp/usb_packet_plan.h"
#include "../../main/cpp/usb_pcm_format.h"
#include "../../main/cpp/usb_tone_queue.h"
#include "usb_stop_tests.h"
#include "usb_feedback_tests.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <limits>
#include <memory>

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

using sonora::uac::PcmFormat;
using WireSample = std::array<uint8_t, 4>;

struct PcmVector {
    int bytes, bits;
    WireSample minimum, maximum, minusOne, plusOne, pattern;
};

constexpr PcmVector pcmVectors[] = {
    {2, 16, {0, 0x80}, {0xff, 0x7f}, {0xff, 0xff}, {1, 0}, {0x34, 0x12}},
    {3, 24, {0, 0, 0x80}, {0xff, 0xff, 0x7f}, {0xff, 0xff, 0xff}, {1, 0, 0}, {0x56, 0x34, 0x12}},
    {4, 24, {0, 0, 0, 0x80}, {0, 0xff, 0xff, 0x7f}, {0, 0xff, 0xff, 0xff}, {0, 1, 0, 0}, {0, 0x56, 0x34, 0x12}},
    {4, 32, {0, 0, 0, 0x80}, {0xff, 0xff, 0xff, 0x7f}, {0xff, 0xff, 0xff, 0xff}, {1, 0, 0, 0}, {0x78, 0x56, 0x34, 0x12}},
};

void testPcmBytes() {
    check(!PcmFormat::create(0, 0) && !PcmFormat::create(2, 24) && !PcmFormat::create(3, 16) &&
          !PcmFormat::create(3, 32) && !PcmFormat::create(4, 20), "unsupported subslot/resolution");
    for (const auto& v : pcmVectors) {
        const auto pcm = PcmFormat::create(v.bytes, v.bits);
        check(pcm && pcm->subslotBytes == v.bytes && pcm->bitResolution == v.bits, "descriptor PCM format");
        const int step = 1 << (32 - v.bits);
        const int high = INT32_MAX - (step - 1);
        const auto verify = [&](int32_t input, int32_t decoded, const WireSample& wire) {
            uint8_t dst[6];
            std::fill_n(dst, 6, uint8_t{0xA5});
            pcm->packI32(dst + 1, input);
            check(dst[0] == 0xA5 && dst[v.bytes + 1] == 0xA5, "write exactly one unaligned subslot");
            check(std::equal(wire.begin(), wire.begin() + v.bytes, dst + 1), "byte-exact PCM packing");
            check(pcm->unpackI32(dst + 1) == decoded, "left-aligned signed I32 unpacking");
        };
        verify(0, 0, {});
        verify(INT32_MIN, INT32_MIN, v.minimum);
        verify(INT32_MAX, high, v.maximum);
        verify(-step, -step, v.minusOne);
        verify(step, step, v.plusOne);
        verify(0x12345678, 0x12345678 & ~(step - 1), v.pattern);

        const auto convert = [&](double value, const WireSample& wire) {
            WireSample dst{};
            pcm->packNormalized(dst.data(), value);
            check(dst == wire, "normalized PCM rounding, clipping and silence");
        };
        const double half = 0.5 * step / 2147483648.0;
        convert(half, v.plusOne);
        convert(-half, v.minusOne);
        convert(half * 0.99, {});
        convert(-half * 0.99, {});
        convert(1.0 - half, v.maximum);
        convert(1.0, v.maximum);
        convert(-1.0, v.minimum);
        convert(2.0, v.maximum);
        convert(-2.0, v.minimum);
        convert(std::numeric_limits<double>::quiet_NaN(), {});
        convert(std::numeric_limits<double>::infinity(), {});
        convert(-std::numeric_limits<double>::infinity(), {});
    }
    const auto s16 = PcmFormat::create(2, 16);
    const auto peak = [&](int db) {
        WireSample dst{};
        s16->packNormalized(dst.data(), std::pow(10.0, db / 20.0));
        return s16->unpackI32(dst.data()) / 65536;
    };
    check(peak(-40) == 328 && peak(-35) == 583 && peak(-30) == 1036, "S16 software gain peaks");
}

// Offline synthetic stereo sweep from 100 Hz to 10 kHz in one second, with
// opposite polarity on the right. No device or playback path is involved.
void testPcmSweep() {
    constexpr double gain = 0.01778279410038923;  // -35 dB
    for (const auto& v : pcmVectors) {
        const auto pcm = PcmFormat::create(v.bytes, v.bits);
        const double halfLsb = std::ldexp(1.0, -v.bits);
        for (int rate : {44100, 48000, 88200, 96000, 176400, 192000}) {
            auto plan = PacketPlan::create(PacketSpeed::High, 1, 1024, rate, v.bytes, {rate});
            check(pcm && plan, "synthetic sweep plan");
            int frame = 0;
            double peak = 0;
            const int ramp = rate / 50;
            for (int i = 0; i < plan->packetsPerSecond; ++i) {
                const int bytes = plan->nextBytes();
                for (int offset = 0; offset < bytes; offset += plan->frameBytes, ++frame) {
                    const double t = static_cast<double>(frame) / rate;
                    const double envelope = std::min({frame, rate - 1 - frame, ramp - 1}) / (ramp - 1.0);
                    const double left = gain * envelope * std::sin(2 * std::acos(-1.0) * (100 * t + 4950 * t * t));
                    uint8_t stereo[8];
                    pcm->packNormalized(stereo, left);
                    pcm->packNormalized(stereo + v.bytes, -left);
                    const double decoded = pcm->unpackI32(stereo) / 2147483648.0;
                    const double right = pcm->unpackI32(stereo + v.bytes) / 2147483648.0;
                    check(std::abs(decoded - left) <= halfLsb && right == -decoded, "sweep within half an LSB");
                    peak = std::max(peak, std::abs(decoded));
                }
            }
            check(frame == rate && peak <= gain + halfLsb && peak >= gain * 0.999, "one-second -35 dB sweep");
        }
    }
}

struct MusicSource {
    int rate, channels, hz;
    uint32_t length, read = 0;
    bool eof = true, error = false;
    uint32_t availableFrames() const { return length - read; }
    bool ended() const { return eof; }
    bool failed() const { return error; }
    uint32_t readRingPcm(int32_t* dst, uint32_t frames) {
        check(frames <= availableFrames(), "bounded ring read");
        for (uint32_t i = 0; i < frames; ++i, ++read) {
            const double x = hz ? std::sin(2 * std::acos(-1.0) * hz * read / rate) : 1.0;
            const auto value = static_cast<int32_t>(std::round(x * 0x1p30));
            *dst++ = value;
            if (channels == 2) *dst++ = -value;
        }
        return frames;
    }
};

using Music = sonora::uac::MusicRenderer<MusicSource>;

void checkFeedbackPacing() {
    // End-to-end synthetic IN 16.16 -> packet cadence -> packed PCM. Clock
    // correction must neither duplicate nor drop a source frame (no SRC).
    const auto plan = PacketPlan::create(PacketSpeed::High, 1, 56, 48000, 4, {48000}, true);
    const auto pcm = PcmFormat::create(4, 32);
    MusicSource src{48000, 2, 440, 96000};
    Dsp64 dsp;
    dsp.configure(32, 4, 1, false, 1, 48000);
    std::atomic<int> gain{0};
    auto music = std::make_unique<Music>(src, dsp, *plan, *pcm, 48000, 48000, 2, gain, true, 32);
    sonora::uac::FeedbackStats stats;
    sonora::uac::FeedbackClock clock({0x81,4,4,0},48000,stats,0);
    const uint8_t fast[]{0x00,0x01,6,0}; // 6 + 1/256 samples/microframe
    for (int i = 0; i < 64; ++i) clock.accept(0,fast,4,i);
    uint8_t packet[56];
    int frame = 0;
    for (int i = 0; i < 8192; ++i) {
        if (i % 8 == 0) clock.accept(0,fast,4,64+i/8);
        music->setFeedback(clock.rateHz());
        const int bytes = music->renderPacket(packet);
        check(bytes == 48 || bytes == 56, "fractional 16.16 clock paces whole stereo frames");
        for (int j = 0; j < bytes; j += 8, ++frame) {
            if (frame < 960) continue;
            const auto expected = static_cast<int32_t>(std::round(
                std::sin(2 * std::acos(-1.0) * 440 * frame / 48000) * 0x1p30));
            check(pcm->unpackI32(packet + j) == expected && pcm->unpackI32(packet + j + 4) == -expected,
                  "feedback changes packet size only");
        }
    }
    check(frame == 8192 * 6 + 32 && music->renderedSourceFrames() == static_cast<uint64_t>(frame),
          "feedback pacing and source position agree");
}

void checkMusicRate(int rate, int hz, int channels) {
    const auto pcm = PcmFormat::create(4, 32);
    const auto plan = PacketPlan::create(PacketSpeed::High, 1, 1024, rate, 4, {rate});
    check(pcm && plan, "music format");
    MusicSource src{rate, channels, hz, static_cast<uint32_t>(rate / 4 + 1)};
    Dsp64 dsp;
    dsp.configure(32, 4, 1, false, 1, rate);
    std::atomic<int> gain{0};
    auto music = std::make_unique<Music>(src, dsp, *plan, *pcm, rate, rate, channels, gain);
    uint8_t buffer[1024];
    uint64_t frame = 0;
    const uint64_t total = src.length;
    while (!music->done()) {
        const int bytes = music->renderPacket(buffer);
        check(frame < total && bytes > 0 && bytes <= plan->peakBytes, "music packet and finite duration");
        for (int i = 0; i < bytes; i += 8, ++frame) {
            const double left = pcm->unpackI32(buffer + i) * 0x1p-31;
            const double right = pcm->unpackI32(buffer + i + 4) * 0x1p-31;
            check(right == (channels == 1 ? left : -left), "mono duplication and stereo polarity");
            if (frame == 0 || frame + 1 >= total) check(left == 0, "silent attack, EOF and packet padding");
            if (frame > total / 5 && frame < total * 4 / 5) {
                const double expected = 0.5 * std::sin(2 * std::acos(-1.0) * hz * frame / rate);
                check(std::abs(left - expected) < 0x1p-31, "source-rate PCM sample identity");
            }
        }
        check(music->renderedSourceFrames() == std::min<uint64_t>(src.length, frame),
              "source clock excludes lookahead and final pad");
    }
    check(!src.availableFrames() && !music->underruns() && music->renderPacket(buffer) == 0 &&
          music->renderedSourceFrames() == src.length, "exact EOF with ring data after producer EOF");
}

void testMusicRenderer() {
    for (int rate : {44100, 48000, 88200, 96000, 176400, 192000}) {
        checkMusicRate(rate, 1000, 1);
        checkMusicRate(rate, 1000, 2);
    }

    const auto plan = PacketPlan::create(PacketSpeed::Full, 1, 384, 48000, 2, {48000});
    const auto pcm = PcmFormat::create(2, 16);
    MusicSource src{48000, 2, 0, 0};
    Dsp64 dsp;
    std::atomic<int> db{-35};
    const auto create = [&]() {
        return std::make_unique<Music>(src, dsp, *plan, *pcm, src.rate, 48000, src.channels, db);
    };
    uint8_t buffer[192]{};
    for (int rate : {8000, 12347, 32000, 44100, 88200, 96000, 176400, 192000}) {
        src = MusicSource{rate, 2, 1000, static_cast<uint32_t>(rate)};
        auto rejected = create();
        std::fill_n(buffer, sizeof(buffer), uint8_t{0xA5});
        check(rejected->renderPacket(buffer) == -EINVAL && !src.read && !rejected->renderedSourceFrames() &&
              std::all_of(buffer, buffer + sizeof(buffer), [](uint8_t b) { return b == 0xA5; }),
              "rate mismatch rejected before ring consumption or USB output");
    }
    src = MusicSource{48000, 2, 0, 0};
    auto music = create();
    check(music->renderPacket(buffer) == 0 && music->done(), "empty EOF");
    src.eof = false;
    music = create();
    check(music->renderPacket(buffer) == 192 && music->underruns() == 1 && !music->renderedSourceFrames(),
          "starvation silence does not advance source clock");
    src.length = 48000;
    auto ramp = [&](double first, double last) {
        for (int n = 0; n < 20; ++n) {
            check(music->renderPacket(buffer) == 192, "music ramp packet");
            for (int i = 0; i < 48; ++i) {
                const double expected = first + (last - first) * ((n * 48 + i) / 959.0);
                const double actual = pcm->unpackI32(buffer + 4 * i) * 0x1p-31;
                check(std::abs(actual - expected) <= 0x1p-16, "continuous 20 ms USB ramp");
            }
        }
    };
    const double initial = 0.5 * std::pow(10.0, -35.0 / 20);
    ramp(0, initial);
    check(src.read > music->renderedSourceFrames(), "lookahead excluded");
    db = 0;
    ramp(initial + (0.5 - initial) / 960, 0.5);
    db = -80;
    ramp(0.5 + (0.0005 - 0.5) / 960, 0.0005);
    db = -35;
    ramp(0.0005 + (initial - 0.0005) / 960, initial);
    using namespace sonora::uac;
    check(safeUsbTrim(1) == -35 && safeUsbTrim(-61) == -35 && safeUsbTrim(kUsbMute) == kUsbMute,
          "invalid gains cannot reach unity");
    db = kUsbMute;
    ramp(initial - initial / 960, 0);
    std::fill_n(buffer, sizeof(buffer), uint8_t{0xA5});
    check(music->renderPacket(buffer) == 192 && std::all_of(buffer, buffer + 192, [](uint8_t b) { return !b; }),
          "true software mute packs digital silence");
    db = 0;
    ramp(0.5 / 960, 0.5);
    db = -35;
    ramp(0.5 + (initial - 0.5) / 960, initial);
    music->requestStop();
    music->requestStop();
    ramp(initial, 0);
    check(music->done() && music->renderedSourceFrames() == 4800 + 61 * 48, "stop drains exactly 20 ms");

    dsp.configure(32, 2, 4, false, 1, 48000);
    music = create();
    ramp(0, 2 * initial);  // ReplayGain boosts above 1, then clamp before software volume.
    src.error = true;
    check(music->renderPacket(buffer) == -EIO, "source errors are fatal");
    src.error = false;
    music = create();
    music->requestStop();
    check(music->done() && !music->renderPacket(buffer), "stop before first music packet");
    src.channels = 3;
    check(create()->renderPacket(buffer) == -EINVAL, "reject invalid channel count");
}

void testUsbExactPolicy() {
    // Constant opposite-polarity stereo. Even an accidentally configured
    // ReplayGain or EQ must not leak into a requested integer path.
    const auto plan = PacketPlan::create(PacketSpeed::Full, 1, 384, 48000, 2, {48000});
    const auto pcm = PcmFormat::create(2, 16);
    Dsp64 dsp;
    const double eq[] = {0.5, 1, 1.5, 0, 0, 0, 0};
    MusicSource src{48000, 2, 0, 48000};
    std::atomic<int> trim{-35};
    auto make = [&](bool requested, int bits, int channels = 2) {
        src = MusicSource{48000, channels, 0, 48000};
        dsp.configure(32, 2, 0.5, true, 1, 48000);
        check(dsp.dithering() && dsp.equalize(48000, eq, 7), "install non-neutral DSP");
        return std::make_unique<Music>(src, dsp, *plan, *pcm, 48000, 48000, channels, trim, requested, bits);
    };
    uint8_t packet[192]{};
    auto music = make(true, 16);
    auto packets = [&](int count, bool exact) {
        for (int p = 0; p < count; ++p) {
            check(music->renderPacket(packet) == 192 && music->lastPacketExact() == exact,
                  "integer-preserving packet eligibility");
        }
    };
    packets(21, false);
    check(pcm->unpackI32(packet) / 65536 == 291, "exact request preserves -35 dB startup");
    trim = 0;
    packets(20, false);
    packets(2, true);
    for (int i = 0; i < 192; i += 4) {
        check(packet[i] == 0 && packet[i + 1] == 0x40 && packet[i + 2] == 0 && packet[i + 3] == 0xc0,
              "S16 stereo LE unaffected by EQ, ReplayGain or dither");
    }
    music->restartAfterGap(packet, sizeof(packet));
    check(!music->lastPacketExact(), "re-staged packet withdrawn on jitter");
    packets(19, false);
    packets(1, true);
    trim = sonora::uac::kUsbMute;
    packets(21, false);
    check(std::all_of(packet, packet + 192, [](uint8_t b) { return !b; }), "mute overrides exact request");
    trim = 0;
    packets(20, false);
    packets(1, true);
    music->requestStop();
    packets(20, false);
    check(music->done(), "stop ramp outside PCM boundary");
    music = make(true, 24);
    packets(30, false);  // AB13X 24 -> 16 loses precision.
    music = make(true, 16, 1);
    packets(30, false);  // Mono duplication changes channel layout.
    music = make(false, 16);
    packets(30, false);
    check(pcm->unpackI32(packet) / 65536 == 6144 && pcm->unpackI32(packet+2) / 65536 == -6144,
          "DSP mode combines replay gain, EQ and preamp headroom");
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
                 Underrun, UrbError, ReapError, DiscardRace, ClockLimit } event;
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
    int64_t nowMs() const {
        constexpr int64_t epoch = 3000000000LL;
        const int64_t delay = event == ClockLimit && now >= 8 ? std::numeric_limits<int>::max() : 0;
        return epoch + now + delay;
    }
    uint8_t* buffer(int i) {
        check(i >= 0 && i < 8 && !slots[i].packets, "never overwrite a pending URB");
        if (event == StopBeforeSubmit) stats.stop = 1;
        return slots[i].data;
    }
    int submit(int i, int count) {
        check(!discards && count >= 1 && count <= 8, "valid URB submitted before teardown");
        if (event == PartialPrime && stats.submitted == 3) {
            now += 3;  // A delayed, failed submit must leave the preceding timestamp unchanged.
            return -EIO;
        }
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
    check(normal.stats.lastSubmitMs == 59936 && normal.stats.lastCompleteMs == 60000,
          "timestamps use queue-relative monotonic time including the final drain");
    FakeBus stop{FakeBus::Stop};
    check(stop.run() == 0 && stop.stats.elapsedMs == 84 && stop.now == 84 && !stop.discards &&
          stop.stats.completed == 11 && !stop.stats.pending, "64 ms primed plus 8+8+4 ms fade, no discard");
    stop.stats.reset();
    check(stop.stats.lastSubmitMs == -1 && stop.stats.lastCompleteMs == -1, "reset clears both timestamps");
    stop.stats.stop = 1;
    check(stop.run() == 0 && !stop.stats.submitted && !stop.stats.elapsedMs, "stop before prime is silent");
    FakeBus early{FakeBus::StopBeforeSubmit};
    check(early.run() == 0 && !early.stats.submitted, "stop during first render stays silent");
    check(early.stats.lastSubmitMs == -1 && early.stats.lastCompleteMs == -1, "no USB activity has no timestamp");
    FakeBus late{FakeBus::LateReap};
    check(late.run() == -ETIMEDOUT && late.stats.submitted == 8 && late.stats.completed == 1 &&
          late.stats.xruns == 1 && late.stats.underruns == 1 && late.discards == 7,
          "worker resumed after queue starvation must not restart at steady gain");
    check(late.stats.lastSubmitMs == 0 && late.stats.lastCompleteMs == 108 && late.stats.elapsedMs == 8,
          "late completion time differs from the amount of delivered audio");
    FakeBus limit{FakeBus::ClockLimit};
    check(limit.run() == -ETIMEDOUT && limit.stats.lastCompleteMs == std::numeric_limits<int>::max(),
          "completion timestamp saturates before narrowing to the JNI integer");
    FakeBus detach{FakeBus::Detach};
    check(detach.run() == -ENODEV && detach.discards == 7 && detach.stats.cancelled == 7 &&
          detach.stats.completed == 1 && detach.stats.elapsedMs == 8 && !detach.stats.pending, "abort on detach");
    FakeBus partial{FakeBus::PartialPrime};
    check(partial.run() == -EIO && partial.discards == 3 && partial.stats.cancelled == 3 &&
          partial.stats.errors == 1 && !partial.stats.pending, "submit failure cancels only primed URBs");
    check(partial.stats.lastSubmitMs == 0 && partial.stats.lastCompleteMs == -1,
          "failed submit and cancelled reaps do not advance timestamps");
    FakeBus stuck{FakeBus::Stuck};
    check(stuck.run() == -ETIMEDOUT && stuck.now == 450 && stuck.discards == 8 && stuck.stats.pending == 8 &&
          stuck.stats.discardError == -EPERM && !stuck.stats.cancelled && stuck.stats.xruns == 1 &&
          stuck.stats.underruns == 1, "stuck URBs stay owned through close, never counted as cancelled");
    FakeBus underrun{FakeBus::Underrun};
    check(underrun.run() == -EIO && underrun.stats.errors == 1 && underrun.stats.xruns == 1 &&
          underrun.stats.underruns == 1 && underrun.stats.cancelled == 7 && !underrun.stats.elapsedMs,
          "underrun excludes failed URB from elapsed time");
    check(underrun.stats.lastCompleteMs == -1, "short audio packet is not a successful completion");
    FakeBus failedUrb{FakeBus::UrbError};
    check(failedUrb.run() == -EPIPE && failedUrb.stats.errors == 1 && !failedUrb.stats.underruns &&
          failedUrb.stats.cancelled == 7 && !failedUrb.stats.pending, "preserve URB error code");
    check(failedUrb.stats.lastCompleteMs == -1, "failed URB does not publish a completion timestamp");
    FakeBus failure{FakeBus::ReapError};
    check(failure.run() == -EIO && failure.stats.errors == 1 && failure.stats.cancelled == 8 &&
          !failure.stats.pending, "failed reap teardown");
    FakeBus race{FakeBus::DiscardRace};
    check(race.run() == -ENODEV && race.discards == 7 && race.stats.cancelled == 6 && race.stats.completed == 2 &&
          race.stats.elapsedMs == 16 && !race.stats.discardError && !race.stats.pending, "completion beats discard");
}

// Match MusicFeed's completion contract without linking a decoder or JNI.
struct MusicClock {
    Music& renderer;
    int peak;
    uint64_t head = 0;
    void complete(uint64_t delta) { head += delta; }
    int peakBytes() const { return peak; }
    int renderPacket(uint8_t* dst) { return renderer.renderPacket(dst); }
    bool done() const { return renderer.done(); }
    void requestStop() { renderer.requestStop(); }
    void restartAfterGap(uint8_t* staged, int bytes) { renderer.restartAfterGap(staged, bytes); }
    uint64_t renderedSourceFrames() const { return renderer.renderedSourceFrames(); }
    int underruns() const { return renderer.underruns(); }
    int recoveries() const { return renderer.recoveries(); }
};

struct MusicBus {
    static constexpr int depth = sonora::uac::kMusicSlots;
    static_assert(depth == 16);
    struct Slot {
        uint8_t data[sonora::uac::kTransferBytes + 1];
        int end = 0, size = 0, count = 0;
        bool cancelled = false;
    };
    std::unique_ptr<Slot[]> slots = std::make_unique<Slot[]>(depth);
    MusicClock& feed;
    int rate, cadence, stride, signal;
    uint64_t sourceLength;
    sonora::uac::ToneStats stats{};
    int queued = 0, clock = 0, lastCount = 0;
    uint64_t expectedHead = 0;
    bool mixed = false;

    MusicBus(MusicClock& music, const MusicSource& src, const PacketPlan& plan, int event)
        : feed(music), rate(src.rate), cadence(plan.packetsPerSecond),
          stride(plan.frameBytes), signal(event), sourceLength(src.length) {}

    int nowMs() const { return clock * 1000 / cadence; }
    uint64_t outputFrames(int packets) const { return uint64_t(packets) * rate / cadence; }
    uint8_t* buffer(int i) {
        check(i >= 0 && i < depth && !slots[i].end && feed.head == expectedHead, "reuse only reaped music slots");
        auto& s = slots[i];
        s.size = s.count = 0;
        std::fill_n(s.data, sizeof(s.data), uint8_t{0xA5});
        return s.data;
    }
    void setLength(int i, int packet, int bytes) {
        auto& s = slots[i];
        const int k = queued + packet;
        const auto frames = outputFrames(k + 1) - outputFrames(k);
        check(packet == s.count++ && uint64_t(bytes) == frames * stride, "individual ISO packet lengths");
        if (bytes != feed.peakBytes()) mixed = true;
        s.size += bytes;
    }
    int submit(int i, int count) {
        auto& s = slots[i];
        check(s.count == count && count > 0 && count <= 8 * cadence / 1000 &&
              s.size <= sonora::uac::kTransferBytes && s.data[s.size] == 0xA5, "music URB payload bounds");
        if (feed.done()) {
            const auto valid = signal ? outputFrames(queued + count) : sourceLength;
            const auto local = valid - outputFrames(queued);
            check(local > 0 && local * stride <= uint64_t(s.size), "final music transfer contains source");
            for (int offset = static_cast<int>((local - 1) * stride); offset < s.size; ++offset)
                check(s.data[offset] == 0, "final frame and trailing packet padding are silent");
        }
        lastCount = count;
        s.end = queued += count;
        return 0;
    }
    int discard(int i) {
        check(slots[i].end && !slots[i].cancelled, "music cancellation owns slot");
        slots[i].cancelled = true;
        return 0;
    }
    int reap(sonora::uac::ToneCompletion& completion, int timeout) {
        check(feed.head == expectedHead && nowMs() < 65000, "head advances only on successful completions");
        int first = -1;
        for (int i = 0; i < depth; ++i)
            if (slots[i].end && (first < 0 || slots[i].end < slots[first].end)) first = i;
        check(first >= 0, "music reap owns slot");
        auto& s = slots[first];
        if (!s.cancelled) {
            clock = std::min(clock + timeout * cadence / 1000, s.end);
            if (clock < s.end) return 0;
            expectedHead = std::min(sourceLength, outputFrames(clock));
            if (!stats.completed) stats.stop = signal;
        }
        s.end = 0;
        completion = {first, 0, s.cancelled, false};
        return 1;
    }
};

void checkMusicQueue(int rate, PacketSpeed speed, int subslot, uint32_t length, int signal) {
    const auto plan = PacketPlan::create(speed, 1, 384, rate, subslot, {rate});
    const auto pcm = PcmFormat::create(subslot, subslot * 8);
    check(plan && pcm, "music queue descriptor");
    MusicSource src{rate, 2, 0, length};
    Dsp64 dsp;
    dsp.configure(32, subslot, 1, false, 1, rate);
    std::atomic<int> gain{-35};
    auto renderer = std::make_unique<Music>(src, dsp, *plan, *pcm, rate, rate, 2, gain);
    MusicClock feed{*renderer, plan->peakBytes};
    MusicBus io(feed, src, *plan, signal);
    const auto& stats = io.stats;
    const int result = sonora::uac::runIsoQueue(io, feed, io.stats, io.cadence);
    check(feed.head == io.expectedHead && !stats.errors && !stats.xruns && !stats.pending,
          "music reaped clock and queue accounting");
    check(stats.submittedFrames == stats.completedFrames + stats.discardedFrames &&
          stats.completedFrames == feed.head && stats.timelineFrames == feed.head &&
          (stats.discardedFrames > 0) == (signal == 2), "USB frame counters exclude discarded audio and padding");
    check(io.mixed == (rate % io.cadence != 0), "fractional wire lengths");
    check(stats.lastSubmitMs >= 0 && stats.lastSubmitMs <= stats.lastCompleteMs && stats.lastCompleteMs == io.nowMs(),
          "music publishes queue-relative times on completion and stop");
    if (signal == 2) {
        check(result == -ENODEV && stats.completed == 1 && stats.cancelled == 15 && stats.elapsedMs == 8 &&
              feed.head < feed.renderedSourceFrames(), "unplug excludes all cancelled frames");
    } else if (signal == 1) {
        check(result == 0 && stats.completed == 19 && !stats.cancelled && stats.elapsedMs == 148 &&
              feed.head == uint64_t(rate) * 148 / 1000, "pause drains 128 ms plus 20 ms at source clock");
    } else {
        check(result == 0 && !stats.cancelled && stats.completed == stats.submitted && feed.head == length &&
              stats.elapsedMs == io.nowMs() && io.lastCount < 8 * io.cadence / 1000,
              "natural EOF drains partial final URB without tone timeout");
    }
}

// Keep the worker's monotonic clock separate from the source/USB timeline.
// A scheduler delay must never advance the decoder or be counted as payload.
struct DelayedBus : MusicBus {
    using MusicBus::MusicBus;
    enum Event { Brief, Late, BeforeRender, MidRender, PartialPrime, StopMidRender, FinalSlot,
                 Stop, Detach, Repeat, Exhausted, Stuck, StuckDrain, TooLate,
                 Protocol, DoubleProtocol, UnknownSlot, FailedSubmit } event = Late;
    int offsetMs = 0, returned = 0, rampFrames = 0, clockReads = 0;
    bool teardown = false;
    int nowMs() {
        // The first clock read after reap timestamps the completion. Stall
        // after it, before the next render of the newly available slot.
        if (event == BeforeRender && returned == 2 && ++clockReads == 2) offsetMs += 150;
        return MusicBus::nowMs() + offsetMs;
    }
    void setLength(int slot, int packet, int bytes) {
        MusicBus::setLength(slot, packet, bytes);
        // Only 8 ms is in flight while rendering the second URB.
        if (event == PartialPrime && stats.submitted == 1 && packet == 0 && !offsetMs) offsetMs += 20;
        if ((event == MidRender || event == StopMidRender || event == FinalSlot) &&
            returned == 2 && packet == 0 && !offsetMs) {
            offsetMs += 150;
            if (event == StopMidRender) stats.stop = 1;
        }
    }
    int discard(int slot) {
        teardown = true;
        return MusicBus::discard(slot);
    }
    int submit(int slot, int packets) {
        if (event == FailedSubmit && stats.submitted == 3) return -EPROTO;
        const bool between = event == BeforeRender || event == MidRender || event == FinalSlot;
        if (event == PartialPrime && stats.submitted > 0 && rampFrames < rate / 50) {
            check(returned >= 1, "initial prime uses actual queue depth before re-submit");
            const auto format = PcmFormat::create(2, 16);
            const double peak = 0.5 * std::pow(10.0, -35.0 / 20);
            const auto& current = slots[slot];
            for (int i = 0; i < current.size && rampFrames < rate / 50; i += stride, ++rampFrames) {
                const int32_t sample = format->unpackI32(current.data + i);
                check(sample >= 0 && sample == -format->unpackI32(current.data + i + 2) &&
                      sample * 0x1p-31 <= peak + 0x1p-16, "bounded stereo after partial prime gap");
                if (!rampFrames) check(!sample, "partial prime recovery starts silent");
                if (rampFrames == rate / 50 - 1) check(std::abs(sample * 0x1p-31 - peak) <= 0x1p-16,
                                                       "partial prime recovery reaches target in 20 ms");
            }
        }
        const int primed = between ? depth + 1 : depth;
        if ((event == Late || event == Protocol || between) && stats.submitted >= primed && rampFrames < rate / 50) {
            check(returned >= primed, "drain all owned URBs before reusing any slot after a gap");
            const auto format = PcmFormat::create(2, 16);
            double peak = 0.5 * std::pow(10.0, -35.0 / 20);
            const Slot& current = slots[slot];
            if (event == FinalSlot) {
                check(current.size == 192 && format->unpackI32(current.data) == 0, "partial final re-prime begins silent");
                return MusicBus::submit(slot, packets);
            }
            // One mid-render slot was already quantized before the interruption.
            if (event == MidRender && !rampFrames) peak = std::round(peak * 32768) / 32768;
            for (int i = 0; i < current.size && rampFrames < rate / 50; i += stride, ++rampFrames) {
                const double expected = peak * rampFrames / (rate / 50 - 1);
                const double left = format->unpackI32(current.data + i) * 0x1p-31;
                const double right = format->unpackI32(current.data + i + 2) * 0x1p-31;
                check(std::abs(expected - left) <= 0x1p-16 && left == -right,
                      "re-prime from zero with 20 ms stereo ramp to unchanged software gain");
            }
        }
        return MusicBus::submit(slot, packets);
    }
    int reap(sonora::uac::ToneCompletion& c, int timeout) {
        check(timeout > 0 && timeout <= 5 && offsetMs < 1000, "bounded music poll and recovery");
        if (!teardown && (event == Stuck || (returned && event == StuckDrain))) {
            offsetMs += timeout;
            return 0;
        }
        if (!teardown && event == UnknownSlot) return -EPROTO;
        const int rc = MusicBus::reap(c, timeout);
        if (!rc || teardown) return rc;
        ++returned;
        if (returned == 1) check(stats.pending == (event == PartialPrime ? 1 : depth), "expected music queue depth");
        if (event == Protocol || event == DoubleProtocol) {
            if (returned == 1 || (event == DoubleProtocol && returned == 2)) {
                c.status = -EPROTO;
                c.underrun = true;
                expectedHead = feed.head;  // Error alone cannot prove playback advanced.
            }
        } else if (event == BeforeRender || event == MidRender || event == PartialPrime ||
                   event == StopMidRender || event == FinalSlot) {
            // Inject between reaps instead.
        } else if (returned == 1 || (event == Repeat && returned == depth + 2) ||
                   (event == Exhausted && (returned - 1) % (depth + 1) == 0)) {
            offsetMs += event == Brief ? 100 : event == TooLate ? 300 : 150;
        } else if (returned == 2) {
            if (event == Stop) stats.stop = 1;
            if (event == Detach) stats.stop = 2;
        }
        return rc;
    }
};

void checkMusicDelay(DelayedBus::Event event, PacketSpeed speed = PacketSpeed::Full, int rate = 48000) {
    using sonora::uac::IsoEvent;
    const auto plan = PacketPlan::create(speed, 1, 384, rate, 2, {rate});
    const auto pcm = PcmFormat::create(2, 16);
    MusicSource src{rate, 2, 0, static_cast<uint32_t>(rate + 1)};
    if (event == DelayedBus::FinalSlot) src.length = rate * 136 / 1000 + 24;
    Dsp64 dsp;
    dsp.configure(32, 2, 1, false, 1, rate);
    std::atomic<int> gain{-35};
    auto renderer = std::make_unique<Music>(src, dsp, *plan, *pcm, rate, rate, 2, gain);
    MusicClock feed{*renderer, plan->peakBytes};
    DelayedBus io(feed, src, *plan, 0);
    io.event = event;
    auto& s = io.stats;
    const int rc = sonora::uac::runIsoQueue(io, feed, s, io.cadence);
    const auto stage = static_cast<IsoEvent>(s.event.load());
    check(!s.pending && feed.head == io.expectedHead, "drain or cancel every slot and preserve the source clock");
    switch (event) {
        case DelayedBus::Brief:
            check(rc == 0 && stage == IsoEvent::None && !s.xruns && !s.recoveries && feed.head == src.length,
                  "100 ms worker delay fits in the 128 ms music queue");
            break;
        case DelayedBus::Late:
        case DelayedBus::BeforeRender:
        case DelayedBus::MidRender:
        case DelayedBus::Protocol:
            check(rc == 0 && s.xruns == 1 && s.underruns == 1 && s.recoveries == 1 && !s.cancelled &&
                  io.rampFrames == rate / 50 && feed.head == src.length && src.read == src.length &&
                  s.submitted == s.completed + s.errors, "single isolated fault recovers and reaches exact EOF");
            if (event != DelayedBus::Protocol) {
                check(stage == IsoEvent::LateCompletion && s.eventGapMs == 158 && !s.eventErrno &&
                      !s.errors && !s.affectedFrames, "scheduler delay distinct from kernel fault");
            } else {
                check(s.timelineFrames == src.length && s.discardedFrames == rate * 8 / 1000 &&
                      s.completedFrames + s.discardedFrames == src.length, "timeline crosses lost slot without crediting delivery");
                check(stage == IsoEvent::Completion && s.eventGapMs == 8 && s.eventErrno == EPROTO &&
                      s.errors == 1 && s.affectedFrames == rate * 8 / 1000 && s.elapsedMs == 993,
                      "failed URB never credited as delivered audio");
            }
            break;
        case DelayedBus::PartialPrime:
            check(rc == 0 && stage == IsoEvent::LateCompletion && s.eventGapMs == 28 &&
                  s.recoveries == 1 && s.xruns == 1 && s.underruns == 1 && !s.errors &&
                  io.rampFrames == rate / 50 && feed.head == src.length && s.submitted == s.completed,
                  "render delay beyond a partially primed queue recovers without losing source frames");
            break;
        case DelayedBus::FinalSlot:
            check(rc == 0 && s.recoveries == 1 && feed.head == src.length && s.completed == 18,
                  "EOF in the staged slot remains audible and completes the exact timeline");
            break;
        case DelayedBus::StopMidRender:
            check(rc == 0 && s.completed == 17 && s.submitted == 17 && !s.recoveries &&
                  feed.head < feed.renderedSourceFrames(), "stop during render never submits or credits a held slot");
            break;
        case DelayedBus::Stop:
            check(rc == 0 && s.completed == 16 && s.submitted == 16 && !s.recoveries && !s.cancelled,
                  "stop during gap drains without starting another envelope");
            break;
        case DelayedBus::Detach:
            check(rc == -ENODEV && stage == IsoEvent::Detached && s.completed == 2 && s.cancelled == 14 &&
                  !s.recoveries, "detach during recovery aborts immediately");
            break;
        case DelayedBus::Repeat:
            check(rc == 0 && s.xruns == 2 && s.recoveries == 2 && !s.cancelled && feed.head == src.length,
                  "two nearby worker stalls with successful progress recover to EOF");
            break;
        case DelayedBus::Exhausted:
            check(rc == -ETIMEDOUT && stage == IsoEvent::RecoveryExhausted && s.xruns == 4 &&
                  s.recoveries == 3 && s.cancelled == 15, "bound repeated restarts of a starving queue");
            break;
        case DelayedBus::Stuck:
        case DelayedBus::StuckDrain:
            check(rc == -ETIMEDOUT && stage == IsoEvent::NoProgress && s.eventGapMs == 300 &&
                  s.eventErrno == ETIMEDOUT && !s.recoveries && s.cancelled == 16 - s.completed,
                  "normal and recovery drains retain 300 ms watchdog");
            break;
        case DelayedBus::TooLate:
            check(rc == -ETIMEDOUT && stage == IsoEvent::LateCompletion && s.eventGapMs == 308 &&
                  !s.recoveries && s.cancelled == 15, "completion after watchdog cannot restart");
            break;
        case DelayedBus::DoubleProtocol:
            check(rc == -EPROTO && stage == IsoEvent::Completion && s.errors == 2 && !s.completed &&
                  s.cancelled == 14 && !s.recoveries, "repeated EPROTO is fatal");
            break;
        case DelayedBus::UnknownSlot:
        case DelayedBus::FailedSubmit:
            check(rc == -EPROTO && s.errors == 1 && !s.completed && !s.recoveries && s.cancelled == s.submitted &&
                  stage == (event == DelayedBus::UnknownSlot ? IsoEvent::Reap : IsoEvent::Submit),
                  "failed syscall cannot be retried as a returned slot");
            break;
    }
    s.reset();
    check(!s.event && !s.eventGapMs && !s.recoveries && !s.eventErrno && !s.affectedFrames,
          "fresh lease resets transport telemetry");
}

// The decoder stalls halfway through a packet, then stays empty through a
// second URB. Every reused buffer starts poisoned in MusicBus::buffer().
void testMusicStarvation() {
    constexpr int cutoff = 136 * 48 + 24, resume = 152 * 48, end = 48000;
    const auto plan = PacketPlan::create(PacketSpeed::Full, 1, 384, 48000, 2, {48000});
    const auto pcm = PcmFormat::create(2, 16);
    MusicSource src{48000, 2, 0, cutoff, 0, false};
    Dsp64 dsp;
    dsp.configure(32, 2, 1, false, 1, 48000);
    std::atomic<int> gain{-35};
    auto renderer = std::make_unique<Music>(src, dsp, *plan, *pcm, 48000, 48000, 2, gain);
    MusicClock feed{*renderer, plan->peakBytes};
    struct ProducerGap : MusicBus {
        MusicSource& source;
        ProducerGap(MusicClock& m, MusicSource& s, const PacketPlan& p) : MusicBus(m, s, p, 0), source(s) {
            sourceLength = end + resume - cutoff;  // USB time includes the silent interval.
        }
        int submit(int slot, int packets) {
            const Slot& s = slots[slot];
            const auto format = PcmFormat::create(2, 16);
            const double peak = 0.5 * std::pow(10.0, -35.0 / 20);
            for (int i = 0; i < s.size; i += stride) {
                const int frame = queued * 48 + i / stride;
                if (frame < cutoff - 1 || frame >= resume + 960) continue;
                const double expected = frame < resume ? 0.0 : peak * (frame - resume) / 959.0;
                const int32_t left = format->unpackI32(s.data + i), right = format->unpackI32(s.data + i + 2);
                check(std::abs(left * 0x1p-31 - expected) <= 0x1p-16 && right == -left,
                      "zero-fill partial and full packets, then ramp both channels over 20 ms");
            }
            if ((queued + packets) * 48 == resume) {
                check(feed.renderedSourceFrames() == cutoff && !feed.recoveries(),
                      "starvation never consumes missing frames or reports premature recovery");
                source.length = end;
                source.eof = true;
            }
            return MusicBus::submit(slot, packets);
        }
        int reap(sonora::uac::ToneCompletion& c, int timeout) {
            const int rc = MusicBus::reap(c, timeout);
            if (rc && expectedHead > cutoff) expectedHead -= std::min<uint64_t>(expectedHead - cutoff, resume - cutoff);
            return rc;
        }
    } io(feed, src, *plan);
    const auto& s = io.stats;
    check(sonora::uac::runIsoQueue(io, feed, io.stats, io.cadence) == 0 && s.xruns == 16 &&
          s.underruns == 16 && s.recoveries == 1 && s.completed == s.submitted && !s.errors &&
          !s.pending && feed.head == end && src.read == end, "one producer recovery without dropped PCM or drift");
}

void testMusicQueue() {
    checkMusicQueue(48000, PacketSpeed::Full, 2, 63 * 48000 + 7, 0);
    checkMusicQueue(44100, PacketSpeed::Full, 2, 4411, 0);
    checkMusicQueue(44100, PacketSpeed::High, 3, 4411, 0);
    checkMusicQueue(96000, PacketSpeed::Full, 2, 9601, 0);
    checkMusicQueue(44100, PacketSpeed::Full, 2, 44100, 1);
    checkMusicQueue(44100, PacketSpeed::High, 4, 44100, 1);
    checkMusicQueue(192000, PacketSpeed::High, 4, 192000, 2);
    for (const auto event : {DelayedBus::Brief, DelayedBus::Late, DelayedBus::Stop, DelayedBus::Detach,
                             DelayedBus::BeforeRender, DelayedBus::MidRender, DelayedBus::StopMidRender,
                             DelayedBus::PartialPrime, DelayedBus::FinalSlot, DelayedBus::Exhausted,
                             DelayedBus::Repeat, DelayedBus::Stuck, DelayedBus::StuckDrain, DelayedBus::TooLate,
                             DelayedBus::Protocol, DelayedBus::DoubleProtocol, DelayedBus::UnknownSlot,
                             DelayedBus::FailedSubmit}) checkMusicDelay(event);
    checkMusicDelay(DelayedBus::Brief, PacketSpeed::High, 44100);
    checkMusicDelay(DelayedBus::Late, PacketSpeed::High, 44100);
    checkMusicDelay(DelayedBus::MidRender, PacketSpeed::High, 44100);
    checkMusicDelay(DelayedBus::PartialPrime, PacketSpeed::High, 44100);
}

}  // namespace

int main() {
    testPacketSizing();
    testPacketMatrix();
    testPacketGuards();
    testPcmBytes();
    testPcmSweep();
    testMusicRenderer();
    testUsbExactPolicy();
    testFeedback();
    checkUsbFeedback(check);
    checkFeedbackPacing();
    testToneGain();
    testToneDurationAndStop();
    testToneQueue();
    testMusicQueue();
    testMusicStarvation();
    checkUsbStopDrain();
    std::puts("PASS: packet matrix, PCM, music renderer, feedback, tone and fake URB queue (no USB I/O)");
}
