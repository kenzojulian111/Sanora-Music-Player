#include "pcm_policy.h"
#include "resampler_64.h"
#include "core_primitives.h"
#include <thread>
#include <cstdio>
#include <cstdlib>
void check(bool ok) { if(!ok) std::abort(); }
int main() {
 check(alignPcm(32767,16)==0x7fff0000); check(alignPcm(-32768,16)==INT32_MIN);
 check(alignPcm(8388607,24)==0x7fffff00); check(alignPcm(-8388608,24)==INT32_MIN);
 check(alignPcm(-1,24)==-256); check(alignPcm(0,16)==0);
 check(alignPcm(INT32_MAX,32)==INT32_MAX);check(alignPcm(INT32_MIN,32)==INT32_MIN);
 check(needsSharedRetry(false,false)); check(!needsSharedRetry(false,true));
 check(!needsSharedRetry(true,false));check(!needsSharedRetry(true,true));
 uint8_t bytes[4]={};
 packPcm(alignPcm(8388607,24),bytes,3);check(bytes[0]==255 && bytes[1]==255 && bytes[2]==127);
 packPcm(INT32_MIN,bytes,3);check(bytes[0]==0 && bytes[1]==0 && bytes[2]==128);
 packPcm(-256,bytes,3);check(bytes[0]==255 && bytes[1]==255 && bytes[2]==255);
 packPcm(INT32_MIN,bytes,4);check(bytes[0]==0 && bytes[1]==0 && bytes[2]==0 && bytes[3]==128);
 packPcm(INT32_MAX,bytes,4);check(bytes[0]==255 && bytes[1]==255 && bytes[2]==255 && bytes[3]==127);
 packPcm(0,bytes,4);check(bytes[0]==0 && bytes[1]==0 && bytes[2]==0 && bytes[3]==0);
 packPcm(alignPcm(-32767,16),bytes,2);check(bytes[0]==1 && bytes[1]==128);
 packPcm(INT32_MIN,bytes,-4);float f;std::memcpy(&f,bytes,4);check(f==-1.f);
 packDop(0x1234,0,bytes);check(bytes[0]==0x34 && bytes[1]==0x12 && bytes[2]==5);
 packDop(0xabcd,1,bytes);check(bytes[2]==0xfa);
 Sinc64 filter;filter.configure(96000,96000);check(!filter.enabled());
 filter.configure(192000,96000);check(filter.enabled());
 int32_t result[1024];int input=0;
 check(filter.render(result,1024,1,false,[&](int32_t* dst){if(input==2048)return -1;*dst=std::round(1e8*std::sin(input++*0.03));return 1;})==1024);
 for(int i=40;i<980;i++) check(std::abs(result[i]-1e8*std::sin(i*0.06))<3000);
 PcmRing<1024> ring;
 PcmRing<(1u<<18)> sizedRing;
 sizedRing.sizeForStream(96000,2);check(sizedRing.capacitySamples()==96000);
 sizedRing.sizeForStream(384000,2);check(sizedRing.capacitySamples()==(1u<<18));
 ring.resetQuiescent(UINT32_MAX-100);
 std::thread producer([&] { for(int32_t i=0;i<1000000;) if(ring.push(&i,1)) ++i; });
 for(int32_t expected=0;expected<1000000;) { int32_t value; if(ring.pull(&value,1)) {check(value==expected);++expected;} }
 producer.join();
 for(int generation=0;generation<1000;generation++) {
  ring.resetQuiescent();int32_t value=generation,received=-1;
  check(ring.pull(&received,1)==0);check(ring.push(&value,1)==1);
  check(ring.pull(&received,1)==1 && received==generation);
 }
 PlaybackHead32 head;head.reset(UINT32_MAX-2);check(head.update(2)==5);check(head.update(5)==8);
 head.reset();check(head.update(0)==0);
 check(clampSeek(-1,100)==0);check(clampSeek(101,100)==100);
 check(playbackPosition(30,100,50,100)==50);check(playbackPosition(30,4,50,100)==34);
 std::puts("PASS: 1000000 ordered concurrent ring samples, uint32 index wrap, 1000 quiescent generation resets, head wrap/reset, seek/position clamps");
 std::puts("PASS: 22 PCM packing/boundary, DoP framing, dynamic ring and fallback policy assertions");
}
