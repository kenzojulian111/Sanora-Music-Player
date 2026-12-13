#pragma once
#include "pcm_packer.h"
inline bool needsSharedRetry(bool requestedShared, bool openSucceeded) { return !requestedShared && !openSucceeded; }
