#include <cstdio>
#include <aaudio/AAudio.h>
#include "helix_common.h"
static void play(int n) { char p[8] = {1}; for (int i = 0; i < n; i++) helix::audioSample(p, sizeof(p)); }
static int check(const char* n, bool ok) { std::printf("%s: %s\n", ok ? "PASS" : "FAIL", n); return ok ? 0 : 1; }
static bool sounds() { return fakeCurrent && !fakeCurrent->disconnected && fakeCurrent->frames > 0; }
int main() {
    OPUS_MULTISTREAM_CONFIGURATION opus{48000, 2, 1, 1, 240};
    helix::audioInit(0, &opus); helix::audioStart(); play(10);
    int f = check("sound before", sounds());
    fakeCurrent->disconnected = true; play(45);
    f += check("sound 0.2 s after a device change", sounds());
    fakeCurrent->disconnected = true; fakeFailOpens = 2; int o = fakeOpens; play(130);
    f += check("sound after two failed reopens", sounds());
    f += check("one new stream", fakeOpens - o == 1);
    o = fakeOpens;
    for (int i = 0; i < 400; i++) { if (fakeCurrent) fakeCurrent->disconnected = true; play(1); }
    f += check("streams that break at once: 5 tries a second, not 200", fakeOpens - o <= 11);
    play(45); f += check("sound after that", sounds());
    fakeCurrent->disconnected = true; play(2); helix::audioStop(); helix::audioStart(); play(45);
    f += check("stop and start while waiting", sounds());
    fakeCurrent->disconnected = true; play(2); helix::audioCleanup(); play(100);
    f += check("nothing opens after cleanup", fakeCurrent == nullptr);
    helix::audioInit(0, &opus); helix::audioStart(); play(3);
    f += check("a new stream plays at once", sounds()); helix::audioCleanup();
    return f != 0;
}
