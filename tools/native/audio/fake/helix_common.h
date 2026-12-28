#pragma once
#include "Limelight.h"
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGE(...) ((void)0)
namespace helix {
int audioInit(int, const OPUS_MULTISTREAM_CONFIGURATION*);
void audioStart();
void audioStop();
void audioCleanup();
void audioSample(char*, int);
}
