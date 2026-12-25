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
    const int frameBytes, packetsPerSecond, peakBytes, capacityBytes;

    // confirmedRates belongs to this exact format (descriptor or clock query).
    // rawMaxPacketSize includes the USB 2.0 high-bandwidth transaction bits.
    static std::optional<PacketPlan> create(PacketSpeed speed, int interval, int rawMaxPacketSize,
                                             int rateHz, int subslotBytes,
                                             std::initializer_list<int> confirmedRates) {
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
        const int peak = ((rateHz + cadence - 1) / cadence) * bytes;
        const int capacity = payload * (1 + extra);
        if (peak > capacity) return std::nullopt;  // Never clip a fractional carry packet.
        return PacketPlan(rateHz, bytes, cadence, peak, capacity);
    }

    int nextBytes() {
        const int bytes = sizer_.Next(false, 0);
        return sizer_.last_was_clamped ? -1 : bytes;
    }

private:
    PacketPlan(int rate, int bytes, int cadence, int peak, int capacity)
        : frameBytes(bytes), packetsPerSecond(cadence), peakBytes(peak), capacityBytes(capacity),
          sizer_{rate, cadence, bytes, capacity} {}

    libuac::PacketSizer sizer_;
};

}  // namespace sonora::uac
