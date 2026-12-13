#include <FLAC/stream_decoder.h>
static bool failFileInit=false;
static FLAC__StreamDecoderInitStatus initFileForTest(FLAC__StreamDecoder* decoder,FILE* file,
 FLAC__StreamDecoderWriteCallback write,FLAC__StreamDecoderMetadataCallback metadata,
 FLAC__StreamDecoderErrorCallback error,void* context) {
 const auto result=FLAC__stream_decoder_init_FILE(decoder,file,write,metadata,error,context);
 // Simulate allocation failure after libFLAC has taken ownership of FILE.
 return failFileInit && result==FLAC__STREAM_DECODER_INIT_STATUS_OK?FLAC__STREAM_DECODER_INIT_STATUS_MEMORY_ALLOCATION_ERROR:result;
}
#define FLAC__stream_decoder_init_FILE initFileForTest
#include "decoder_core.h"
#undef FLAC__stream_decoder_init_FILE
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
  for(unsigned i=0;i<f->header.blocksize;i++) for(unsigned ch=0;ch<f->header.channels;ch++) ref.data.push_back(alignPcm(input[ch][i],f->header.bits_per_sample));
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
  require(std::memcmp(data.data(),ref.data.data()+position*core.channels,n*core.channels*sizeof(int32_t))==0,"real seek output equals reference; no stale samples");
  core.updatePosition(core.submitted.load()-core.base); // Simulated output counter, NOT device measurement.
  require(core.actual==core.submitted.load(),"simulated frame position exact");remaining-=n;
 }
}
int main(int argc,char** argv) {
 require(argc==4,"three FLAC fixtures required");
 const auto fds=fdCount(),tasks=taskCount();
 DecoderCore core;
 {
  int fd=open(argv[1],O_RDONLY);require(fd>=0,"init failure source fd");
  failFileInit=true;
  require(!core.open(fd) && core.state==DecoderCore::Error,"initialization failure releases decoder-owned file once");
  require(fcntl(fd,F_GETFD)>=0,"initialization failure preserves caller fd");
  close(fd);core.close();require(fdCount()==fds,"initialization failure descriptor count stable");
  failFileInit=false;
  fd=open(argv[1],O_RDONLY);require(fd>=0 && core.open(fd),"recover after initialization failure");close(fd);
  int next=open(argv[1],O_RDONLY);require(next>=0,"next initialization failure source fd");
  failFileInit=true;
  require(core.queueNext(next)==DecoderCore::DecodeError,"next initialization failure releases decoder-owned file once");
  require(fcntl(next,F_GETFD)>=0,"next initialization failure preserves caller fd");
  close(next);failFileInit=false;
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
 int stalled[2];require(pipe(stalled)==0,"stall pipe");auto begin=std::chrono::steady_clock::now();
 require(!core.open(stalled[0]),"stalled provider bounded failure");close(stalled[0]);close(stalled[1]);
 require(std::chrono::steady_clock::now()-begin<std::chrono::seconds(4),"stall timeout");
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
 std::printf("PASS: %u runtime assertions; real FLAC seeks/reference PCM, pause/resume, EOF, 12 lifecycle cycles across three rates, malformed/truncated recovery, pipe seek rejection, FD/thread stability\n",assertions);
}
