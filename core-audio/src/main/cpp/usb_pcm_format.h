#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <optional>

namespace sonora::uac {

// Type I signed PCM only. The caller verifies the format tag and supplies one
// complete subslot. The sign bit occupies the top bit of each UAC subslot,
// so 4/24 has a zero low byte on the wire.
// ALSA S24_LE instead stores 24 bits in the low three bytes of a 32-bit word
// and may have sign extension in the high byte. It requires realignment first.
class PcmFormat {
public:
    const int subslotBytes, bitResolution;

    static std::optional<PcmFormat> create(int bytes, int bits) {
        if ((bytes == 2 && bits == 16) || (bytes == 3 && bits == 24) ||
            (bytes == 4 && (bits == 24 || bits == 32))) return PcmFormat(bytes, bits);
        return std::nullopt;
    }

    // SONORA's signed I32 ring stores the sign in bit 31, with low bits zero
    // for narrower sources. Retain the most significant bits without scaling.
    void packI32(uint8_t* dst, int32_t sample) const {
        write(dst, static_cast<uint32_t>(sample) >> (32 - bitResolution));
    }

    int32_t unpackI32(const uint8_t* src) const {
        if (padded()) ++src;
        uint32_t code = 0;
        for (int bit = 0; bit < bitResolution; bit += 8) {
            code |= static_cast<uint32_t>(*src++) << bit;
        }
        const uint32_t aligned = code << (32 - bitResolution);
        // Convert negative values without an out-of-range signed cast in C++17.
        return static_cast<int32_t>(aligned >= 0x80000000u ? aligned - (1LL << 32) : aligned);
    }

    // Quantize once at destination precision after gain and ramp. A positive
    // full-scale sample must saturate, since +1 is outside signed PCM range.
    void packNormalized(uint8_t* dst, double sample) const {
        if (!std::isfinite(sample)) sample = 0;
        const long long scale = 1LL << (bitResolution - 1);
        const auto code = std::llround(std::clamp(sample, -1.0, 1.0) * static_cast<double>(scale));
        write(dst, static_cast<uint32_t>(std::min(code, scale - 1)));
    }

private:
    PcmFormat(int bytes, int bits) : subslotBytes(bytes), bitResolution(bits) {}
    bool padded() const { return subslotBytes == 4 && bitResolution == 24; }

    void write(uint8_t* dst, uint32_t code) const {
        if (padded()) *dst++ = 0;
        for (int bit = 0; bit < bitResolution; bit += 8) {
            *dst++ = static_cast<uint8_t>(code >> bit);
        }
    }
};

}  // namespace sonora::uac
