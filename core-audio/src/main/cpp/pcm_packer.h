#pragma once
#include <cstdint>
inline int32_t alignPcm(int32_t sample, unsigned bits) { return static_cast<int32_t>(static_cast<uint32_t>(sample) << (32-bits)); }
#include <cstring>
inline void packDop(uint16_t payload, uint64_t frame, uint8_t* out) {
 out[0]=payload; out[1]=payload>>8; out[2]=(frame&1)?0xfa:0x05;
}
inline void packPcm(int32_t sample, uint8_t* out, int bytes) {
 if(bytes==-4) {
  float value=static_cast<float>(sample)/2147483648.0f;
  std::memcpy(out,&value,4);return;
 }
 uint32_t value=static_cast<uint32_t>(sample) >> (8*(4-bytes));
 for(int b=0;b<bytes;b++) out[b]=static_cast<uint8_t>(value>>(b*8));
}
