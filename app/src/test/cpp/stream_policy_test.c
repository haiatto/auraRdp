#define CHECK(condition) do { if (!(condition)) return __LINE__; } while (0)
#include "../../main/cpp/stream_policy.h"

int main(void) {
    const uint64_t start=1000;
    const uint64_t end=streamDeadline(start,0xc0001388u);
    CHECK(end==UINT64_MAX);
    CHECK(streamDeadline(start,0x40001388u)==0);
    CHECK(streamDeadline(start,0xc0000000u)==0);
    CHECK(streamDeadline(start,0xc0002711u)==0);
    CHECK(streamDeadline(start,0x80001388u)==start+315000);
    CHECK(streamDeadline(start,5000)==start+315000);
    uint64_t now=start;
    for (; now<start+86400000; now+=300)
        CHECK(streamAlive(now,end,now-300,true,false));
    CHECK(!streamAlive(now,end,now-2201,true,false));
    CHECK(!streamAlive(now,end,now,false,false));
    CHECK(!streamAlive(now,end,now,true,true));
    CHECK(!streamAlive(now,0,now,true,false));
    CHECK(!streamAlive(start+315000,streamDeadline(start,5000),start+315000,true,false));
    return 0;
}
