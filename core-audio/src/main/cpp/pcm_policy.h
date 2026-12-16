#pragma once
#include "pcm_packer.h"
inline bool canRenderRate(unsigned source, int target) {
 // Pure source rate only: no upsampling and no downsampling.
 return target > 0 && static_cast<unsigned>(target) == source;
}
