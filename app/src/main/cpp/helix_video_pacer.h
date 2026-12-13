#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <vector>

namespace helix {

struct OutputStep {
    // Decoded buffers to release immediately with render = false (each counts as an output drop).
    std::vector<size_t> dropIndices;
    // Single decoded buffer to release immediately with render = true.
    bool hasRender = false;
    size_t renderIndex = 0;
    // Suggested timeout for the next AMediaCodec_dequeueOutputBuffer call (microseconds).
    int64_t nextDequeueTimeoutUs = 10000;
};

// Adaptive post-decode output drain and pacing policy.
//
// Steady low-jitter streams (e.g. direct LAN UDP) keep maxDeferredFrames == 0 and render every
// decoded frame immediately with zero added latency. When measured inter-arrival jitter rises
// (e.g. bursty cellular/tsnet delivery), up to kMaxDeferredFrames extra decoded buffers are kept
// and paced out at 3/4 of a frame period so 2-3 frame bursts do not drop frames while backlog
// still drains back to zero and latency stays strictly bounded under sustained stalls.
class VideoOutputPacer {
public:
    static constexpr int64_t kDefaultDequeueTimeoutUs = 10000;
    static constexpr size_t kMaxDeferredFrames = 2;

    explicit VideoOutputPacer(int fps)
        : framePeriodUs_(1000000 / std::clamp(fps > 0 ? fps : 60, 1, 240)) {}

    int64_t framePeriodUs() const { return framePeriodUs_; }
    double jitterUs() const { return jitterUs_; }
    size_t pendingCount() const { return pending_.size(); }

    size_t maxDeferredFrames() const {
        const double period = static_cast<double>(framePeriodUs_);
        if (jitterUs_ >= period * (2.0 / 3.0)) return kMaxDeferredFrames;
        if (jitterUs_ >= period * 0.25) return 1;
        return 0;
    }

    int64_t paceStepUs() const {
        return maxDeferredFrames() > 0 ? (framePeriodUs_ * 3) / 4 : 0;
    }

    void onFrameDecoded(size_t bufferIndex, int64_t nowUs) {
        if (hasArrival_) {
            const int64_t dtUs = nowUs >= lastArrivalUs_ ? (nowUs - lastArrivalUs_) : 0;
            // Ignore idle pauses (e.g. static desktop) so they do not inflate arrival jitter.
            if (dtUs <= framePeriodUs_ * 4) {
                const int64_t diffUs =
                    dtUs >= framePeriodUs_ ? (dtUs - framePeriodUs_) : (framePeriodUs_ - dtUs);
                const double deviationUs = static_cast<double>(diffUs);
                if (deviationUs > jitterUs_) {
                    // Fast attack: react on the first burst before deciding whether to drop.
                    jitterUs_ += (deviationUs - jitterUs_) * 0.5;
                } else {
                    // Slow decay (~4.3 s time constant at 60 fps): stay warm across multi-second
                    // jitter episodes, then return to zero buffering on clean links.
                    jitterUs_ -= (jitterUs_ - deviationUs) / 256.0;
                }
            }
        }
        lastArrivalUs_ = nowUs;
        hasArrival_ = true;
        pending_.push_back(bufferIndex);
    }

    OutputStep step(int64_t nowUs) {
        OutputStep out;
        if (pending_.empty()) {
            out.nextDequeueTimeoutUs = kDefaultDequeueTimeoutUs;
            return out;
        }

        const size_t deferredBudget = maxDeferredFrames();
        const int64_t paceUs = paceStepUs();
        const int64_t elapsedUs = nowUs >= lastRenderUs_ ? (nowUs - lastRenderUs_) : 0;
        const bool dueNow = !hasRendered_ || paceUs == 0 || elapsedUs >= paceUs;

        // When rendering immediately, keep (1 + deferredBudget) buffers before popping the head so
        // at most deferredBudget buffers remain held. While waiting for the next pacing slot, keep
        // at most deferredBudget buffers so we never starve the codec output pool.
        const size_t keepCount = dueNow ? (deferredBudget + 1) : std::max<size_t>(1, deferredBudget);
        while (pending_.size() > keepCount) {
            out.dropIndices.push_back(pending_.front());
            pending_.pop_front();
        }

        if (dueNow) {
            out.hasRender = true;
            out.renderIndex = pending_.front();
            pending_.pop_front();
            lastRenderUs_ = nowUs;
            hasRendered_ = true;
        }

        if (pending_.empty()) {
            out.nextDequeueTimeoutUs = kDefaultDequeueTimeoutUs;
        } else {
            const int64_t remainingUs = (lastRenderUs_ + paceUs) - nowUs;
            out.nextDequeueTimeoutUs = std::clamp<int64_t>(remainingUs, 0, kDefaultDequeueTimeoutUs);
        }
        return out;
    }

private:
    int64_t framePeriodUs_;
    double jitterUs_ = 0.0;
    int64_t lastArrivalUs_ = 0;
    bool hasArrival_ = false;
    int64_t lastRenderUs_ = 0;
    bool hasRendered_ = false;
    std::deque<size_t> pending_;
};

}  // namespace helix
