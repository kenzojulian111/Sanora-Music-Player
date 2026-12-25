#pragma once

#include "packet_sizer.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace sonora::uac {

// Single owner: only the USB worker advances the tone or requests its fade-out.
class ToneGenerator {
public:
    static constexpr int kRate = 48000;
    static constexpr int kPacketsPerSecond = 1000;  // Full-Speed, bInterval=1
    static constexpr int kFramesPerPacket = kRate / kPacketsPerSecond;
    static constexpr int kFrameBytes = 2 * 2;       // Stereo S16LE
    static constexpr int kPacketBytes = kFramesPerPacket * kFrameBytes;
    static constexpr int kMaxPacketBytes = 384;
    static constexpr int kRampFrames = kRate * 20 / 1000;
    static constexpr int kTotalFrames = kRate * 60;
    static_assert(kPacketBytes == 192 && kPacketBytes <= kMaxPacketBytes);
    static_assert(kRampFrames % kFramesPerPacket == 0 && kTotalFrames % kFramesPerPacket == 0);

    explicit ToneGenerator(int gainDb = -40) {
        // 440 / 48000 = 11 / 1200. One table spans exactly eleven cycles,
        // so wrapping the index preserves phase without floating-point drift.
        constexpr double tau = 6.2831853071795864769;
        const double peak = 32767.0 * std::pow(10.0, std::min(gainDb, -25) / 20.0);
        for (int i = 0; i < kPeriod; ++i) {
            samples_[i] = peak * std::sin(tau * 11 * i / kPeriod);
        }
    }

    void requestStop() {
        if (frame_ == 0) {
            end_ = 0;
        } else if (end_ - frame_ > kRampFrames) {
            // Continue from the previous envelope level, even mid fade-in.
            // Repeated stops can never restart a fade or extend the test.
            fadeStart_ = fadeIn(frame_ - 1);
            end_ = frame_ + kRampFrames;
        }
    }

    bool done() const { return frame_ >= end_; }

    // dst must hold kPacketBytes. Zero means the final packet was already rendered.
    int renderPacket(uint8_t* dst) {
        if (done()) return 0;
        if (!dst || end_ - frame_ < kFramesPerPacket) return -1;
        const int bytes = sizer_.Next(false, 0);
        if (bytes != kPacketBytes || sizer_.last_was_clamped) return -1;

        for (int i = 0; i < kFramesPerPacket; ++i, ++frame_) {
            const int remaining = end_ - frame_ - 1;
            const double envelope = remaining < kRampFrames
                ? fadeStart_ * remaining / (kRampFrames - 1)
                : fadeIn(frame_);
            const auto pcm = static_cast<uint16_t>(std::lround(samples_[frame_ % kPeriod] * envelope));
            dst[0] = dst[2] = static_cast<uint8_t>(pcm);
            dst[1] = dst[3] = static_cast<uint8_t>(pcm >> 8);
            dst += kFrameBytes;
        }
        return bytes;
    }

private:
    static constexpr int kPeriod = 1200;
    static double fadeIn(int frame) {
        return frame < kRampFrames ? static_cast<double>(frame) / (kRampFrames - 1) : 1.0;
    }

    libuac::PacketSizer sizer_{kRate, kPacketsPerSecond, kFrameBytes, kMaxPacketBytes};
    std::array<double, kPeriod> samples_;
    int frame_ = 0;
    int end_ = kTotalFrames;
    double fadeStart_ = 1.0;
};

}  // namespace sonora::uac
