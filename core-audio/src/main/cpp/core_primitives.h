#pragma once
#include <atomic>
#include <array>
#include <algorithm>
#include <cstdint>

// Reset is control-only: both producer and consumer must be quiescent.
template<size_t Capacity> class PcmRing {
 static_assert(Capacity && !(Capacity & (Capacity-1)));
 static_assert(std::atomic<uint32_t>::is_always_lock_free);
 std::array<int32_t,Capacity> samples{};
 std::atomic<uint32_t> readIndex{0}, writeIndex{0};
 uint32_t limit=Capacity;
public:
 void sizeForStream(uint32_t rate,uint32_t channels) {
  limit=std::min<uint32_t>(Capacity,std::max(16384u,(rate/2)*channels));
 }
 uint32_t capacitySamples() const { return limit; }
 uint32_t push(const int32_t* source,uint32_t count) {
  auto w=writeIndex.load(std::memory_order_relaxed);
  count=std::min<uint32_t>(count,limit-(w-readIndex.load(std::memory_order_acquire)));
  for(uint32_t i=0;i<count;++i) samples[(w+i)&(Capacity-1)]=source[i];
  writeIndex.store(w+count,std::memory_order_release);return count;
 }
 uint32_t pull(int32_t* destination,uint32_t count) {
  auto r=readIndex.load(std::memory_order_relaxed);
  count=std::min(count,writeIndex.load(std::memory_order_acquire)-r);
  for(uint32_t i=0;i<count;++i) destination[i]=samples[(r+i)&(Capacity-1)];
  readIndex.store(r+count,std::memory_order_release);return count;
 }
 uint32_t available() const { return writeIndex.load(std::memory_order_acquire)-readIndex.load(std::memory_order_acquire); }
 uint32_t freeSpace() const { return limit-available(); }
 void resetQuiescent(uint32_t index=0) { readIndex.store(index);writeIndex.store(index); }
};

// Control-owned hardware counter normalizer; NOT a physical DAC timestamp.
class PlaybackHead32 {
 uint32_t previous=0;uint64_t extended=0;
public:
 void reset(uint32_t head=0) { previous=head;extended=0; }
 uint64_t update(uint32_t head) { extended+=static_cast<uint32_t>(head-previous);previous=head;return extended; }
};
inline uint64_t clampSeek(int64_t target,uint64_t total) { return target<0?0:std::min<uint64_t>(target,total); }
inline uint64_t playbackPosition(uint64_t base,uint64_t hardwareRelative,uint64_t submittedAbsolute,uint64_t total) {
 const auto available=std::min(submittedAbsolute,total);
 return base>=available?available:base+std::min(hardwareRelative,available-base);
}
