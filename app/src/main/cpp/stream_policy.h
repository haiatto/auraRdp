#pragma once
#include <stdbool.h>
#include <stdint.h>

#define AURA_CONTINUOUS_CAP 0x400u
#define AURA_ADAPTIVE 0x80000000u
#define AURA_CONTINUOUS 0x40000000u

// Legacy and timed senders get a hard deadline. A continuous sender must
// select adaptive mode, which releases the normal RDP stream while idle.
static inline uint64_t streamDeadline(uint64_t now,uint32_t options) {
    uint32_t interval=options & ~(AURA_ADAPTIVE | AURA_CONTINUOUS);
    if (interval<100 || interval>10000) return 0;
    if (options & AURA_CONTINUOUS) return (options & AURA_ADAPTIVE) ? UINT64_MAX : 0;
    return now+315000;
}
static inline bool streamAlive(uint64_t now,uint64_t deadline,uint64_t heartbeat,
                               bool visible,bool cancelled) {
    return visible && !cancelled && now<deadline && now<=heartbeat+2200;
}
