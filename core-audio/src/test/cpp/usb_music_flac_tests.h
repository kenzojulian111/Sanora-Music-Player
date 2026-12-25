#pragma once

#include "../../main/cpp/decoder_core.h"
#include "../../main/cpp/usb_music_feed.h"
#include <FLAC/stream_encoder.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <dirent.h>
#include <memory>
#include <unistd.h>
#include <vector>

namespace sonora::uac::flac_test {

inline int descriptors() {
    auto* dir = ::opendir("/proc/self/fd");
    if (!dir) return -1;
    int count = 0;
    while (::readdir(dir)) ++count;
    ::closedir(dir);
    return count;
}

inline double reference(double seconds) {
    return 0.5 * std::sin(2 * std::acos(-1.0) * 997 * seconds);
}

// An unlinked, seekable FLAC with a short final block. Keep a duplicate alive
// across encoder finish, then relinquish it once DecoderCore owns its copy.
inline bool fixture(DecoderCore& core, unsigned hz, unsigned bits, unsigned length) {
    std::vector<FLAC__int32> samples(2 * length);
    for (unsigned i = 0; i < length; ++i) {
        const double sample = reference(static_cast<double>(i) / hz) * (1u << (bits - 1));
        samples[2 * i] = static_cast<FLAC__int32>(std::lround(sample));
        samples[2 * i + 1] = -samples[2 * i];
    }
    std::unique_ptr<FLAC__StreamEncoder, decltype(&FLAC__stream_encoder_delete)>
        encoder(FLAC__stream_encoder_new(), FLAC__stream_encoder_delete);
    auto* e = encoder.get();
    if (!e || !FLAC__stream_encoder_set_compression_level(e, 0) ||
        !FLAC__stream_encoder_set_channels(e, 2) || !FLAC__stream_encoder_set_bits_per_sample(e, bits) ||
        !FLAC__stream_encoder_set_sample_rate(e, hz) || !FLAC__stream_encoder_set_blocksize(e, 512)) return false;
    FILE* file = std::tmpfile();
    if (!file) { std::perror("tmpfile"); return false; }
    const int fd = ::dup(::fileno(file));
    if (fd < 0) { std::fclose(file); return false; }
    const bool encoded = FLAC__stream_encoder_init_FILE(e, file, nullptr, nullptr) == FLAC__STREAM_ENCODER_INIT_STATUS_OK &&
                         FLAC__stream_encoder_process_interleaved(e, samples.data(), length);
    const bool finished = FLAC__stream_encoder_finish(e);
    const bool opened = encoded && finished && core.open(fd);
    ::close(fd);
    return opened && core.seekable && core.rate == hz && core.bits == bits &&
           core.channels == 2 && core.total == length && !core.failed;
}

// Exercise the production decoder, stereo ring, DSP and music feed. Only USB
// completion is simulated. No hardware or Android audio device is opened.
inline bool play(DecoderCore& core, bool pause) {
    // A synthetic alt for each fixture, with exactly the source rate and precision.
    const int hz = static_cast<int>(core.rate);
    const int bits = static_cast<int>(core.bits);
    const int bytes = bits / 8;
    const auto plan = PacketPlan::create(PacketSpeed::Full, 1, 1023, hz, bytes, {hz});
    const auto pcm = PcmFormat::create(bytes, bits);
    if (!plan || !pcm || !core.gated) return false;
    Dsp64 dsp;
    dsp.configure(bits, bytes, 1, false, 1, hz);
    std::atomic<int> gain{-35};
    auto feed = std::make_unique<MusicFeed>(core, dsp, *plan, *pcm, hz, 0x03, 1, gain);
    if (feed->head != 0 || core.resume() != DecoderCore::Ok) return false;
    const uint64_t origin = core.actual;
    const uint64_t samples = pause ? 60 * hz / 1000 : core.total - origin;
    const uint64_t packets = (samples * 1000 + hz - 1) / hz;
    const uint64_t ramp = hz / 50;
    const double amplitude = std::pow(10.0, -35.0 / 20.0) * (1u << (bits - 1));
    const int alignment = 1 << (32 - bits);
    for (uint64_t packet = 0; packet < packets; ++packet) {
        if (pause && packet == 40) feed->requestStop();
        uint8_t data[1023];
        const uint64_t start = packet * hz / 1000;
        const int frames = static_cast<int>((packet + 1) * hz / 1000 - start);
        const auto old = feed->head.load();
        if (old != start || feed->renderPacket(data) != frames * plan->frameBytes ||
            feed->head != old || feed->underruns()) return false;
        for (int i = 0; i < frames; ++i) {
            const uint64_t index = start + i;
            const auto* src = data + i * plan->frameBytes;
            const int left = pcm->unpackI32(src) / alignment;
            const int right = pcm->unpackI32(src + bytes) / alignment;
            if (right != -left || std::abs(left) > 0.5 * amplitude + 1.0) return false;
            if ((index == 0 || index + 1 >= samples) && left != 0) return false;
            if (index >= ramp && index + ramp < samples) {
                const double t = static_cast<double>(origin + index) / hz;
                if (std::abs(left - reference(t) * amplitude) > 1.0) return false;
            }
        }
        // Keep position frozen during transit, excluding read-ahead for the stop ramp.
        core.updatePosition(old);
        if (core.actual != origin + old) return false;
        const auto next = std::min(core.total - origin, (packet + 1) * hz / 1000);
        if (feed->renderedSourceFrames() != next) return false;
        feed->complete(next - old);
        core.updatePosition(feed->head.load());
        core.poll();
        if (core.failed || core.actual != origin + next) return false;
    }
    if (!feed->done() || core.starvation || core.consumers) return false;
    feed->retired = true;
    if (pause) return core.pause() == DecoderCore::Ok && core.state == DecoderCore::Paused && core.gated;
    return core.state == DecoderCore::Stopped && core.actual == core.total && core.eof && !core.ring.available();
}

}  // namespace sonora::uac::flac_test

inline int testMusicFlac() {
    using namespace sonora::uac::flac_test;
    const int before = descriptors();
    for (unsigned hz : {44100u, 48000u, 96000u}) {
        const unsigned bits = hz == 96000 ? 24 : 16;
        auto core = std::make_unique<DecoderCore>();
        const auto fail = [&](const char* stage) {
            std::fprintf(stderr, "FAIL: FLAC %u Hz / %u bit, %s, state=%s, frame=%llu, error=%s\n",
                hz, bits, stage, DecoderCore::name(core->state), static_cast<unsigned long long>(core->actual), core->openError);
            return 1;
        };
        // Stay within the decoder's 250 ms prefill to make offline rendering
        // independent of how the test host schedules producer and consumer.
        if (!fixture(*core, hz, bits, hz / 5 + 7)) return fail("encode or open");
        if (!play(*core, true)) return fail("initial playback and pause");
        const auto paused = core->actual;
        if (core->seek(paused) != DecoderCore::Ok || !play(*core, true)) return fail("resume at reaped position");
        const auto target = hz / 13 + 19;
        if (core->seek(target) != DecoderCore::Ok || core->actual != target || !play(*core, false)) return fail("seek and EOF");
        core->close();
        if (before >= 0 && descriptors() != before) return fail("FD count changed");
        std::printf("PASS: FLAC %u/%u -> USB %u/%u PCM, pause, resume, seek, EOF, FD %s (no USB I/O)\n",
                    hz, bits, hz, bits, before >= 0 ? "stable" : "unavailable");
    }
    return 0;
}
