#pragma once

#include "packet_sizer.h"

#include <algorithm>
#include <initializer_list>
#include <optional>

namespace sonora::uac {

enum class PacketSpeed { Unknown, Full, High };

// One stereo alternate setting, one confirmed rate. Recreate after a rate or
// alternate-setting change so no fractional remainder crosses that boundary.
class PacketPlan {
public:
    const int frameBytes, packetsPerSecond, peakBytes, capacityBytes, nominalRate;
    const bool asynchronous;

    // confirmedRates belongs to this exact format (descriptor or clock query).
    // rawMaxPacketSize includes the USB 2.0 high-bandwidth transaction bits.
    static std::optional<PacketPlan> create(PacketSpeed speed, int interval, int rawMaxPacketSize,
                                             int rateHz, int subslotBytes,
                                             std::initializer_list<int> confirmedRates, bool asynchronous = false) {
        if ((speed != PacketSpeed::Full && speed != PacketSpeed::High) ||
            interval < 1 || interval > 16 || rawMaxPacketSize <= 0 || rawMaxPacketSize > 0x1fff ||
            subslotBytes < 2 || subslotBytes > 4 || rateHz < 44100 || rateHz > 192000 ||
            std::find(confirmedRates.begin(), confirmedRates.end(), rateHz) == confirmedRates.end()) {
            return std::nullopt;
        }
        const bool high = speed == PacketSpeed::High;
        const int payload = rawMaxPacketSize & 0x7ff;
        const int extra = rawMaxPacketSize >> 11;
        if (payload == 0 || payload > (high ? 1024 : 1023) || extra == 3 ||
            (extra && (!high || interval != 1)) ||
            (extra == 1 && payload < 513) || (extra == 2 && payload < 683)) {
            return std::nullopt;
        }
        const int ticksPerSecond = high ? 8000 : 1000;
        const int ticksPerPacket = 1 << (interval - 1);
        // PacketSizer needs an integer cadence. Longer intervals cannot fit
        // even 44.1 kHz stereo S16 in one legal transaction at these speeds.
        if (ticksPerSecond % ticksPerPacket != 0) return std::nullopt;
        const int cadence = ticksPerSecond / ticksPerPacket;
        const int bytes = 2 * subslotBytes;
        // Match FeedbackClock's +/-1000 ppm admission limit before scheduling a single URB.
        const int peakRate = asynchronous ? (rateHz * 1001 + 999) / 1000 : rateHz;
        const int peak = ((peakRate + cadence - 1) / cadence) * bytes;
        const int capacity = payload * (1 + extra);
        if (peak > capacity) return std::nullopt;  // Never clip a fractional carry packet.
        return PacketPlan(rateHz, bytes, cadence, peak, capacity, asynchronous);
    }

    void setFeedback(double rateHz) {
        if (!asynchronous) return;
        if (!(rateHz >= nominalRate * 0.999 && rateHz <= nominalRate * 1.001)) rateHz = 0;
        if (feedbackHz_ == 0 && rateHz != 0) sizer_.SeedAccumulatorFromRemainder();
        feedbackHz_ = rateHz;
    }

    int nextBytes() {
        const int bytes = sizer_.Next(feedbackHz_ > 0, feedbackHz_);
        return sizer_.last_was_clamped ? -1 : bytes;
    }

private:
    PacketPlan(int rate, int bytes, int cadence, int peak, int capacity, bool async)
        : frameBytes(bytes), packetsPerSecond(cadence), peakBytes(peak), capacityBytes(capacity),
          nominalRate(rate), asynchronous(async), sizer_{rate, cadence, bytes, capacity} {}

    libuac::PacketSizer sizer_;
    double feedbackHz_ = 0;
};

}  // namespace sonora::uac
