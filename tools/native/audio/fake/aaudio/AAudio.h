#pragma once
#include <cstdint>
typedef int32_t aaudio_result_t;
struct AAudioStream { bool disconnected = false; bool started = false; int frames = 0; };
struct AAudioStreamBuilder {};
enum { AAUDIO_OK = 0, AAUDIO_ERROR_DISCONNECTED = -899, AAUDIO_ERROR_UNAVAILABLE = -889 };
enum { AAUDIO_DIRECTION_OUTPUT, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY, AAUDIO_SHARING_MODE_SHARED, AAUDIO_FORMAT_PCM_I16, AAUDIO_USAGE_MEDIA };
// Test controls: the stream that is open now, how many were opened, how many opens must still fail.
inline AAudioStream* fakeCurrent = nullptr;
inline int fakeOpens = 0;
inline int fakeFailOpens = 0;
inline aaudio_result_t AAudio_createStreamBuilder(AAudioStreamBuilder** b) { *b = new AAudioStreamBuilder; return AAUDIO_OK; }
inline void AAudioStreamBuilder_delete(AAudioStreamBuilder* b) { delete b; }
inline void AAudioStreamBuilder_setDirection(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setPerformanceMode(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setSharingMode(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setSampleRate(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setChannelCount(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setFormat(AAudioStreamBuilder*, int) {}
inline void AAudioStreamBuilder_setUsage(AAudioStreamBuilder*, int) {}
inline aaudio_result_t AAudioStreamBuilder_openStream(AAudioStreamBuilder*, AAudioStream** s) {
    if (fakeFailOpens > 0) { fakeFailOpens--; return AAUDIO_ERROR_UNAVAILABLE; }
    fakeOpens++; *s = fakeCurrent = new AAudioStream; return AAUDIO_OK;
}
inline const char* AAudio_convertResultToText(aaudio_result_t) { return "error"; }
inline int32_t AAudioStream_getFramesPerBurst(AAudioStream*) { return 192; }
inline int32_t AAudioStream_getBufferCapacityInFrames(AAudioStream*) { return 4000; }
inline int32_t AAudioStream_setBufferSizeInFrames(AAudioStream*, int32_t n) { return n; }
inline aaudio_result_t AAudioStream_requestStart(AAudioStream* s) { s->started = true; return AAUDIO_OK; }
inline aaudio_result_t AAudioStream_requestStop(AAudioStream* s) { s->started = false; return AAUDIO_OK; }
inline aaudio_result_t AAudioStream_close(AAudioStream* s) { if (s == fakeCurrent) fakeCurrent = nullptr; delete s; return AAUDIO_OK; }
inline aaudio_result_t AAudioStream_write(AAudioStream* s, const void*, int32_t n, int64_t) {
    if (s->disconnected) return AAUDIO_ERROR_DISCONNECTED;
    if (s->started) s->frames += n;
    return n;
}
