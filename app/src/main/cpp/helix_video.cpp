// Native video path: moonlight-common-c decode units -> AMediaCodec -> ANativeWindow (zero copy).
#include "helix_common.h"
#include "helix_video_pacer.h"

#include <android/native_window.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>

#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <thread>
#include <vector>
#ifdef HELIX_STREAM_DIAGNOSTICS
#include <unordered_map>
#endif

#include "Limelight.h"

namespace helix {
namespace {

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

int64_t nowUs() {
    using namespace std::chrono;
    return duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count();
}

struct VideoState {
    std::mutex mutex;
    ANativeWindow* window = nullptr;

    // Negotiated stream description (valid between setup and cleanup).
    bool configured = false;
    bool running = false;
    int format = 0;
    int width = 0;
    int height = 0;
    int fps = 60;

    AMediaCodec* codec = nullptr;
    std::thread outputThread;
    std::atomic<bool> outputStop{false};
    std::atomic<bool> codecFailed{false};

    // Until an IDR frame arrives after (re)creating the decoder, everything else is dropped.
    bool waitingForIdr = true;
    int64_t lastIdrRequestMs = 0;

    std::vector<uint8_t> configBuf;
    std::vector<uint8_t> picBuf;

    std::atomic<int64_t> submitted{0};
    std::atomic<int64_t> rendered{0};
    std::atomic<int64_t> dropped{0};
    std::atomic<int64_t> bytes{0};
    std::vector<std::string> decoderCandidates;
#ifdef HELIX_STREAM_DIAGNOSTICS
    std::atomic<int64_t> outputDropped{0};
    std::mutex decoderTimingMutex;
    std::unordered_map<int64_t, std::chrono::steady_clock::time_point> decoderInputs;
    double decoderTotalMs = 0;
    int64_t decoderSamples = 0;
#endif
};

VideoState g;

#ifdef HELIX_STREAM_DIAGNOSTICS
void recordDecoderOutput(int64_t ptsUs) {
    const auto now = std::chrono::steady_clock::now();
    std::lock_guard<std::mutex> lock(g.decoderTimingMutex);
    const auto input = g.decoderInputs.find(ptsUs);
    if (input == g.decoderInputs.end()) return;
    g.decoderTotalMs += std::chrono::duration<double, std::milli>(now - input->second).count();
    ++g.decoderSamples;
    g.decoderInputs.erase(input);
}
#endif

const char* mimeFor(int format) {
    if (format & VIDEO_FORMAT_MASK_H264) return "video/avc";
    if (format & VIDEO_FORMAT_MASK_H265) return "video/hevc";
    if (format & VIDEO_FORMAT_MASK_AV1) return "video/av01";
    return nullptr;
}

void outputLoop(AMediaCodec* codec, int fps, std::atomic<bool>* stop, std::atomic<bool>* failed) {
    VideoOutputPacer pacer(fps);
    int64_t dequeueTimeoutUs = VideoOutputPacer::kDefaultDequeueTimeoutUs;

    while (!stop->load(std::memory_order_acquire)) {
        AMediaCodecBufferInfo info;
        ssize_t idx = AMediaCodec_dequeueOutputBuffer(codec, &info, dequeueTimeoutUs);
        if (idx >= 0) {
#ifdef HELIX_STREAM_DIAGNOSTICS
            recordDecoderOutput(info.presentationTimeUs);
#endif
            pacer.onFrameDecoded(static_cast<size_t>(idx), nowUs());
            // Drain any additional decoded frames without blocking so the pacer sees the full burst.
            for (;;) {
                AMediaCodecBufferInfo next;
                ssize_t nidx = AMediaCodec_dequeueOutputBuffer(codec, &next, 0);
                if (nidx >= 0) {
#ifdef HELIX_STREAM_DIAGNOSTICS
                    recordDecoderOutput(next.presentationTimeUs);
#endif
                    pacer.onFrameDecoded(static_cast<size_t>(nidx), nowUs());
                } else if (nidx == AMEDIACODEC_INFO_TRY_AGAIN_LATER ||
                           nidx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED ||
                           nidx == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) {
                    break;
                } else {
                    LOGE("Video decoder output error %zd", nidx);
                    failed->store(true, std::memory_order_release);
                    return;
                }
            }
        } else if (idx == AMEDIACODEC_INFO_TRY_AGAIN_LATER ||
                   idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED ||
                   idx == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) {
            // Fall through so any deferred frame whose pacing slot arrived is still released.
        } else {
            LOGE("Video decoder output error %zd", idx);
            failed->store(true, std::memory_order_release);
            break;
        }

        const OutputStep action = pacer.step(nowUs());
        for (size_t dropIdx : action.dropIndices) {
            AMediaCodec_releaseOutputBuffer(codec, dropIdx, false);
#ifdef HELIX_STREAM_DIAGNOSTICS
            g.outputDropped.fetch_add(1, std::memory_order_relaxed);
#else
            g.dropped.fetch_add(1, std::memory_order_relaxed);
#endif
        }
        if (action.hasRender) {
            AMediaCodec_releaseOutputBuffer(codec, action.renderIndex, true);
            g.rendered.fetch_add(1, std::memory_order_relaxed);
        }
        dequeueTimeoutUs = action.nextDequeueTimeoutUs;
    }
}

// Caller holds g.mutex.
void destroyDecoderLocked() {
    if (g.codec == nullptr) return;
    g.outputStop.store(true, std::memory_order_release);
    AMediaCodec* codec = g.codec;
    // Stopping the codec unblocks a pending dequeueOutputBuffer.
    AMediaCodec_stop(codec);
    if (g.outputThread.joinable()) g.outputThread.join();
    AMediaCodec_delete(codec);
    g.codec = nullptr;
#ifdef HELIX_STREAM_DIAGNOSTICS
    {
        std::lock_guard<std::mutex> lock(g.decoderTimingMutex);
        g.decoderInputs.clear();
    }
#endif
    g.codecFailed.store(false, std::memory_order_release);
    g.waitingForIdr = true;
}

AMediaCodec* startDecoder(const char* name, const char* mime, AMediaFormat* format, ANativeWindow* window) {
    const char* label = name != nullptr ? name : mime;
    AMediaCodec* codec = name != nullptr ? AMediaCodec_createCodecByName(name) : AMediaCodec_createDecoderByType(mime);
    if (codec == nullptr) {
        LOGW("Could not create video decoder %s", label);
        return nullptr;
    }
    media_status_t status = AMediaCodec_configure(codec, format, window, nullptr, 0);
    if (status == AMEDIA_OK) {
        status = AMediaCodec_start(codec);
        if (status == AMEDIA_OK) return codec;
        LOGW("Could not start video decoder %s (%d)", label, status);
    } else {
        LOGW("Could not configure video decoder %s (%d)", label, status);
    }
    AMediaCodec_delete(codec);
    return nullptr;
}

// Caller holds g.mutex.
bool createDecoderLocked() {
    if (g.window == nullptr || !g.configured) return false;
    const char* mime = mimeFor(g.format);
    if (mime == nullptr) return false;

    AMediaFormat* fmt = AMediaFormat_new();
    if (fmt == nullptr) return false;
    AMediaFormat_setString(fmt, AMEDIAFORMAT_KEY_MIME, mime);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_WIDTH, g.width);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_HEIGHT, g.height);
    AMediaFormat_setInt32(fmt, "low-latency", 1);
    AMediaFormat_setInt32(fmt, "priority", 0);  // realtime
    AMediaFormat_setInt32(fmt, "operating-rate", g.fps > 0 ? g.fps : 60);

    AMediaCodec* codec = nullptr;
    for (const auto& candidate : g.decoderCandidates) {
        codec = startDecoder(candidate.c_str(), mime, fmt, g.window);
        if (codec != nullptr) break;
    }
    if (codec == nullptr) codec = startDecoder(nullptr, mime, fmt, g.window);
    AMediaFormat_delete(fmt);
    if (codec == nullptr) return false;
    char* name = nullptr;
    if (AMediaCodec_getName(codec, &name) == AMEDIA_OK && name != nullptr) {
        LOGI("Active video decoder: %s", name);
        AMediaCodec_releaseName(codec, name);
    }
    g.codec = codec;
    g.waitingForIdr = true;
    g.outputStop.store(false, std::memory_order_release);
    g.codecFailed.store(false, std::memory_order_release);
    const int targetFps = g.fps > 0 ? g.fps : 60;
    g.outputThread = std::thread(outputLoop, codec, targetFps, &g.outputStop, &g.codecFailed);
    LOGI("Video decoder started: %s %dx%d @%d", mime, g.width, g.height, g.fps);
    return true;
}

bool queueInput(AMediaCodec* codec, const uint8_t* data, size_t size, int64_t ptsUs, uint32_t flags) {
    for (int attempt = 0; attempt < 3; attempt++) {
        ssize_t idx = AMediaCodec_dequeueInputBuffer(codec, 10000);
        if (idx >= 0) {
            size_t cap = 0;
            uint8_t* buf = AMediaCodec_getInputBuffer(codec, static_cast<size_t>(idx), &cap);
            if (buf == nullptr || size > cap) {
                AMediaCodec_queueInputBuffer(codec, static_cast<size_t>(idx), 0, 0, ptsUs, 0);
                return false;
            }
            std::memcpy(buf, data, size);
#ifdef HELIX_STREAM_DIAGNOSTICS
            if (!(flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)) {
                std::lock_guard<std::mutex> lock(g.decoderTimingMutex);
                // Bound tracking when a decoder discards inputs before producing an output.
                if (g.decoderInputs.size() >= 128) g.decoderInputs.clear();
                g.decoderInputs[ptsUs] = std::chrono::steady_clock::now();
            }
#endif
            const bool queued =
                AMediaCodec_queueInputBuffer(codec, static_cast<size_t>(idx), 0, size, ptsUs, flags) == AMEDIA_OK;
#ifdef HELIX_STREAM_DIAGNOSTICS
            if (!queued && !(flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)) {
                std::lock_guard<std::mutex> lock(g.decoderTimingMutex);
                g.decoderInputs.erase(ptsUs);
            }
#endif
            return queued;
        }
        if (idx != AMEDIACODEC_INFO_TRY_AGAIN_LATER) return false;
    }
    return false;
}

// Caller holds g.mutex; asks for an IDR at most once per second.
int needIdrLocked() {
    int64_t t = nowMs();
    if (t - g.lastIdrRequestMs >= 1000) {
        g.lastIdrRequestMs = t;
        return DR_NEED_IDR;
    }
    return DR_OK;
}

}  // namespace

int videoSetup(int videoFormat, int width, int height, int fps) {
    std::lock_guard<std::mutex> lock(g.mutex);
    destroyDecoderLocked();
    g.format = videoFormat;
    g.width = width;
    g.height = height;
    g.fps = fps;
    g.configured = true;
    g.waitingForIdr = true;
    g.submitted = 0;
    g.rendered = 0;
    g.dropped = 0;
    g.bytes = 0;
#ifdef HELIX_STREAM_DIAGNOSTICS
    g.outputDropped = 0;
    helixResetNetworkMissingFrames();
    {
        std::lock_guard<std::mutex> timingLock(g.decoderTimingMutex);
        g.decoderTotalMs = 0;
        g.decoderSamples = 0;
    }
#endif
    if (mimeFor(videoFormat) == nullptr) {
        LOGE("Unsupported negotiated video format 0x%x", videoFormat);
        return -1;
    }
    g.decoderCandidates = preferredDecoderCandidates(mimeFor(videoFormat));
    LOGI("Video setup: format=0x%x %dx%d @%d", videoFormat, width, height, fps);
    if (g.window != nullptr) createDecoderLocked();
    return 0;
}

void videoStart() {
    std::lock_guard<std::mutex> lock(g.mutex);
    g.running = true;
    g.lastIdrRequestMs = nowMs();
}

void videoStop() {
    std::lock_guard<std::mutex> lock(g.mutex);
    g.running = false;
}

void videoCleanup() {
    std::lock_guard<std::mutex> lock(g.mutex);
    g.running = false;
    g.configured = false;
    destroyDecoderLocked();
}

void videoSetWindow(ANativeWindow* window) {
    std::lock_guard<std::mutex> lock(g.mutex);
    destroyDecoderLocked();
    if (g.window != nullptr) ANativeWindow_release(g.window);
    g.window = window;
    if (window != nullptr && g.configured) {
        if (createDecoderLocked() && g.running) {
            // The new decoder needs a key frame to start; ask the host for one right away.
            g.lastIdrRequestMs = nowMs();
            LiRequestIdrFrame();
        }
    }
}

int videoSubmit(PDECODE_UNIT du) {
    if (du == nullptr || du->bufferList == nullptr || du->fullLength <= 0) {
        g.dropped.fetch_add(1, std::memory_order_relaxed);
        return DR_NEED_IDR;
    }
    g.submitted.fetch_add(1, std::memory_order_relaxed);

    std::lock_guard<std::mutex> lock(g.mutex);
    if (!g.running) return DR_OK;

    if (g.codec != nullptr && g.codecFailed.load(std::memory_order_acquire)) {
        LOGW("Video decoder failed; recreating");
        destroyDecoderLocked();
    }
    if (g.codec == nullptr && !createDecoderLocked()) {
        // No window yet (window closed) or decoder unavailable: drop silently, retry on next frame.
        g.dropped.fetch_add(1, std::memory_order_relaxed);
        return DR_OK;
    }

    const bool idr = du->frameType == FRAME_TYPE_IDR;
    if (g.waitingForIdr) {
        if (!idr) {
            g.dropped.fetch_add(1, std::memory_order_relaxed);
            return needIdrLocked();
        }
        g.waitingForIdr = false;
    }

    g.configBuf.clear();
    g.picBuf.clear();
    for (PLENTRY e = du->bufferList; e != nullptr; e = e->next) {
        if (e->data == nullptr || e->length <= 0) {
            g.dropped.fetch_add(1, std::memory_order_relaxed);
            g.waitingForIdr = true;
            return DR_NEED_IDR;
        }
        const uint8_t* p = reinterpret_cast<const uint8_t*>(e->data);
        auto& dst = (e->bufferType == BUFFER_TYPE_PICDATA) ? g.picBuf : g.configBuf;
        dst.insert(dst.end(), p, p + e->length);
    }

    const int64_t pts = static_cast<int64_t>(du->presentationTimeUs);
    if (!g.configBuf.empty() &&
        !queueInput(g.codec, g.configBuf.data(), g.configBuf.size(), pts, AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)) {
        g.dropped.fetch_add(1, std::memory_order_relaxed);
        g.waitingForIdr = true;
        return DR_NEED_IDR;
    }
    if (!g.picBuf.empty()) {
        const uint32_t flags = idr ? AMEDIACODEC_BUFFER_FLAG_KEY_FRAME : 0;
        if (!queueInput(g.codec, g.picBuf.data(), g.picBuf.size(), pts, flags)) {
            g.dropped.fetch_add(1, std::memory_order_relaxed);
            g.waitingForIdr = true;
            return DR_NEED_IDR;
        }
    }
    g.bytes.fetch_add(du->fullLength, std::memory_order_relaxed);
    return DR_OK;
}

VideoStats videoStats() {
    std::lock_guard<std::mutex> lock(g.mutex);
    VideoStats s;
    s.framesSubmitted = g.submitted.load(std::memory_order_relaxed);
    s.framesRendered = g.rendered.load(std::memory_order_relaxed);
    s.framesDropped = g.dropped.load(std::memory_order_relaxed);
    s.bytes = g.bytes.load(std::memory_order_relaxed);
    s.width = g.width;
    s.height = g.height;
    s.format = g.format;
#ifdef HELIX_STREAM_DIAGNOSTICS
    s.framesOutputDropped = g.outputDropped.load(std::memory_order_relaxed);
    s.framesDropped += s.framesOutputDropped;
    {
        std::lock_guard<std::mutex> timingLock(g.decoderTimingMutex);
        s.decoderTimeMs = g.decoderSamples > 0 ? g.decoderTotalMs / g.decoderSamples : -1.0;
    }
#endif
    return s;
}

}  // namespace helix
