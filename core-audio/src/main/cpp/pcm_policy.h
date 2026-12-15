#pragma once
#include "pcm_packer.h"
inline bool canRenderRate(unsigned source, int target) {
 return target > 0 && static_cast<unsigned>(target) <= source;
}
