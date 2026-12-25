#pragma once

#include "dsp_engine_64.h"
#include "usb_packet_plan.h"
#include "usb_pcm_format.h"

#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstring>

namespace sonora::uac {

// Separate from finite dB values. A software mute must pack exact zeros.
constexpr int kUsbMute = -1000;
constexpr int safeUsbTrim(int value) {
    return value == kUsbMute || (value >= -60 && value <= 0) ? value : -35;
}

// Allocate once on the heap before entering the USB loop. One worker owns the
// source, DSP and packet clock. Only the requested software gain is shared.
template<class Source>
class MusicRenderer {
public:
    MusicRenderer(Source& source, Dsp64& dsp, PacketPlan plan, PcmFormat pcm,
                  int sourceHz, int outputHz, int channels, std::atomic<int>& gainDb,
                  bool bitPerfectRequested = false, int sourceBits = 0)
        : source_(source), dsp_(dsp), plan_(plan), pcm_(pcm), channels_(channels),
          gainDb_(gainDb), ramp_(outputHz / 50), bypassDsp_(bitPerfectRequested),
          losslessLayout_(channels == 2 && sourceBits > 0 && sourceBits <= pcm.bitResolution) {
        if (sourceHz != outputHz || outputHz < 44100 || outputHz > 192000 ||
            (channels != 1 && channels != 2) || plan.frameBytes != pcm.subslotBytes * 2 ||
            plan.packetsPerSecond < 1000 ||
            plan.nominalRate != outputHz) return;
        for (int n = 0; n <= 60; ++n) gains_[n] = std::pow(10.0, -n / 20.0);
        gain_ = target_ = requestedGain();
        riseStep_ = 1.0 / (ramp_ - 1);
        valid_ = true;
    }

    // Scope: the most recently rendered packet, before submission. This says
    // nothing about subsequent device-side volume or DAC processing.
    bool lastPacketExact() const { return lastPacketExact_.load(std::memory_order_relaxed); }
    bool done() const { return done_; }
    uint64_t renderedSourceFrames() const { return position_; }
    void setFeedback(double rateHz) { plan_.setFeedback(rateHz); }
    int underruns() const { return underruns_; }
    int recoveries() const { return recoveries_; }

    // A drained queue must start at silence. Keep the DSP, requested gain,
    // source lookahead and fractional packet clock at their current positions.
    void restartAfterGap(uint8_t* staged, int bytes) {
        lastPacketExact_.store(false, std::memory_order_relaxed);
        if (!staged) {
            resetAttack();
            return;
        }
        // Descheduled mid-render: this unsent slot has already consumed its
        // samples and DSP state. Attenuate it in place, then continue the
        // envelope at the next frame. Preserve any existing EOF attenuation.
        const int frames = bytes / plan_.frameBytes;
        for (int i = 0; i < frames; ++i) {
            const double scale = static_cast<double>(i) / (ramp_ - 1);
            for (int channel = 0; channel < 2; ++channel) {
                pcm_.packNormalized(staged, pcm_.unpackI32(staged) * 0x1p-31 * scale);
                staged += pcm_.subslotBytes;
            }
        }
        envelope_ *= static_cast<double>(frames - 1) / (ramp_ - 1);
        // During initial priming the held slot may itself be part of the
        // start ramp. Continue from its attenuated end and reach target at
        // 20 ms, still respecting the falling envelope on starvation or EOF.
        if (playing_ && frames < ramp_) riseStep_ = (1.0 - envelope_) / (ramp_ - frames);
    }

    void requestStop() {
        if (done_ || stopLeft_ >= 0) return;
        if (!playing_) { done_ = true; return; }
        stopStart_ = envelope_;
        stopLeft_ = ramp_;
    }

    // dst has room for plan.peakBytes. Zero-fill only the unsourced tail of
    // the last packet or a starvation gap. Silence never advances position_.
    int renderPacket(uint8_t* dst) {
        if (done_) return 0;
        if (!valid_ || !dst) return -EINVAL;
        if (source_.failed()) return -EIO;
        const int bytes = plan_.nextBytes();
        if (bytes <= 0 || bytes > plan_.peakBytes) return -EINVAL;
        const int frames = bytes / plan_.frameBytes;
        if (!eof_ && stopLeft_ < 0) refill(frames);
        if (source_.failed()) return -EIO;
        int available = static_cast<int>(loaded_ - position_);
        if (stopLeft_ >= 0) available = std::min(available, stopLeft_);
        const bool draining = eof_ || stopLeft_ >= 0;
        if (draining && !available) { done_ = true; return 0; }
        if (!draining && !playing_ && available < ramp_) available = 0;
        const int count = std::min(frames, available);
        if (starved_ && count) {
            ++recoveries_;  // One restart per gap, even after many silent packets.
            starved_ = false;
        }
        const double requested = requestedGain();
        if (requested == 0 && !playing_) {
            // During starvation no samples advance gainLeft_. The next
            // source frame must remain silent even after a prolonged gap.
            gain_ = target_ = 0;
            gainLeft_ = 0;
        } else if (requested != target_) {
            target_ = requested;
            gainStep_ = (target_ - gain_) / ramp_;
            gainLeft_ = ramp_;
        }
        // An exact request bypasses DSP but never promotes gain to unity.
        // Entire packets touching an attack, release, trim ramp, silence or
        // starvation are conservatively excluded from this PCM boundary.
        const bool exact = bypassDsp_ && losslessLayout_ && gain_ == 1.0 && !gainLeft_ &&
                           playing_ && envelope_ + riseStep_ >= 1.0 && stopLeft_ < 0 && available >= frames + ramp_;
        if (exact) envelope_ = 1.0;
        for (int i = 0; i < count; ++i) {
            const int32_t* src = pending_ + (position_ % kCapacity) * channels_;
            if (exact) {
                pcm_.packI32(dst, src[0]);
                pcm_.packI32(dst + pcm_.subslotBytes, src[1]);
                dst += plan_.frameBytes;
                ++position_;
                continue;
            }
            if (gainLeft_) gain_ = --gainLeft_ ? gain_ + gainStep_ : target_;
            const double rising = playing_ ? std::min(1.0, envelope_ + riseStep_) : 0;
            const double falling = static_cast<double>(available - i - 1) / (ramp_ - 1);
            envelope_ = std::min(rising, falling);
            if (stopLeft_ >= 0) envelope_ = std::min(envelope_, stopStart_ * (stopLeft_ - i - 1) / (ramp_ - 1));
            write(dst, src[0] * 0x1p-31, 0);
            write(dst + pcm_.subslotBytes, src[channels_ - 1] * 0x1p-31, 1);
            dst += plan_.frameBytes;
            playing_ = true;
            ++position_;  // Exactly one source frame per output frame.
        }
        lastPacketExact_.store(exact, std::memory_order_relaxed);
        if (stopLeft_ >= 0) stopLeft_ -= count;
        if (count == available && draining) done_ = true;
        if (count < frames) {
            std::memset(dst, 0, (frames - count) * plan_.frameBytes);
            if (!done_) {
                ++underruns_;
                starved_ = true;
                resetAttack();
            }
        }
        return bytes;
    }

private:
    static constexpr uint32_t kCapacity = 4096;  // 20 ms + one packet at 192 kHz = 4032 frames.
    Source& source_;
    Dsp64& dsp_;
    PacketPlan plan_;
    PcmFormat pcm_;
    const int channels_;
    std::atomic<int>& gainDb_;
    const int ramp_;
    const bool bypassDsp_, losslessLayout_;
    static_assert(std::atomic<bool>::is_always_lock_free);
    std::atomic<bool> lastPacketExact_{false};
    bool valid_ = false, playing_ = false, eof_ = false, done_ = false;
    bool starved_ = false;
    int underruns_ = 0, recoveries_ = 0;
    uint64_t position_ = 0, loaded_ = 0;
    int stopLeft_ = -1, gainLeft_ = 0;
    double gains_[61], gain_ = 0, target_ = 0, gainStep_ = 0, envelope_ = 0, stopStart_ = 0;
    double riseStep_ = 0;
    int32_t pending_[kCapacity * 2];

    void resetAttack() {
        playing_ = false;
        envelope_ = 0;
        riseStep_ = 1.0 / (ramp_ - 1);
    }

    double requestedGain() const {
        const int db = gainDb_.load(std::memory_order_relaxed);
        if (db == kUsbMute) return 0;
        return gains_[db > 0 ? 35 : -std::max(-60, db)];
    }

    void write(uint8_t* dst, double value, int channel) {
        const double processed = bypassDsp_ ? value : dsp_.processSample(value, channel);
        const double limited = std::isfinite(processed) ? std::clamp(processed, -1.0, 1.0) : 0;
        pcm_.packNormalized(dst, limited * gain_ * envelope_);
    }

    void refill(int frames) {
        // Hold one ramp in reserve. Reads ahead of the rendered frame never
        // advance playback position, even when the queue is cancelled.
        const auto target = position_ + frames + ramp_;
        while (loaded_ < target) {
            const auto slot = static_cast<uint32_t>(loaded_ % kCapacity);
            const auto wanted = static_cast<uint32_t>(target - loaded_);
            const auto count = std::min({wanted, kCapacity - slot, source_.availableFrames()});
            if (!count) break;
            const auto n = source_.readRingPcm(pending_ + slot * channels_, count);
            loaded_ += n;
            if (n < count) break;
        }
        eof_ = source_.ended() && !source_.availableFrames();
    }
};

}  // namespace sonora::uac
