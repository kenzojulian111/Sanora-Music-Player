#include "pcm_policy.h"
#include "resampler_64.h"
#include "dsp_engine_64.h"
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
 check(canRenderRate(44100,44100)); check(canRenderRate(192000,96000));
 check(!canRenderRate(44100,48000)); check(!canRenderRate(48000,0)); check(!canRenderRate(96000,-1));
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
 double result[1024];int input=0;
 check(filter.render(result,1024,1,[&](int32_t* dst){if(input==2048)return -1;*dst=std::round(1e8*std::sin(input++*0.03));return 1;})==1024);
 const int margin=filter.taps()/4; // Half the FIR length at 2:1 decimation.
 for(int i=margin;i<1024-margin;i++) check(std::abs(result[i]*2147483648.-1e8*std::sin(i*0.06))<3000);
 Dsp64 dsp;
 for(int width:{2,3,4}) {
  dsp.configure(width*8,width,1,true,1);
  check(!dsp.processing());
  int32_t pcm[]={INT32_MIN,INT32_MAX,0,-1,0x12345678,-23456};
  uint8_t packed[24]{};
  dsp.writeBlock(pcm,6,2,packed);
  for(int i=0;i<6;i++) for(int j=0;j<width;j++)
   check(packed[i*width+j]==uint8_t(uint32_t(pcm[i])>>(8*(4-width+j))));
 }
 dsp.configure(24,2,.5,false,1);
 dsp.write(1,bytes,0);check(bytes[1]==64 && bytes[0]==0);
 dsp.write(2.1,bytes,0);check(bytes[1]==127 && bytes[0]==255);
 dsp.write(-2.1,bytes,0);check(bytes[1]==128 && bytes[0]==0);
 dsp.configure(24,2,1,true,42);
 check(dsp.dithering());
 int bins[3]{};
 for(int i=0;i<100000;i++) {
  dsp.write(0,bytes,0);
  int x=int16_t(bytes[0]+256*bytes[1]);check(std::abs(x)<=1);bins[x+1]++;
 }
 check(std::abs(bins[0]-12500)<500 && std::abs(bins[2]-12500)<500);
 dsp.configure(32,-4,1,true,1);check(!dsp.dithering());
 const double a=std::pow(10.,6./40),w=3.141592653589793/24,t=std::sin(w)/2,n=1+t/a;
 const double b=-2*std::cos(w)/n;
 double boosts[]={1/std::pow(a,4),.5,(1+t*a)/n,b,(1-t*a)/n,b,(1-t/a)/n,(1+t*a)/n,b,(1-t*a)/n,b,(1-t/a)/n};
 check(dsp.equalize(48000,boosts,12));
 check(!dsp.equalize(48000,boosts,12));
 for(int i=0;i<4800;i++) {
  const double expected=.99*std::sin(i*3.141592653589793/24);
  dsp.write(expected,bytes,0);std::memcpy(&f,bytes,4);
  if(i>1800) check(std::abs(f-expected)<1e-6);
  dsp.write(0,bytes,1);std::memcpy(&f,bytes,4);check(f==0);
 }
 dsp.reset();dsp.write(0,bytes,0);std::memcpy(&f,bytes,4);check(f==0);
 check(std::abs(dsp.headroomGain()-std::pow(10.,-12./20))<1e-9);
 dsp.compareDry(true);
 for(int i=0;i<1500;++i) dsp.write(.6,bytes,0);
 std::memcpy(&f,bytes,4);check(std::abs(f-.3)<1e-6);
 dsp.compareDry(false);
 boosts[6]=1;check(!dsp.equalize(48000,boosts,12));
 double off[]={1,1};check(dsp.equalize(48000,off,2));
 for(int i=0;i<1500;++i) dsp.write(0,bytes,0);
 check(!dsp.processing());
 std::puts("PASS: integer bypass, gain, clipping, TPDF distribution, cumulative EQ response and reset");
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
