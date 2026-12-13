#include "helix_video_pacer.h"

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>

namespace {

#define HELIX_CHECK(cond)                                                               \
    do {                                                                                \
        if (!(cond)) {                                                                  \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond);        \
            std::exit(1);                                                               \
        }                                                                               \
    } while (false)

struct DecodedArrival {
    size_t index;
    int64_t arrivalUs;
};

struct SimulationResult {
    size_t rendered = 0;
    size_t dropped = 0;
    size_t peakPending = 0;
    int64_t maxAddedLatencyUs = 0;
    int64_t finalFrameLatencyUs = 0;
    size_t finalMaxDeferred = 0;
};

// Models the previous outputLoop rule in helix_video.cpp: whenever more than one decoded buffer is
// ready at the same dequeue turn, drop every older buffer and render only the newest one.
SimulationResult simulateLegacyDrain(const std::vector<DecodedArrival>& arrivals) {
    SimulationResult result;
    size_t i = 0;
    while (i < arrivals.size()) {
        const int64_t batchTime = arrivals[i].arrivalUs;
        size_t batchCount = 0;
        while (i < arrivals.size() && arrivals[i].arrivalUs <= batchTime) {
            ++batchCount;
            ++i;
        }
        result.dropped += batchCount - 1;
        result.rendered += 1;
    }
    return result;
}

// Drives helix::VideoOutputPacer with the same wake/drain/release protocol as helix_video.cpp.
SimulationResult simulateAdaptivePacer(int fps, const std::vector<DecodedArrival>& arrivals) {
    helix::VideoOutputPacer pacer(fps);
    SimulationResult result;
    std::vector<int> releaseCount(arrivals.size(), 0);

    size_t nextArrival = 0;
    int64_t nowUs = 0;
    int64_t dequeueTimeoutUs = helix::VideoOutputPacer::kDefaultDequeueTimeoutUs;

    while (nextArrival < arrivals.size() || pacer.pendingCount() > 0) {
        if (nextArrival < arrivals.size()) {
            const int64_t nextArrivalUs = arrivals[nextArrival].arrivalUs;
            if (pacer.pendingCount() == 0) {
                nowUs = nextArrivalUs;
            } else {
                const int64_t timeoutWakeUs = nowUs + dequeueTimeoutUs;
                nowUs = nextArrivalUs < timeoutWakeUs ? nextArrivalUs : timeoutWakeUs;
            }
        } else {
            nowUs += dequeueTimeoutUs;
        }

        while (nextArrival < arrivals.size() && arrivals[nextArrival].arrivalUs <= nowUs) {
            pacer.onFrameDecoded(arrivals[nextArrival].index, nowUs);
            ++nextArrival;
        }

        const helix::OutputStep action = pacer.step(nowUs);
        for (size_t dropIdx : action.dropIndices) {
            HELIX_CHECK(dropIdx < releaseCount.size());
            releaseCount[dropIdx] += 1;
            result.dropped += 1;
        }
        if (action.hasRender) {
            HELIX_CHECK(action.renderIndex < releaseCount.size());
            releaseCount[action.renderIndex] += 1;
            result.rendered += 1;
            const int64_t addedLatencyUs = nowUs - arrivals[action.renderIndex].arrivalUs;
            HELIX_CHECK(addedLatencyUs >= 0);
            if (addedLatencyUs > result.maxAddedLatencyUs) {
                result.maxAddedLatencyUs = addedLatencyUs;
            }
            result.finalFrameLatencyUs = addedLatencyUs;
        }
        if (pacer.pendingCount() > result.peakPending) {
            result.peakPending = pacer.pendingCount();
        }
        // Decoder buffer pool safety: never hold more than kMaxDeferredFrames between waits.
        HELIX_CHECK(pacer.pendingCount() <= helix::VideoOutputPacer::kMaxDeferredFrames);
        dequeueTimeoutUs = action.nextDequeueTimeoutUs;
    }

    HELIX_CHECK(result.rendered + result.dropped == arrivals.size());
    for (size_t i = 0; i < releaseCount.size(); ++i) {
        HELIX_CHECK(releaseCount[i] == 1);
    }
    result.finalMaxDeferred = pacer.maxDeferredFrames();
    return result;
}

void testSteady60FpsUnchanged() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;  // 16,666 us
    constexpr size_t kFrames = 60;

    std::vector<DecodedArrival> arrivals;
    arrivals.reserve(kFrames);
    for (size_t i = 0; i < kFrames; ++i) {
        arrivals.push_back({i, static_cast<int64_t>(i) * kPeriodUs});
    }

    // Hand-derived: steady 60 fps has dt == kPeriodUs (0 jitter), so both rules render all 60
    // frames with 0 drops and 0 us added latency.
    const auto legacy = simulateLegacyDrain(arrivals);
    HELIX_CHECK(legacy.rendered == 60);
    HELIX_CHECK(legacy.dropped == 0);

    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.rendered == 60);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.peakPending == 0);
    HELIX_CHECK(adaptive.maxAddedLatencyUs == 0);
    HELIX_CHECK(adaptive.finalMaxDeferred == 0);
}

void testTwoFrameBurstsAt60Fps() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;  // 16,666 us
    constexpr size_t kCycles = 6;
    constexpr size_t kFramesPerCycle = 5;

    // Every 5-frame cycle: frames 0, 1, 2 arrive steadily; frame 3 is delayed by one interval and
    // lands together with frame 4 at +4 * kPeriodUs (6 bursts across 30 frames).
    std::vector<DecodedArrival> arrivals;
    size_t idx = 0;
    for (size_t c = 0; c < kCycles; ++c) {
        const int64_t baseUs = static_cast<int64_t>(c * kFramesPerCycle) * kPeriodUs;
        arrivals.push_back({idx++, baseUs + 0 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 1 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 2 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 4 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 4 * kPeriodUs});
    }

    // Hand-derived legacy: drops frame 3 of each 5-frame cycle -> 6 dropped, 24 rendered.
    const auto legacy = simulateLegacyDrain(arrivals);
    HELIX_CHECK(legacy.dropped == 6);
    HELIX_CHECK(legacy.rendered == 24);

    // Hand-derived adaptive: fast-attack jitter reaches 12,499.5 us on the first burst, enabling
    // deferred pacing (paceStep = 12,499 us). Frame 3 renders immediately; frame 4 renders +12.5 ms
    // later; backlog drains back to 0 ms by frame 2 of the next cycle -> 0 dropped, 30 rendered.
    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.rendered == 30);
    HELIX_CHECK(adaptive.peakPending == 1);
}

void testThreeFrameBurstsAt60Fps() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;  // 16,666 us
    constexpr size_t kCycles = 6;
    constexpr size_t kFramesPerCycle = 6;

    // Every 6-frame cycle: frames 0, 1, 2 arrive steadily; frames 3, 4, 5 arrive together at
    // +5 * kPeriodUs (3-frame burst, 6 cycles = 36 frames).
    std::vector<DecodedArrival> arrivals;
    size_t idx = 0;
    for (size_t c = 0; c < kCycles; ++c) {
        const int64_t baseUs = static_cast<int64_t>(c * kFramesPerCycle) * kPeriodUs;
        arrivals.push_back({idx++, baseUs + 0 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 1 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 2 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 5 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 5 * kPeriodUs});
        arrivals.push_back({idx++, baseUs + 5 * kPeriodUs});
    }

    // Hand-derived legacy: drops 2 frames per 3-frame burst -> 12 dropped, 24 rendered.
    const auto legacy = simulateLegacyDrain(arrivals);
    HELIX_CHECK(legacy.dropped == 12);
    HELIX_CHECK(legacy.rendered == 24);

    // Hand-derived adaptive: 3-frame burst raises jitter to 16,666 us (>= 2/3 * period), raising
    // maxDeferredFrames to 2. Frame 3 renders immediately; frames 4 and 5 pace out at 12,499 us
    // steps and the queue empties before the next cycle's burst -> 0 dropped, 36 rendered.
    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.rendered == 36);
    HELIX_CHECK(adaptive.peakPending == 2);
}

void testStaggeredOneMsThreeFrameBurst() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;

    // Frames 3, 4, 5 arrive 1 ms apart after a 2-frame cellular hiccup (3-frame staggered burst).
    std::vector<DecodedArrival> arrivals = {
        {0, 0},
        {1, 1 * kPeriodUs},
        {2, 2 * kPeriodUs},
        {3, 5 * kPeriodUs - 2000},
        {4, 5 * kPeriodUs - 1000},
        {5, 5 * kPeriodUs},
        {6, 6 * kPeriodUs},
        {7, 7 * kPeriodUs},
        {8, 8 * kPeriodUs},
    };

    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.rendered == 9);
    HELIX_CHECK(adaptive.peakPending == 2);
}

void testRunawayBurstCapsLatencyAndDropsExcess() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;

    // Two steady frames followed by a 5-frame stall dump at +5 * kPeriodUs (7 frames total).
    std::vector<DecodedArrival> arrivals = {
        {0, 0},
        {1, 1 * kPeriodUs},
        {2, 6 * kPeriodUs},
        {3, 6 * kPeriodUs},
        {4, 6 * kPeriodUs},
        {5, 6 * kPeriodUs},
        {6, 6 * kPeriodUs},
    };

    // Hand-derived adaptive: maxDeferredFrames caps at 2, so on a 5-frame simultaneous dump the
    // oldest 2 stale frames (2, 3) are dropped immediately, frame 4 renders immediately, and frames
    // 5 and 6 pace out -> 2 dropped, 5 rendered.
    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 2);
    HELIX_CHECK(adaptive.rendered == 5);
    HELIX_CHECK(adaptive.peakPending == helix::VideoOutputPacer::kMaxDeferredFrames);
}

void testDecaysBackToZeroLatencyOnCleanLink() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;

    // One initial 2-frame burst followed by 600 steady frames (~10 s).
    std::vector<DecodedArrival> arrivals;
    size_t idx = 0;
    arrivals.push_back({idx++, 0});
    arrivals.push_back({idx++, 2 * kPeriodUs});
    arrivals.push_back({idx++, 2 * kPeriodUs});
    for (size_t i = 3; i < 603; ++i) {
        arrivals.push_back({idx++, static_cast<int64_t>(i) * kPeriodUs});
    }

    // Hand-derived: initial burst absorbed (0 drops), then jitter decays below 0.25 * period
    // (~4.2 ms) well within 10 s, returning maxDeferredFrames to 0 and final frame latency to 0 us.
    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.rendered == 603);
    HELIX_CHECK(adaptive.finalMaxDeferred == 0);
    HELIX_CHECK(adaptive.finalFrameLatencyUs == 0);
}

void testIdlePauseDoesNotInflateJitter() {
    constexpr int kFps = 60;
    constexpr int64_t kPeriodUs = 1000000 / kFps;

    // Steady frames, a 500 ms idle desktop pause (> 4 * period), then steady frames again.
    std::vector<DecodedArrival> arrivals = {
        {0, 0},
        {1, kPeriodUs},
        {2, 2 * kPeriodUs},
        {3, 2 * kPeriodUs + 500000},
        {4, 3 * kPeriodUs + 500000},
        {5, 4 * kPeriodUs + 500000},
    };

    const auto adaptive = simulateAdaptivePacer(kFps, arrivals);
    HELIX_CHECK(adaptive.dropped == 0);
    HELIX_CHECK(adaptive.rendered == 6);
    HELIX_CHECK(adaptive.maxAddedLatencyUs == 0);
    HELIX_CHECK(adaptive.finalMaxDeferred == 0);
}

}  // namespace

int main() {
    testSteady60FpsUnchanged();
    testTwoFrameBurstsAt60Fps();
    testThreeFrameBurstsAt60Fps();
    testStaggeredOneMsThreeFrameBurst();
    testRunawayBurstCapsLatencyAndDropsExcess();
    testDecaysBackToZeroLatencyOnCleanLink();
    testIdlePauseDoesNotInflateJitter();
    std::puts("helix_video_pacer_test: all 7 tests passed");
    return 0;
}
