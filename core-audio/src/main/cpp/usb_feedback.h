#pragma once

#include "feedback.h"
#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstdint>

namespace sonora::uac {

struct FeedbackPlan {
    int endpoint = 0, width = 0, interval = 0, refresh = 0;
    bool valid(bool high) const {
        if (!endpoint) return !width && !interval && !refresh;
        if (endpoint < 0x81 || endpoint > 0x8f || refresh < 0 || refresh > 9) return false;
        return high ? width == 4 && interval >= 1 && interval <= 8
                    : width == 3 && interval == 1 && refresh > 0;
    }
    // Group up to 4 ms of IN service intervals, including at 125 us. The
    // kernel applies bInterval. A slow report never delays an OUT submission.
    static constexpr int maxPackets = 32;
    int packets() const { return endpoint ? std::max(1, (width == 4 ? 32 : 4) >> (interval - 1)) : 0; }
    int timeoutMs() const {
        const int periodUs = (width == 4 ? 125 : 1000) * (1 << std::max(interval - 1, refresh));
        return std::max(64, (periodUs * 4 + 999) / 1000);
    }
};

struct FeedbackStats {
    std::atomic<int> submitted{0}, returned{0}, pending{0}, invalid{0}, losses{0}, recoveries{0};
    std::atomic<int> rateMilliHz{0}, lastErrno{0};
    void reset() {
        submitted = returned = pending = invalid = losses = recoveries = rateMilliHz = lastErrno = 0;
    }
};

// One filter per lease. Explicit wire format only. No octave discovery, no
// implicit capture and no conversion of PCM samples. A missing IN report can
// never count as an audio completion or keep the OUT watchdog alive.
class FeedbackClock {
    libuac::FeedbackTracker tracker_;
    FeedbackStats& stats_;
    const int width_, nominal_, timeoutMs_;
    int64_t lastValid_;
    bool lost_ = false;

    void lose() {
        tracker_.ResetTrust();
        stats_.rateMilliHz = 0;
        if (!lost_) ++stats_.losses;
        lost_ = true;
    }
public:
    FeedbackClock(FeedbackPlan plan, int rate, FeedbackStats& stats, int64_t now)
        : stats_(stats), width_(plan.width), nominal_(rate), timeoutMs_(plan.timeoutMs()), lastValid_(now) {}

    void expire(int64_t now) {
        if (now - lastValid_ >= timeoutMs_ && (!lost_ || tracker_.convergence_count)) lose();
    }

    void accept(int status, const uint8_t* data, int actual, int64_t now) {
        expire(now);
        // A sparse source can deliver zero-length transactions between updates.
        if (!status && actual == 0) return;
        const bool valid = !status && data && actual == width_ && (actual == 3 || actual == 4);
        const double rate = valid ? libuac::DecodeFeedbackSample(data, actual) : 0;
        if (!valid || std::abs(rate - nominal_) > nominal_ * 0.001) {
            ++stats_.invalid;
            lose();
            return;
        }
        lastValid_ = now;
        // Require 64 consecutive good samples, then follow with a bounded 1% EMA.
        const auto change = tracker_.ApplyRate(rate, nominal_);
        if (change.trust_established && lost_) {
            ++stats_.recoveries;
            lost_ = false;
        }
        if (tracker_.trusted) stats_.rateMilliHz.store(static_cast<int>(rateHz() * 1000 + 0.5), std::memory_order_relaxed);
    }
    double rateHz() const { return tracker_.trusted ? tracker_.smoothed_hz : 0.0; }
};

// The same worker reaps IN and OUT on one borrowed usbfs FD. Only the slots
// that actually reached the kernel require cancellation after a partial prime.
class FeedbackQueue {
public:
    static constexpr int depth = 4;
    const FeedbackPlan plan;
    FeedbackClock clock;
private:
    FeedbackStats& stats_;
    bool live_[depth]{};
    bool closing_ = false;
public:
    FeedbackQueue(FeedbackPlan p, int rate, FeedbackStats& stats, int64_t now)
        : plan(p), clock(p, rate, stats, now), stats_(stats) {}
    int failure(int rc) {
        stats_.lastErrno = -rc;
        closing_ = true;
        return rc;
    }
    template<class Port> int submit(Port& port, int index) {
        if (closing_) return 0;
        if (index < 0 || index >= depth || live_[index]) return failure(-EINVAL);
        const int rc = port.submitIn(index, plan);
        if (rc < 0) return failure(rc);
        live_[index] = true;
        ++stats_.submitted;
        ++stats_.pending;
        return 0;
    }
    bool returned(int index) {
        if (index < 0 || index >= depth || !live_[index]) return false;
        live_[index] = false;
        ++stats_.returned;
        --stats_.pending;
        return true;
    }
    void stop() { closing_ = true; }
    bool closing() const { return closing_; }
    template<class Port> void cancel(Port& port) {
        stop();
        for (int i = 0; i < depth; ++i) if (live_[i]) {
            const int rc = port.discardIn(i);
            if (rc && rc != -EINVAL && !stats_.lastErrno.load()) failure(rc);
        }
    }
};

} // namespace sonora::uac
