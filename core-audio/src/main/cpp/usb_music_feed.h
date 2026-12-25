#pragma once

#include "decoder_core.h"
#include "dsp_engine_64.h"
#include "usb_music_renderer.h"

namespace sonora::uac {

// The control thread holds the engine mutex for prepare / retire only. The USB
// worker borrows the existing decoder and DSP, without a second decode engine.
struct MusicSource {
    DecoderCore& core;
    uint32_t readRingPcm(int32_t* dst, uint32_t frames) { return core.readRingPcm(dst, frames); }
    uint32_t availableFrames() const { return core.ring.available() / core.channels; }
    bool ended() const { return core.eof.load(std::memory_order_acquire); }
    bool failed() const { return core.failed.load(); }
};

class MusicFeed {
    MusicSource source;
    MusicRenderer<MusicSource> renderer;
    const int peak;
public:
    const int cadence;
    const int endpoint;
    const int64_t id;
    std::atomic<uint64_t> head;
    std::atomic<bool> retired{false};

    MusicFeed(DecoderCore& core, Dsp64& dsp, PacketPlan plan, PcmFormat format, int rate,
              int outEndpoint, int64_t session, std::atomic<int>& gainDb)
        : source{core}, renderer(source, dsp, plan, format, core.rate, rate, core.channels, gainDb),
          peak(plan.peakBytes), cadence(plan.packetsPerSecond), endpoint(outEndpoint), id(session),
          head(core.submitted.load() - core.hardwareOrigin) {}

    int renderPacket(uint8_t* dst) {
        // Span the entire DSP pass as well as ring reads. On an abnormal worker
        // timeout the control thread can revoke this lease before gating core.
        auto& users = source.core.consumers;
        ++users;
        const int bytes = retired.load() ? -1 : renderer.renderPacket(dst);
        --users;
        return bytes;
    }
    int peakBytes() const { return peak; }
    bool done() { return renderer.done(); }
    void requestStop() { renderer.requestStop(); }
    void restartAfterGap(uint8_t* staged, int bytes) { renderer.restartAfterGap(staged, bytes); }
    uint64_t renderedSourceFrames() { return renderer.renderedSourceFrames(); }
    void complete(uint64_t delta) { head.fetch_add(delta, std::memory_order_relaxed); }
    int underruns() { return renderer.underruns(); }
    int recoveries() { return renderer.recoveries(); }
};

int runMusic(int fd, MusicFeed& feed);
} // namespace sonora::uac
