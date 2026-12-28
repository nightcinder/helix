#pragma once
#include <sys/types.h>
#include "NdkMediaFormat.h"
// One decoded 240-frame stereo buffer per queued packet.
struct AMediaCodec { int pending = 0; uint8_t in[4096]; uint8_t out[960] = {}; };
struct AMediaCodecBufferInfo { int32_t offset; int32_t size; };
enum { AMEDIACODEC_INFO_TRY_AGAIN_LATER = -1, AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED = -2, AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED = -3 };
inline AMediaCodec* AMediaCodec_createDecoderByType(const char*) { return new AMediaCodec; }
inline media_status_t AMediaCodec_configure(AMediaCodec*, AMediaFormat*, void*, void*, uint32_t) { return AMEDIA_OK; }
inline media_status_t AMediaCodec_start(AMediaCodec*) { return AMEDIA_OK; }
inline media_status_t AMediaCodec_stop(AMediaCodec*) { return AMEDIA_OK; }
inline media_status_t AMediaCodec_delete(AMediaCodec* c) { delete c; return AMEDIA_OK; }
inline ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec*, int64_t) { return 0; }
inline uint8_t* AMediaCodec_getInputBuffer(AMediaCodec* c, size_t, size_t* cap) { *cap = sizeof(c->in); return c->in; }
inline media_status_t AMediaCodec_queueInputBuffer(AMediaCodec* c, size_t, long, size_t n, uint64_t, uint32_t) { if (n) c->pending++; return AMEDIA_OK; }
inline ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec* c, AMediaCodecBufferInfo* i, int64_t) {
    if (!c->pending) return AMEDIACODEC_INFO_TRY_AGAIN_LATER;
    c->pending--; i->offset = 0; i->size = sizeof(c->out); return 0;
}
inline uint8_t* AMediaCodec_getOutputBuffer(AMediaCodec* c, size_t, size_t* cap) { *cap = sizeof(c->out); return c->out; }
inline media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec*, size_t, bool) { return AMEDIA_OK; }
