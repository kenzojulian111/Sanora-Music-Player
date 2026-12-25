#include <FLAC/stream_decoder.h>
#include <FLAC/stream_encoder.h>
#include <FLAC/metadata.h>
#include <atomic>
#include <poll.h>
#include <unistd.h>
static bool failStreamInit=false;
template<typename... Args> static FLAC__StreamDecoderInitStatus initStreamForTest(Args... args) {
 const auto result=FLAC__stream_decoder_init_stream(args...);
 return failStreamInit && result==FLAC__STREAM_DECODER_INIT_STATUS_OK?FLAC__STREAM_DECODER_INIT_STATUS_MEMORY_ALLOCATION_ERROR:result;
}
// Stall a real seekable file after the readiness probe, like a remote proxy FD.
static std::atomic<int> stallNextRead{-1},blockedFd{-1};
static ssize_t preadForTest(int fd,void* data,size_t length,off_t offset) {
 const int waitFd=stallNextRead.exchange(-1);
 if(waitFd>=0) {
  blockedFd=fd;
  pollfd release{waitFd,POLLIN,0};
  ::poll(&release,1,5000);
 }
 const auto count=::pread(fd,data,length,offset);
 if(waitFd>=0) blockedFd=-1;
 return count;
}
#define pread preadForTest
#define FLAC__stream_decoder_init_stream initStreamForTest
#include "decoder_core.h"
#include "usb_iso_out.h"
#undef FLAC__stream_decoder_init_stream
#undef pread
#include "../../test/cpp/usb_music_flac_tests.h"
#include <vector>
#include <fcntl.h>
#include <dirent.h>
#include <cstdlib>
#include <cstring>
#include <signal.h>
#include <sys/stat.h>

static unsigned assertions=0;
void require(bool ok,const char* detail) {++assertions;if(!ok) {std::fprintf(stderr,"FAIL %u: %s\n",assertions,detail);std::abort();}}
struct Reference {
 std::vector<int32_t> data;
 static FLAC__StreamDecoderWriteStatus write(const FLAC__StreamDecoder*,const FLAC__Frame* f,const FLAC__int32* const input[],void* c) {
  auto& ref=*static_cast<Reference*>(c);
  const auto scale=INT64_C(1)<<(32-f->header.bits_per_sample);
  for(unsigned i=0;i<f->header.blocksize;i++) for(unsigned ch=0;ch<f->header.channels;ch++) ref.data.push_back(input[ch][i]*scale);
  return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
 }
 static void error(const FLAC__StreamDecoder*,FLAC__StreamDecoderErrorStatus,void*) {require(false,"reference FLAC error");}
 void load(const char* path) {
  auto* d=FLAC__stream_decoder_new();require(d!=nullptr,"reference allocation");
  require(FLAC__stream_decoder_init_file(d,path,write,nullptr,error,this)==FLAC__STREAM_DECODER_INIT_STATUS_OK,"reference init");
  require(FLAC__stream_decoder_process_until_end_of_stream(d),"reference decode");
  require(FLAC__stream_decoder_finish(d),"reference finish");FLAC__stream_decoder_delete(d);
 }
};
unsigned fdCount() {auto* d=opendir("/proc/self/fd");require(d!=nullptr,"fd directory");unsigned count=0;while(readdir(d))count++;closedir(d);return count;}
unsigned taskCount() {auto* d=opendir("/proc/self/task");require(d!=nullptr,"task directory");unsigned count=0;while(readdir(d))count++;closedir(d);return count;}
void readCompare(DecoderCore& core,const Reference& ref,uint64_t frames) {
 std::array<int32_t,512> data{};
 uint64_t remaining=frames;
 const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(15);
 while(remaining) {
  require(std::chrono::steady_clock::now()<deadline,"bounded decode progress");
  auto position=core.submitted.load();
  auto n=core.readRingPcm(data.data(),std::min<uint64_t>(256,remaining));
  if(!n) {require(!core.failed.load(),"no decoder failure");std::this_thread::sleep_for(std::chrono::microseconds(100));continue;}
  require(position+n<=ref.data.size()/core.channels,"read within reference PCM");
  require(std::memcmp(data.data(),ref.data.data()+position*core.channels,n*core.channels*sizeof(int32_t))==0,"real seek output equals reference; no stale samples");
  core.updatePosition(core.submitted.load()-core.base); // Simulated output counter, NOT device measurement.
  require(core.actual==core.submitted.load(),"simulated frame position exact");remaining-=n;
 }
}
// The oracle is computed from signed PCM before encoding, independently of the decoder and packer.
int createVector(Reference& ref,unsigned bits,unsigned channels,unsigned frames,unsigned block,bool indexed,unsigned rate=8000) {
 const int64_t scale=INT64_C(1)<<(32-bits);
 const int32_t low=INT32_MIN/scale,high=INT32_MAX/scale;
 const int32_t pairs[][2]={{low,high},{high,low},{0,-1},{1,0},{-1,1},{-123,987},{17,-259}};
 std::vector<FLAC__int32> raw;
 ref.data.clear();
 for(unsigned i=0;i<frames;i++) for(unsigned c=0;c<channels;c++) {
  const auto sample=i%8==7?static_cast<int32_t>(i%30001)*(c?-1:1):pairs[i%8][c%2];
  raw.push_back(sample);ref.data.push_back(sample*scale);
 }
 FILE* file=tmpfile();require(file!=nullptr,"create vector");
 const int fd=dup(fileno(file));require(fd>=0,"retain fixture after encoder closes FILE");
 auto* encoder=FLAC__stream_encoder_new();
 require(encoder && FLAC__stream_encoder_set_streamable_subset(encoder,false) &&
         FLAC__stream_encoder_set_compression_level(encoder,0) && FLAC__stream_encoder_set_channels(encoder,channels) &&
         FLAC__stream_encoder_set_bits_per_sample(encoder,bits) && FLAC__stream_encoder_set_sample_rate(encoder,rate) &&
         FLAC__stream_encoder_set_blocksize(encoder,block),"configure vector");
 FLAC__StreamMetadata* table=nullptr;
 if(indexed) {
  table=FLAC__metadata_object_new(FLAC__METADATA_TYPE_SEEKTABLE);
  require(table && FLAC__metadata_object_seektable_template_append_spaced_points(table,3,frames) &&
          FLAC__stream_encoder_set_metadata(encoder,&table,1),"vector seek table");
 }
 require(FLAC__stream_encoder_init_FILE(encoder,file,nullptr,nullptr)==FLAC__STREAM_ENCODER_INIT_STATUS_OK,"init vector");
 require(FLAC__stream_encoder_process_interleaved(encoder,raw.data(),frames) && FLAC__stream_encoder_finish(encoder),"encode vector");
 FLAC__stream_encoder_delete(encoder);
 if(table) FLAC__metadata_object_delete(table);
 return fd;
}
// Oracle = signed samples BEFORE FLAC encoding, including full-scale extrema,
// channel-asymmetric low bits and a final short block. Neither Dsp64 nor the
// USB packer generates the expected bytes. No physical output is opened.
void runUsbExactVectors() {
 using namespace sonora::uac;
 constexpr unsigned hz=48000, frames=4807, ramp=hz/50;
 struct Case {unsigned bits, slot, precision;};
 for(const Case c : {Case{16,2,16}, Case{16,3,24}, Case{24,3,24}, Case{24,4,24}, Case{32,4,32}}) {
  const auto before=fdCount();
  Reference ref;
  const int fd=createVector(ref,c.bits,2,frames,256,true,hz);
  auto instance=std::make_unique<DecoderCore>();
  auto& core=*instance;
  require(core.open(fd) && core.resume()==0,"USB reference decoder");
  readCompare(core,ref,frames);
  core.close();
  require(core.open(fd),"reopen USB reference");close(fd);
  const auto pcm=PcmFormat::create(c.slot,c.precision);
  const auto plan=PacketPlan::create(PacketSpeed::Full,1,1023,hz,c.slot,{hz});
  require(pcm && plan,"synthetic same-rate USB alt");
  Dsp64 dsp;
  dsp.configure(c.bits,c.slot,0.25,true,1,hz);
  const double eq[]={0.5,1.0,0.25,0,0,0,0};
  require(dsp.equalize(hz,eq,7),"install non-unity DSP to test exact bypass");
  std::atomic<int> gain{0}; // Explicitly chosen unity in memory only.
  MusicFeed feed(core,dsp,*plan,*pcm,hz,0x03,1,gain,true);
  require(!feed.lastPacketExact() && core.resume()==0,"pending startup is not exact");
  unsigned compared=0;
  for(unsigned start=0; start<frames; start+=48) {
   uint8_t packet[384]{};
   require(feed.renderPacket(packet)==static_cast<int>(96*c.slot),"48 stereo source frames per packet");
   if(start<ramp || start+48>frames-ramp) {
    require(!feed.lastPacketExact(),"attack, EOF release and padding excluded");
    continue;
   }
   require(feed.lastPacketExact(),"steady USB PCM uses integer path");
   for(unsigned i=0;i<96;++i) {
    const auto aligned=static_cast<uint32_t>(ref.data[2*start+i]);
    for(unsigned b=0;b<c.slot;++b) {
     const auto expected=static_cast<uint8_t>(aligned >> (8*(4-c.slot+b)));
     require(packet[i*c.slot+b]==expected,"pre-encode PCM to FLAC ring to USB bytes");
    }
   }
   compared+=48;
  }
  require(compared==2880 && feed.done() && !feed.underruns(),"complete steady-state comparison");
  core.close();require(fdCount()==before,"exact USB vectors release FDs");
  std::printf("PASS: FLAC %u -> USB %u/%u bytes, %u stereo frames byte-exact outside ramps (no USB I/O)\n",
              c.bits,c.precision,c.slot,compared);
 }
}
// Same-format gapless over the production renderer. Reap in simulated 1 ms
// increments, without ever opening a system audio device or USB handle.
void runUsbBoundary(DecoderCore& core, const char* path, const char* other) {
 using namespace sonora::uac;
 const auto baseline=fdCount();
 Reference ref;ref.load(path);
 const auto plan=PacketPlan::create(PacketSpeed::Full,1,1023,48000,3,{48000});
 const auto pcm=PcmFormat::create(3,24);
 require(plan && pcm,"USB 48 kHz packed reference");
 for(int iteration=0;iteration<2;++iteration) {
  const int fd=open(path,O_RDONLY), mismatch=open(other,O_RDONLY);
  require(core.open(fd) && core.channels==2 && core.rate==48000 && core.bits==24,"USB boundary open");
  require(core.queueNext(mismatch)==DecoderCore::OutputError,"cross-rate cannot reuse USB lease");
  require(core.queueNext(fd)==0,"queue equal-format FLAC");close(fd);close(mismatch);
  Dsp64 dsp;dsp.configure(24,3,1,false,1,48000);
  std::atomic<int> gain{0}; // memory-only oracle
  MusicFeed feed(core,dsp,*plan,*pcm,48000,3,iteration+1,gain,true);
  require(core.resume()==0,"start USB gapless render");
  uint8_t packet[288]{};
  if(iteration==0) {
   require(feed.renderPacket(packet)==288,"prepare unreaped slot");
   feed.retired=true;feed.complete(48);
   require(feed.head==0 && core.pause()==0 && restoreUsbPause(core)==1 && !core.nextSource &&
           core.generation==0 && core.actual==0 && core.submittedForTrack()==0,"discard stale generation and rewind pause");
  } else {
   const auto total=core.total;
   const auto until=std::chrono::steady_clock::now()+std::chrono::seconds(20);
   for(uint64_t offset=0;offset<total+1200;offset+=48) {
    while(core.ring.available()<4096 && !core.eof && !core.failed && std::chrono::steady_clock::now()<until)
     std::this_thread::sleep_for(std::chrono::microseconds(200));
    require(std::chrono::steady_clock::now()<until && feed.renderPacket(packet)==288 && !feed.underruns(),"bounded USB continuity");
    if(offset+48>=total-960) for(int i=0;i<96;++i)
     require(pcm->unpackI32(packet+3*i)==ref.data[(offset*2+i)%(total*2)],"no silence or second attack at track boundary");
    feed.complete(48);core.updatePosition(feed.head);
    require(core.actual==(offset+48)%total && core.generation==(offset+48)/total,"track-relative frame on USB completion");
   }
   feed.retired=true;
  }
  core.close();require(fdCount()==baseline,"USB boundary FDs released");
 }
}
void runKnownVectors(DecoderCore& core) {
 Reference ref;
 constexpr unsigned frames=199;
 for(unsigned bits:{16u,20u,24u,32u}) for(unsigned channels:{1u,2u}) {
  const int fd=createVector(ref,bits,channels,frames,64,channels==2);
  require(core.open(fd) && core.channels==channels && core.bits==bits && core.rate==8000 && core.total==frames,"vector STREAMINFO");
  close(fd);
  require(core.resume()==0,"play vector");
  readCompare(core,ref,frames);
  require(core.eof && !core.failed && core.starvation==0,"short final block is clean EOF");
  for(auto target:{133,63,64,65,198,0}) {
   require(core.seek(target)==0 && core.resume()==0,"seek with or without SEEKTABLE");
   readCompare(core,ref,frames-target);
  }
  core.poll();require(core.state==DecoderCore::Stopped && !core.failed,"vector drained");core.close();
 }
 // A synchronous seek callback may emit more samples than the ordinary 8 kHz prefill.
 int fd=createVector(ref,16,1,33000,32768,false);
 require(core.open(fd) && core.seek(5)==0 && core.resume()==0,"large FLAC block fits gated seek");close(fd);
 readCompare(core,ref,32995);core.close();
 fd=createVector(ref,16,3,frames,64,false);
 require(!core.open(fd) && std::strstr(core.openError,"channel layout"),"multichannel rejected explicitly");close(fd);
 fd=createVector(ref,16,2,frames,64,false);
 // The low byte of the 36-bit sample count is at offset 25. All higher bits here are zero.
 const uint8_t unknown=0,tooFew=frames-1,tooMany=frames+1;
 require(pwrite(fd,&unknown,1,25)==1 && core.open(fd) && core.total==0 && core.resume()==0,"unspecified length");
 readCompare(core,ref,frames);core.poll();
 require(core.total==frames && core.state==DecoderCore::Stopped,"unknown length established at EOF");core.close();
 for(uint8_t total:{tooFew,tooMany}) {
  require(pwrite(fd,&total,1,25)==1 && !core.open(fd) && core.failed && !core.eof,"mismatched sample count is an error");
 }
 const uint8_t exact=frames,smallerBlocks[]={0,16,0,16};
 require(pwrite(fd,&exact,1,25)==1 && pwrite(fd,smallerBlocks,4,8)==4 && !core.open(fd) && core.failed && !core.eof,"frame exceeds declared maximum");
 require(pwrite(fd,&unknown,1,9)==1 && !core.open(fd) && core.failed,"invalid minimum block");close(fd);
 fd=createVector(ref,24,2,25000,256,false);
 struct stat info{};
 require(fstat(fd,&info)==0 && ftruncate(fd,info.st_size-4)==0,"truncate last frame");
 require(core.open(fd) && core.resume()==0,"valid initial blocks");close(fd);
 readCompare(core,ref,512);
 int32_t output[512];
 for(int i=0;i<2000 && !core.failed && !core.eof;i++) {
  if(!core.readRingPcm(output,256)) std::this_thread::sleep_for(std::chrono::milliseconds(1));
 }
 core.poll();require(core.failed && !core.eof && core.state==DecoderCore::Error && !core.readRingPcm(output,256),"mid-track truncation gates output");
 core.close();
}
void runUsbSizerVectors() {
 IsoPacketSizer s;
 require(s.next()==0 && s.peak()==0,"unconfigured sizer produces nothing");
 // Nominal cadence is exact over a full second at HS and FS alike.
 s.configure(44100,8000,8000,0);
 uint64_t total=0; for(int i=0;i<8000;i++) total+=s.next();
 require(total==44100,"HS 44.1k cadence averages exactly the source rate");
 require(s.peak()==6,"HS 44.1k peak packet is 6 frames");
 s.configure(44100,1000,1000,0);
 total=0; for(int i=0;i<1000;i++) total+=s.next();
 require(total==44100,"FS 44.1k cadence averages exactly the source rate");
 // One packet every two microframes still averages the source rate.
 s.configure(44100,4000,8000,1);
 total=0; for(int i=0;i<4000;i++) total+=s.next();
 require(total==44100,"HS 44.1k at 250us packets averages exactly");
 s.configure(192000,8000,8000,0);
 require(s.peak()==24,"HS 192k peak packet is 24 frames");
 // Explicit feedback, HS Q16.16 per microframe: DAC runs 48048 Hz.
 s.configure(48000,8000,8000,0);
 s.updateFromFeedback(static_cast<uint32_t>((48048ULL<<16)/8000),4);
 total=0; for(int i=0;i<8000;i++) total+=s.next();
 require(total>=48046 && total<=48048,"HS feedback steers cadence to DAC clock");
 // Explicit feedback, FS 10.14 per millisecond: same DAC clock.
 s.configure(48000,1000,1000,0);
 s.updateFromFeedback(static_cast<uint32_t>((48048ULL*16384)/1000),3);
 total=0; for(int i=0;i<1000;i++) total+=s.next();
 require(total>=48046 && total<=48048,"FS feedback steers cadence to DAC clock");
 // Misaligned HS report (12.13-style wire value): auto-alignment finds it.
 s.configure(48000,8000,8000,0);
 s.updateFromFeedback(49201,4);
 total=0; for(int i=0;i<8000;i++) total+=s.next();
 require(total>=48046 && total<=48048,"misaligned feedback format is aligned once");
 // Garbage after a lock is ignored, cadence stays nominal.
 const uint32_t before=s.measuredPerPacketQ16();
 s.updateFromFeedback(0x0fffffff,4);
 require(s.measuredPerPacketQ16()==before,"out-of-range feedback is ignored");
 s.updateFromFeedback(0,4);
 require(s.measuredPerPacketQ16()==before,"zero feedback is ignored");
}
int main(int argc,char** argv) {
 if(argc==2 && std::strcmp(argv[1],"--usb-music")==0) {runUsbExactVectors();return testMusicFlac();}
 require(argc==4,"three FLAC fixtures required");
 runUsbSizerVectors();
 const auto fds=fdCount(),tasks=taskCount();
 DecoderCore core;
 runUsbBoundary(core,argv[2],argv[3]);
 runKnownVectors(core);
 require(fdCount()==fds,"generated vector descriptors released");
 {
  int fd=open(argv[1],O_RDONLY);require(fd>=0,"init failure source fd");
  failStreamInit=true;
  require(!core.open(fd) && core.state==DecoderCore::Error,"initialization failure releases reader-owned duplicate once");
  require(fcntl(fd,F_GETFD)>=0,"initialization failure preserves caller fd");
  close(fd);core.close();require(fdCount()==fds,"initialization failure descriptor count stable");
  failStreamInit=false;
  fd=open(argv[1],O_RDONLY);require(fd>=0 && core.open(fd),"recover after initialization failure");close(fd);
  int next=open(argv[1],O_RDONLY);require(next>=0,"next initialization failure source fd");
  failStreamInit=true;
  require(core.queueNext(next)==DecoderCore::DecodeError,"next initialization failure releases reader-owned duplicate once");
  require(fcntl(next,F_GETFD)>=0,"next initialization failure preserves caller fd");
  close(next);failStreamInit=false;
  require(core.state==DecoderCore::Prepared && !core.nextSource,"failed next initialization preserves current decoder");
  core.close();require(fdCount()==fds,"next initialization failure descriptor count stable");
 }
 for(int track=1;track<=3;track++) {
  Reference ref;ref.load(argv[track]);
  for(int cycle=0;cycle<4;cycle++) {
   int fd=open(argv[track],O_RDONLY);require(fd>=0,"source fd");require(core.open(fd),"open real core");close(fd);
   require(core.state==DecoderCore::Prepared,"prepared");require(core.resume()==0,"start");
   readCompare(core,ref,1000);require(core.pause()==0,"pause");auto paused=core.submitted.load();
   int32_t dummy[2];require(core.readRingPcm(dummy,1)==0 && core.submitted==paused,"paused counter stable");
   require(core.resume()==0,"resume");readCompare(core,ref,1000);
   const int64_t targets[]={static_cast<int64_t>(core.rate*10),static_cast<int64_t>(core.rate),-1,static_cast<int64_t>(core.total+1)};
   uint64_t gen=0;
   for(auto target:targets) {
    require(core.pause()==0,"gate before seek");
    require(core.seek(target)==0,"FLAC seek absolute");require(core.generation==++gen,"generation increment");
    require(core.submitted==clampSeek(target,core.total) && core.base==core.submitted && core.actual==core.base,"seek counters reset");
    require(core.resume()==0,"resume after seek");
    auto available=core.total-core.base;if(available)readCompare(core,ref,std::min<uint64_t>(500,available));
   }
   core.updatePosition(0);core.poll();require(core.state==DecoderCore::Stopped,"EOF drain state");
   core.close();require(fdCount()==fds,"no duplicated descriptor leaks");
  }
  // Decode to EOF through real producer and compare every frame.
  int fd=open(argv[track],O_RDONLY);require(core.open(fd),"reopen full drain");close(fd);require(core.resume()==0,"start full drain");
  readCompare(core,ref,core.total);
  for(int i=0;i<200 && !core.eof.load();i++)std::this_thread::sleep_for(std::chrono::milliseconds(1));
  core.poll();require(core.state==DecoderCore::Stopped && !core.failed,"full EOF exact");core.close();
 }
 // Gapless producer swap: exact reference boundary, one ring, no reset or silence inserted.
 {
  Reference ref;ref.load(argv[2]);
  int first=open(argv[2],O_RDONLY);require(core.open(first),"gapless first source");close(first);
  int next=open(argv[2],O_RDONLY);require(core.queueNext(next)==0,"preopen same-format decoder");close(next);
  const auto total=core.total;require(core.resume()==0,"gapless start");
  uint64_t readFrames=0;std::array<int32_t,512> pcm{};
  const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(30);
  while(readFrames<2*total) {
   require(std::chrono::steady_clock::now()<deadline,"gapless bounded progress");
   // Do not let one compare span a boundary; compare each frame against reference modulo total.
   auto n=core.readRingPcm(pcm.data(),256);
   if(!n) {require(!core.failed,"gapless decode healthy");std::this_thread::sleep_for(std::chrono::microseconds(100));continue;}
   for(unsigned i=0;i<n;i++) require(std::memcmp(pcm.data()+i*core.channels,ref.data.data()+((readFrames+i)%total)*core.channels,core.channels*sizeof(int32_t))==0,"gapless exact boundary sample continuity");
   readFrames+=n;core.updatePosition(readFrames);
  }
  for(int i=0;i<200 && !core.eof;i++)std::this_thread::sleep_for(std::chrono::milliseconds(1));
  core.poll();require(core.generation==1 && core.actual==total && core.submittedForTrack()==total && core.state==DecoderCore::Stopped,"gapless per-track hardware-position boundary reset");
  require(!core.failed,"gapless decoder clean");core.close();require(fdCount()==fds,"gapless descriptors released");
 }
 for(int i=0;i<50;i++) {
  int fd=open(argv[i%2?1:3],O_RDONLY);require(core.open(fd),"switch open");close(fd);
  int next=open(argv[i%2?1:3],O_RDONLY);require(core.queueNext(next)==0,"switch prepare next");close(next);
  require(core.resume()==0,"switch resume");core.close();require(fdCount()==fds,"switch descriptor count");
 }
 {
  Reference ref;ref.load(argv[3]);int fd=open(argv[3],O_RDONLY);require(core.open(fd),"seek stress open");close(fd);
  require(core.rate==96000 && core.bits==24 && core.resume()==0,"seek stress format");
  std::atomic<bool> running{true};
  std::thread consumer([&] {int32_t buf[512];while(running) {core.readRingPcm(buf,256);std::this_thread::sleep_for(std::chrono::milliseconds(2));}});
  auto deadline=std::chrono::steady_clock::now();
  for(int i=0;i<100;i++) {
   deadline+=std::chrono::milliseconds(30);
   auto target=core.total*((i*73+17)%100)/100;
   require(core.seek(target)==0 && core.actual==target,"rapid seek alignment");
   if(i==99) {running=false;consumer.join();}
   require(core.resume()==0,"rapid seek resume");std::this_thread::sleep_until(deadline);
  }
  readCompare(core,ref,500);core.close();require(fdCount()==fds,"seek descriptor count");
 }
 FILE* empty=tmpfile();require(empty && !core.open(fileno(empty)),"zero length");fclose(empty);
 const auto beforeTimeout=core.providerTimeouts.load();
 int stalled[2];require(pipe(stalled)==0,"stall pipe");auto begin=std::chrono::steady_clock::now();
 require(!core.open(stalled[0]),"stalled provider bounded failure");close(stalled[0]);close(stalled[1]);
 require(std::chrono::steady_clock::now()-begin<std::chrono::seconds(4) && core.providerTimeouts==beforeTimeout+1,"pipe timeout recorded");
 {
  Reference replacement;replacement.load(argv[3]);
  int fd=open(argv[1],O_RDONLY);require(fd>=0 && core.open(fd) && core.seekable,"seekable provider prepares");
  require(lseek(fd,0,SEEK_CUR)==0,"reader preserves caller's position");close(fd);
  int barrier[2];require(pipe(barrier)==0,"provider barrier");stallNextRead=barrier[0];
  require(core.resume()==0,"start before provider stalls");
  const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(2);
  int32_t pcm[512];
  while(blockedFd<0 && std::chrono::steady_clock::now()<deadline) {
   core.readRingPcm(pcm,256);std::this_thread::sleep_for(std::chrono::microseconds(100));
  }
  const int old=blockedFd.load();require(old>=0,"seekable read in flight");
  begin=std::chrono::steady_clock::now();core.close();
  require(std::chrono::steady_clock::now()-begin<std::chrono::seconds(1),"cancel before stalled read completes");
  require(core.providerTimeouts==beforeTimeout+2 && blockedFd==old && fcntl(old,F_GETFD)>=0,"abandoned read retains its own duplicate");
  fd=open(argv[3],O_RDONLY);require(fd>=0 && core.open(fd) && core.resume()==0,"replace while previous read still blocked");close(fd);
  require(blockedFd==old && write(barrier[1],"x",1)==1,"release stale read after replacement");
  for(int i=0;i<500 && fcntl(old,F_GETFD)>=0;i++) std::this_thread::sleep_for(std::chrono::milliseconds(1));
  require(blockedFd<0 && fcntl(old,F_GETFD)<0 && errno==EBADF,"retired reader closes its duplicate");
  close(barrier[0]);close(barrier[1]);
  readCompare(core,replacement,core.rate);core.close();require(fdCount()==fds,"replacement preserves descriptor count");
 }
 // PCM bridge: seekPcm resumes internally, so the engine's follow-up resume
 // must succeed as a no-op rather than fail with InvalidState.
 {
  DecoderCore pcm;
  require(pcm.openPcm(48000,2,48000*60),"open pcm source");
  require(pcm.resume()==0,"pcm start");
  require(pcm.pcmSeek(48000)==0,"pcm seek");
  require(pcm.resume()==0,"pcm resume after seek");
  require(pcm.resume()==0,"pcm resume is idempotent while playing");
  require(pcm.pause()==0 && pcm.resume()==0,"pcm pause and resume");
  pcm.close();
 }
 // Real malformed and truncated input: output remains gated, error and subsequent recovery.
 FILE* bad=tmpfile();require(bad!=nullptr,"malformed temp");fputs("not a FLAC",bad);fflush(bad);rewind(bad);
 require(!core.open(fileno(bad)) && core.state==DecoderCore::Error,"malformed rejected");fclose(bad);
 FILE* truncated=tmpfile();int source=open(argv[1],O_RDONLY);char bytes[128];int n=read(source,bytes,sizeof(bytes));close(source);fwrite(bytes,1,n,truncated);fflush(truncated);rewind(truncated);
 bool opened=core.open(fileno(truncated));
 if(opened) {core.resume();for(int i=0;i<2000 && !core.failed;i++) {int32_t out[512];core.readRingPcm(out,256);std::this_thread::sleep_for(std::chrono::milliseconds(1));}core.poll();}
 require(core.state==DecoderCore::Error,"truncation enters Error");core.close();fclose(truncated);
 // Nonseekable SAF equivalent: pipe with a complete valid FLAC, no deadlock on worker cancellation.
 signal(SIGPIPE,SIG_IGN);int pipeFd[2];require(pipe(pipeFd)==0,"pipe create");
 std::thread pipeWriter([&] {int input=open(argv[1],O_RDONLY);char block[4096];ssize_t count;while((count=read(input,block,sizeof(block)))>0) {ssize_t offset=0;while(offset<count) {auto w=write(pipeFd[1],block+offset,count-offset);if(w<=0) {close(input);close(pipeFd[1]);return;}offset+=w;}}close(input);close(pipeFd[1]);});
 require(core.open(pipeFd[0]),"nonseekable source prepares");close(pipeFd[0]);auto before=core.state.load();
 require(core.seek(100)==DecoderCore::NonSeekable && core.state==before && core.generation==0,"nonseekable seek rejected without state mutation");core.close();pipeWriter.join();
 int valid=open(argv[1],O_RDONLY);require(core.open(valid),"recovery after errors");close(valid);core.close();
 require(fdCount()==fds,"final descriptor count stable");
 for(int i=0;i<200 && taskCount()!=tasks;i++)std::this_thread::sleep_for(std::chrono::milliseconds(1));
 require(taskCount()==tasks,"no lingering decoder threads");
 std::printf("PASS: %u runtime assertions; real FLAC seeks/reference PCM, pause/resume, EOF, 12 lifecycle cycles across three rates, malformed/truncated recovery, pipe and seekable stalls, FD/thread stability\n",assertions);
}
