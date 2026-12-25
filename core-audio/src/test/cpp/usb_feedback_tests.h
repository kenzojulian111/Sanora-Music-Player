#pragma once

#include "../../main/cpp/usb_feedback.h"
#include "../../main/cpp/usb_packet_plan.h"

inline void checkUsbFeedback(void (*expect)(bool, const char*)) {
    using namespace sonora::uac;
    constexpr FeedbackPlan fs{0x84,3,1,3}, hs{0x84,4,4,0};
    expect(fs.valid(false) && hs.valid(true) && !fs.valid(true) && !hs.valid(false), "wire format and speed agree");
    expect(!FeedbackPlan{0x80,3,1,3}.valid(false) && !FeedbackPlan{0x04,3,1,3}.valid(false) &&
           !FeedbackPlan{0x84,3,1,0}.valid(false) && !FeedbackPlan{0x84,4,0,0}.valid(true) &&
           !FeedbackPlan{0x84,4,9,0}.valid(true) && !FeedbackPlan{0,4,1,0}.valid(true), "invalid IN endpoints");
    expect(fs.packets() == 4 && hs.packets() == 4 && FeedbackPlan{0x81,4,1,0}.packets() == 32,
           "bounded IN batch across microframes");
    const uint8_t full[]{0,0,12};       // 48 samples/ms, 10.14
    const uint8_t high[]{0,0,6,0};      // 6 samples/microframe, 16.16
    const uint8_t invalid[]{255,255,255,255};
    const uint8_t halfRate[]{0,0,6};
    for (const auto plan : {fs, hs}) {
        const uint8_t* payload = plan.width == 3 ? full : high;
        FeedbackStats stats;
        FeedbackClock clock(plan, 48000, stats, 0);
        for (int n = 1; n < 64; ++n) clock.accept(0, payload, plan.width, n);
        expect(!clock.rateHz(), "do not steer before convergence");
        clock.accept(0, payload, plan.width, 64);
        expect(clock.rateHz() == 48000 && stats.rateMilliHz == 48000000, "trusted feedback rate");
        clock.accept(0, nullptr, 0, 65);
        expect(clock.rateHz() == 48000 && !stats.invalid, "empty IN intervals respect bRefresh");
        clock.expire(64 + plan.timeoutMs());
        expect(!clock.rateHz() && !stats.rateMilliHz && stats.losses == 1, "timeout to nominal");
        clock.expire(160);
        expect(stats.losses == 1, "count one loss per gap");
        for (int n = 161; n < 225; ++n) clock.accept(0, payload, plan.width, n);
        expect(clock.rateHz() == 48000 && stats.recoveries == 1, "reacquire after missing feedback");
        clock.accept(0, invalid, plan.width, 225);
        clock.accept(0, nullptr, plan.width, 226);
        clock.accept(0, halfRate, 3, 227);
        clock.accept(-EIO, nullptr, plan.width, 228);
        clock.accept(0, full, plan.width == 3 ? 4 : 3, 229); // Never decode the wrong width.
        expect(!clock.rateHz() && stats.invalid == 5 && stats.losses == 2, "no stale rates or octave inference");
    }
    const uint8_t fast[]{0,2,12}; // +31.25 Hz
    FeedbackStats stats;
    FeedbackClock filter(fs,48000,stats,0);
    for (int n = 0; n < 64; ++n) filter.accept(0,full,3,n);
    filter.accept(0,fast,3,64);
    expect(filter.rateHz() > 48000 && filter.rateHz() < 48001, "one offset sample cannot jump the clock");
    expect(!PacketPlan::create(PacketSpeed::Full,1,192,48000,2,{48000},true), "reserve async headroom");
    auto pcm = PacketPlan::create(PacketSpeed::Full,1,196,48000,2,{48000},true);
    expect(pcm && pcm->peakBytes == 196, "async peak validated against endpoint");
    long long frames = 0;
    pcm->setFeedback(48031.25);
    for (int i = 0; i < 16000; ++i) {
        const int bytes = pcm->nextBytes();
        expect(bytes == 192 || bytes == 196, "clock never splits stereo frames or sends over capacity");
        frames += bytes / 4;
    }
    expect(frames == 768500, "16 seconds of fractional feedback pacing");
    pcm->setFeedback(192000);
    expect(pcm->nextBytes() == 192, "outlier fallback");
    pcm->setFeedback(47968.75);
    frames = 0;
    for (int i = 0; i < 16000; ++i) frames += pcm->nextBytes()/4;
    expect(frames == 767500, "bounded slow feedback");
    auto nominal = PacketPlan::create(PacketSpeed::Full,1,384,48000,2,{48000});
    nominal->setFeedback(48031.25);
    for (int i = 0; i < 1000; ++i) expect(nominal->nextBytes() == 192, "adaptive ignores feedback");

    struct FakePort {
        int discarded = 0;
        int submitIn(int i, FeedbackPlan) { return i == 2 ? -EIO : 0; }
        int discardIn(int i) { discarded |= 1 << i; return 0; }
    } port;
    stats.reset();
    FeedbackQueue queue(fs,48000,stats,0);
    expect(!queue.submit(port,0) && !queue.submit(port,1) && queue.returned(0) && !queue.returned(0),
           "IN return exactly once");
    expect(!queue.submit(port,0) && queue.submit(port,2) == -EIO && stats.lastErrno == EIO && stats.pending == 2,
           "partial prime tracks only successfully submitted IN URBs");
    queue.cancel(port);
    expect(port.discarded == 3 && queue.returned(1) && queue.returned(0) && stats.pending == 0 &&
           !queue.submit(port,0) && stats.submitted == stats.returned && !stats.pending, "no IN requeue after stop");
}
