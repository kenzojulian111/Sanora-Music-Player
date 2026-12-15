#include "resampler_64.h"
#include <chrono>
#include <cstdio>
#include <cstdlib>

static void check(bool ok, const char* problem) {
    if (!ok) {
        std::fprintf(stderr, "FAIL %s\n", problem);
        std::exit(1);
    }
}

// Stereo quadrature isolates alias energy without phase or FFT-bin assumptions.
using Stereo = std::vector<int32_t>;
static Stereo tone(int rate, double hz, int frames) {
    Stereo input(2 * frames);
    for (int i = 0; i < frames; ++i) {
        const double angle = 6.283185307179586 * hz * i / rate;
        input[2*i] = std::lround(1073741824.0 * std::cos(angle));
        input[2*i+1] = std::lround(1073741824.0 * std::sin(angle));
    }
    return input;
}

static std::vector<double> render(Sinc64& filter, const Stereo& input, int block = 256, bool stalls = false) {
    filter.reset();
    std::vector<double> out(input.size() + 2 * block);
    size_t index = 0, samples = 0;
    unsigned calls = 0;
    while (true) {
        const int n = filter.render(out.data() + samples, block, 2, [&](int32_t* frame) {
            if (stalls && ++calls % 31 == 0) return 0;
            if (index == input.size()) return -1;
            frame[0] = input[index++];
            frame[1] = input[index++];
            return 1;
        });
        if (n < 0) break;
        check(n || stalls, "zero during uninterrupted playback");
        samples += 2 * n;
        check(samples <= input.size(), "upsampled");
    }
    out.resize(samples);
    return out;
}

static void boundaries() {
    Sinc64 f;
    check(f.configure(44100, 44100) && !f.enabled(), "equal-rate bypass");
    check(!f.configure(44100, 48000) && !f.enabled(), "upsampling accepted");
    check(!f.configure(0, 0) && !f.configure(48000, 0), "invalid rates accepted");
    for (int from : {96000, 96001}) {
        f.configure(from, 44100);
        const auto input = tone(from, 1001, 7001);
        const auto output = render(f, input);
        check(output.size() == size_t(2) * ((7001 * 44100 + from - 1) / from), "fractional output length");
        check(output == render(f, input, 13, true), "block boundary, seek or stall changed PCM");
        check(render(f, {}).empty() && render(f, Stereo(2, 0)) == std::vector<double>(2, 0), "history leaked across reset");
    }
    f.configure(96000, 48000);
    Stereo step(4096, 0);
    for (int i = 2048; i < 4096; i += 2) step[i] = INT32_MAX;
    const auto output = render(f, step);
    check(*std::max_element(output.begin(), output.end()) > 1.01, "intersample peak was clipped");
    for (size_t i = 1; i < output.size(); i += 2) check(output[i] == 0, "channel bleed or dither");
    check(f.configure(48000, 48000) && !f.enabled(), "lingering filter after route change");
}

static double gain(Sinc64& filter, int source, int target, double nyquist) {
    const auto output = render(filter, tone(source, nyquist * target / 2, 1536 * source / target));
    double sum = 0;
    for (size_t i = 256; i < output.size() - 256; ++i) sum += output[i] * output[i];
    return 10 * std::log10(8 * sum / (output.size() - 512));
}

static double phaseAt(Sinc64& filter, int source, int target, double hz) {
    const auto y = render(filter, tone(source, hz, 1536 * source / target));
    double re = 0, im = 0;
    for (size_t i = 128; i < y.size()/2 - 128; ++i) {
        const double angle = 6.283185307179586 * hz * i / target;
        re += y[2*i]*std::cos(angle) + y[2*i+1]*std::sin(angle);
        im += y[2*i+1]*std::cos(angle) - y[2*i]*std::sin(angle);
    }
    return std::atan2(im, re);
}

static void benchmark(int source, int target) {
    Sinc64 filter;
    check(filter.configure(source, target) && filter.enabled(), "valid downsampling refused");
    double minGain = 0, maxGain = 0, stop = -200;
    for (int step = 0; step <= 128; ++step) {
        const double level = gain(filter, source, target, 0.87 * step / 128);
        minGain = std::min(minGain, level);
        maxGain = std::max(maxGain, level);
        stop = std::max(stop, gain(filter, source, target, 1 + (double(source)/target-1) * step / 128));
    }
    const double alias = gain(filter, source, target, 1.2);
    const int stride = source / std::gcd(source, target);
    const int center = stride * (filter.taps() / stride + 1);
    Stereo impulse((center + filter.taps()) * 2);
    impulse[center*2] = INT32_MAX;
    const auto response = render(filter, impulse);
    const auto peak = std::max_element(response.begin(), response.end()) - response.begin();
    const int delay = int(peak/2 - int64_t(center)*target/source);
    const double groupDelay = (phaseAt(filter, source, target, 900) - phaseAt(filter, source, target, 1100)) * target / (6.283185307179586 * 200);
    int pulled = 0;
    double first = 0;
    filter.reset();
    filter.render(&first, 1, 1, [&](int32_t* frame) { *frame = 0; ++pulled; return 1; });
    const auto input = tone(source, 997, source);
    std::array<double, 7> elapsed{};
    for (double& sample : elapsed) {
        const auto start = std::chrono::steady_clock::now();
        const auto data = render(filter, input);
        sample = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
        check(data.size() == size_t(2 * target) && data[target] < -0.49, "997 Hz reference mismatch");
    }
    std::sort(elapsed.begin(), elapsed.end());
    std::printf("%d -> %d Hz taps=%d phases=%d bytes=%zu ripple=%.7f dB stop=%.2f dB alias=%.2f dB peak=%d group=%.7f frames lookahead=%d (%.3f ms) median=%.3f ms/s\n",
        source, target, filter.taps(), filter.phaseCount(), filter.memoryBytes(), maxGain-minGain, stop, alias, delay, groupDelay, pulled-1, 1000.0*(pulled-1)/source, elapsed[3]);
    check(!delay && std::abs(groupDelay) < 0.001 && pulled-1 == filter.taps()/2, "filter delay");
    check(maxGain-minGain < 0.002 && stop < -80 && alias < -80, "response bounds");
}

int main() {
    boundaries();
    benchmark(96000, 48000);
    benchmark(96000, 44100);
    benchmark(192000, 48000);
    benchmark(384000, 48000);
}
