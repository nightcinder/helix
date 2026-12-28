#pragma once
#include <cstddef>
#include <cstdint>
struct AMediaFormat {};
typedef int media_status_t;
enum { AMEDIA_OK = 0 };
#define AMEDIAFORMAT_KEY_MIME "mime"
#define AMEDIAFORMAT_KEY_SAMPLE_RATE "sample-rate"
#define AMEDIAFORMAT_KEY_CHANNEL_COUNT "channel-count"
inline AMediaFormat* AMediaFormat_new() { return new AMediaFormat; }
inline void AMediaFormat_delete(AMediaFormat* f) { delete f; }
inline void AMediaFormat_setString(AMediaFormat*, const char*, const char*) {}
inline void AMediaFormat_setInt32(AMediaFormat*, const char*, int32_t) {}
inline void AMediaFormat_setBuffer(AMediaFormat*, const char*, const void*, size_t) {}
