#pragma once
#include <cstdint>
inline int32_t alignPcm(int32_t sample, unsigned bits) { return static_cast<int32_t>(static_cast<uint32_t>(sample) << (32-bits)); }
inline bool needsSharedRetry(bool requestedShared, bool openSucceeded) { return !requestedShared && !openSucceeded; }

inline void packPcm(int32_t sample, uint8_t* out, int bytes) {
 uint32_t value=static_cast<uint32_t>(sample);
 if(bytes==3) value>>=8;
 for(int b=0;b<bytes;b++) out[b]=static_cast<uint8_t>(value>>(b*8));
}
