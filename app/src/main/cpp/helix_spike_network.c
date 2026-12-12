#include "Limelight.h"
#include "RtpVideoQueue.h"

// The receive thread hands us every packet of each frame that survived RTP FEC.
// Only the gaps between reconstructed frame indices count as network loss.
static uint32_t lastFrame;
static bool haveFrame;
static atomic_uint_least64_t missingFrames;

void helixResetNetworkMissingFrames(void) {
    // The video setup callback runs before the receive thread starts.
    haveFrame = false;
    atomic_store_explicit(&missingFrames, 0, memory_order_relaxed);
}

uint64_t helixNetworkMissingFrames(void) {
    return atomic_load_explicit(&missingFrames, memory_order_relaxed);
}

void __real_queueRtpPacket(PRTPV_QUEUE_ENTRY entry);

void __wrap_queueRtpPacket(PRTPV_QUEUE_ENTRY entry) {
    const int offset = (entry->packet->header & FLAG_EXTENSION) ? MAX_RTP_HEADER_SIZE : FIXED_RTP_HEADER_SIZE;
    // RtpvAddPacket validated the header length and converted frameIndex to host order.
    const NV_VIDEO_PACKET* packet = (const void*)((const char*)entry->packet + offset);
    const uint32_t distance = packet->frameIndex - lastFrame;
    if (!haveFrame || (distance != 0 && distance <= INT32_MAX)) {
        if (haveFrame && distance > 1) {
            atomic_fetch_add_explicit(&missingFrames, distance - 1, memory_order_relaxed);
        }
        lastFrame = packet->frameIndex;
        haveFrame = true;
    }
    __real_queueRtpPacket(entry);
}
