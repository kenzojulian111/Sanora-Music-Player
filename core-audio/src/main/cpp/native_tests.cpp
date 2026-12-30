#include "pcm_policy.h"
#include "pcm_packer.h"
#include "core_primitives.h"
#include <thread>
#include <cstdio>
#include <cstdlib>
#define check(ok) do { if(!(ok)) {std::fprintf(stderr,"Failure on line %d: %s\n",__LINE__,#ok);std::abort();} } while(false)
int main() {
 check(alignPcm(32767,16)==0x7fff0000); check(alignPcm(-32768,16)==INT32_MIN);
 check(alignPcm(8388607,24)==0x7fffff00); check(alignPcm(-8388608,24)==INT32_MIN);
 check(alignPcm(-1,24)==-256); check(alignPcm(0,16)==0);
 check(alignPcm(INT32_MAX,32)==INT32_MAX);check(alignPcm(INT32_MIN,32)==INT32_MIN);
 check(canRenderRate(44100,44100)); check(canRenderRate(192000,192000));
 check(!canRenderRate(44100,48000)); check(!canRenderRate(192000,96000)); check(!canRenderRate(48000,0)); check(!canRenderRate(96000,-1));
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
 for(int width:{2,3,4}) {
  int32_t pcm[]={INT32_MIN,INT32_MAX,0,-1,0x12345678,-23456};
  uint8_t packed[24]{};
  for(int i=0;i<6;i++) packPcm(pcm[i],packed+i*width,width);
  for(int i=0;i<6;i++) for(int j=0;j<width;j++)
   check(packed[i*width+j]==uint8_t(uint32_t(pcm[i])>>(8*(4-width+j))));
 }
 PcmRing<1024> ring;
 PcmRing<(1u<<18)> sizedRing;
 sizedRing.sizeForStream(96000,2);check(sizedRing.capacitySamples()==96000);
 sizedRing.sizeForStream(384000,2);check(sizedRing.capacitySamples()==(1u<<18));
 sizedRing.sizeForStream(8000,2,32768);check(sizedRing.capacitySamples()==65536);
 PcmRing<8> tiny;
 tiny.resetQuiescent(UINT32_MAX-3);
 const int32_t ordered[]={INT32_MIN,INT32_MAX,-1,1,0,0,15,-16,32767,-32768,55,88};
 int32_t out[10]={};
 check(tiny.push(ordered,12)==8 && tiny.available()==8 && tiny.freeSpace()==0);
 check(tiny.push(ordered+8,2)==0);
 check(tiny.pull(out,4)==4 && !std::memcmp(out,ordered,4*sizeof(int32_t)));
 check(tiny.push(ordered+8,4)==4);
 out[8]=42;
 check(tiny.pull(out,10)==8 && !std::memcmp(out,ordered+4,8*sizeof(int32_t)) && out[8]==42);
 check(tiny.pull(out,2)==0 && tiny.available()==0 && tiny.freeSpace()==8);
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
 check(head.update(4)==8 && head.update(6)==9);
 head.reset();check(head.update(0)==0);
 check(clampSeek(-1,100)==0);check(clampSeek(101,100)==100);
 check(playbackPosition(30,100,50,100)==50);check(playbackPosition(30,4,50,100)==34);
 check(playbackPosition(0,23,42,0)==23 && playbackPosition(0,78,42,0)==42);
 check(playbackPosition(30,UINT64_MAX,50,100)==50);
 std::puts("PASS: 1000000 ordered concurrent ring samples, uint32 index wrap, 1000 quiescent generation resets, head wrap/reset, seek/position clamps");
 std::puts("PASS: PCM packing/boundary, DoP framing, dynamic ring and source-rate policy assertions");
}
