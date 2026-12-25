#pragma once

#include "decoder_core.h"
#include "dsp_engine_64.h"
#include "usb_music_renderer.h"
#include "usb_feedback.h"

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
    FeedbackPlan feedback{};
    const int cadence, nominalRate;
    const int endpoint;
    const int64_t id;
    const uint64_t origin;
    std::atomic<uint64_t> head;
    std::atomic<bool> retired{false};

    MusicFeed(DecoderCore& core, Dsp64& dsp, PacketPlan plan, PcmFormat format, int rate,
              int outEndpoint, int64_t session, std::atomic<int>& gainDb, bool bitPerfectRequested = false)
        : source{core}, renderer(source, dsp, plan, format, core.rate, rate, core.channels, gainDb,
                                  bitPerfectRequested, core.bits),
          peak(plan.peakBytes), cadence(plan.packetsPerSecond), nominalRate(rate), endpoint(outEndpoint), id(session),
          origin(core.submitted.load()), head(origin - core.hardwareOrigin) {}

    int renderPacket(uint8_t* dst) {
        // Span the entire DSP pass as well as ring reads. On an abnormal worker
        // timeout the control thread can revoke this lease before gating core.
        auto& users = source.core.consumers;
        ++users;
        const int bytes = retired.load() ? -1 : renderer.renderPacket(dst);
        --users;
        return bytes;
    }
    bool lastPacketExact() const { return renderer.lastPacketExact(); }
    void setFeedback(double rateHz) { renderer.setFeedback(rateHz); }
    int peakBytes() const { return peak; }
    bool done() { return renderer.done(); }
    void requestStop() { renderer.requestStop(); }
    void restartAfterGap(uint8_t* staged, int bytes) { renderer.restartAfterGap(staged, bytes); }
    uint64_t renderedSourceFrames() { return renderer.renderedSourceFrames(); }
    void complete(uint64_t delta) {
        if (!retired.load(std::memory_order_acquire)) head.fetch_add(delta, std::memory_order_relaxed);
    }
    int underruns() { return renderer.underruns(); }
    int recoveries() { return renderer.recoveries(); }
};

// Called only with the consumer retired and the decoder paused. Normally the
// 20 ms fade consumes the lookahead exactly. A discarded transfer can leave
// the ring ahead. Cancel any preopen in that case and let the playlist open
// the next item sequentially. A rewind is not a user seek or track boundary.
inline int restoreUsbPause(DecoderCore& core) {
    if (core.state != DecoderCore::Paused || !core.gated.load()) return DecoderCore::InvalidState;
    if (core.submittedForTrack() <= core.actual || !core.seekable || !core.total) return 0;
    const auto generation = core.generation;
    const bool queued = core.nextSource != nullptr;
    if (queued) {
        core.haltWorker();
        core.nextReady = core.boundaryPending = false;
        core.nextSource.reset();
    }
    const int rc = core.seek(core.actual);
    if (rc != DecoderCore::Ok) return rc;
    core.generation = generation;
    return queued ? 1 : 0;
}

int runMusic(int fd, MusicFeed& feed);
} // namespace sonora::uac
