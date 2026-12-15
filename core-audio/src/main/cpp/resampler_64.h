#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <numeric>
#include <vector>

class Sinc64 {
    // Keep the transition band proportional to output Nyquist, even at high decimation ratios.
    static constexpr int outputRadius = 80;
    static constexpr int maxRadius = 16384;
    static constexpr int tableDoubles = 262144;
    std::vector<double> coefficients;
    using Frame = std::array<int32_t, 2>;
    std::vector<Frame> history;
    uint64_t consumed = 0, position = 0, end = UINT64_MAX;
    unsigned input = 0, output = 0;
    int radius = 0, phases = 0;

    static double i0(double x) {
        double sum = 1, term = 1;
        for (int i = 1; i <= 20; ++i) {
            term *= x * x / (4 * i * i);
            sum += term;
        }
        return sum;
    }
public:
    static constexpr double beta = 8.6, cutoff = 0.93;
    int taps() const { return 2 * radius; }
    int phaseCount() const { return phases; }
    bool enabled() const { return output != 0; }
    size_t memoryBytes() const {
        return sizeof(*this) + coefficients.capacity() * sizeof(double) + history.capacity() * sizeof(Frame);
    }
    void reset() {
        consumed = position = 0;
        end = UINT64_MAX;
        std::fill(history.begin(), history.end(), Frame{});
    }
    bool configure(unsigned source, unsigned target) {
        if (!target || target >= source) {
            *this = Sinc64{};
            return target && source == target;
        }
        input = source;
        output = target;
        radius = std::min<uint64_t>(maxRadius, (uint64_t(outputRadius) * input + output - 1) / output);
        // Common rational ratios use exact phases. Unusual rates interpolate bounded tables.
        phases = std::min<unsigned>(std::min(512, tableDoubles / taps()), output / std::gcd(input, output));
        coefficients.resize((phases + 1) * taps());
        history.resize(2 * taps());
        reset();
        const double scale = 3.141592653589793 * cutoff * output / input;
        for (int phase = 0; phase <= phases; ++phase) {
            double* row = coefficients.data() + phase * taps();
            double sum = 0;
            for (int i = 0; i < taps(); ++i) {
                const double x = i - radius + 1 - double(phase) / phases;
                const double t = scale * x;
                row[i] = (t == 0 ? 1 : std::sin(t) / t) * i0(beta * std::sqrt(std::max(0., 1 - x*x/(radius*radius))));
                sum += row[i];
            }
            for (int i = 0; i < taps(); ++i) row[i] /= sum;
        }
        return true;
    }

    // Pull one left-aligned I32 frame. Zero means starvation, negative means EOF.
    template<class Pull> int render(double* dst, int frames, int channels, Pull pull) {
        if (!enabled() || channels < 1 || channels > 2) return -1;
        int made = 0;
        while (made < frames) {
            const uint64_t center = position / output;
            while (consumed <= center + radius) {
                if (center >= end) return made ? made : -1;
                const int index = consumed % taps();
                auto& frame = history[index];
                if (consumed < end) {
                    const int count = pull(frame.data());
                    if (!count) return made;
                    if (count < 0) {
                        end = consumed;
                        if (center >= end) return made ? made : -1;
                    }
                }
                if (consumed >= end) frame = {};
                // Mirror the ring so the inner product always reads a contiguous window.
                history[index + taps()] = frame;
                ++consumed;
            }
            const uint64_t phase = (position % output) * phases;
            const double* row = coefficients.data() + (phase / output) * taps();
            const double fraction = double(phase % output) / output;
            const Frame* window = history.data() + consumed % taps();
            // Pair taps to keep two independent stereo sums in registers.
            double even[2]{}, odd[2]{};
            auto weight = [&](int i) {
                return fraction == 0 ? row[i] : row[i] + fraction * (row[taps()+i] - row[i]);
            };
            for (int i = 0; i < taps(); i += 2) {
                const double a = weight(i), b = weight(i + 1);
                for (int ch = 0; ch < 2; ++ch) {
                    even[ch] += window[i][ch] * a;
                    odd[ch] += window[i+1][ch] * b;
                }
            }
            for (int ch = 0; ch < channels; ++ch) *dst++ = (even[ch] + odd[ch]) / 2147483648.0;
            position += input;
            ++made;
        }
        return made;
    }
};
