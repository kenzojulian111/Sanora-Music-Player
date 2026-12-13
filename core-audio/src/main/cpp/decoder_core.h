#pragma once
#include "core_primitives.h"
#include "pcm_policy.h"
#include <FLAC/stream_decoder.h>
#include <thread>
#include <chrono>
#include <cstdio>
#include <unistd.h>
#include <array>
#include <memory>
#include <mutex>
#include <sys/resource.h>
#include <poll.h>
#include <cerrno>

// All non-consumer methods are control-only, serialized by Engine's control mutex.
// The decoder thread owns libFLAC between launch() and haltWorker()/join().
class DecoderCore {
public:
 enum State { Idle, Prepared, Playing, Paused, Draining, Stopped, Error };
 enum Result { Ok=0, InvalidState=-1, NonSeekable=-2, DecodeError=-3, OutputError=-4 };
 static_assert(std::atomic<uint64_t>::is_always_lock_free);
 PcmRing<(1u<<18)> ring;
 std::atomic<uint64_t> submitted{0}, decoded{0};
 std::atomic<uint32_t> consumers{0}, starvation{0};
 std::atomic<bool> gated{true}, cancel{false}, eof{false}, failed{false};
 std::atomic<State> state{Idle};
 uint64_t total=0,base=0,generation=0,actual=0;
 unsigned rate=0,channels=0,bits=0;
 bool seekable=false;
 FLAC__StreamDecoder* decoder=nullptr;
 struct NextSource {
  DecoderCore* owner=nullptr;
  FLAC__StreamDecoder* decoder=nullptr;
  uint64_t total=0;unsigned rate=0,channels=0,bits=0;bool valid=true;
  ~NextSource() {if(decoder) {FLAC__stream_decoder_finish(decoder);FLAC__stream_decoder_delete(decoder);}}
  static void metadata(const FLAC__StreamDecoder*,const FLAC__StreamMetadata* m,void* context) {
   auto& n=*static_cast<NextSource*>(context);
   if(m->type==FLAC__METADATA_TYPE_STREAMINFO) {n.total=m->data.stream_info.total_samples;n.rate=m->data.stream_info.sample_rate;n.channels=m->data.stream_info.channels;n.bits=m->data.stream_info.bits_per_sample;}
  }
  static void error(const FLAC__StreamDecoder*,FLAC__StreamDecoderErrorStatus,void* context) {auto& n=*static_cast<NextSource*>(context);n.valid=false;if(n.owner) n.owner->failed=true;}
 };
 std::unique_ptr<NextSource> nextSource;
 std::unique_ptr<NextSource> activeSource;
 std::mutex producerCommands; // Decoder/control only. Never acquired by PCM consumers.
 std::atomic<bool> nextReady{false}, boundaryPending{false};
 std::atomic<uint64_t> boundary{0};
 uint64_t timelineOffset=0,hardwareOffset=0,hardwareOrigin=0;
 unsigned workerBits=0;
 std::thread worker;
 ~DecoderCore() { close(); }
 static const char* name(State s) { static const char* names[]={"Idle","Prepared","Playing","Paused","Draining","Stopped","Error"};return names[s]; }
 static void metadata(const FLAC__StreamDecoder*,const FLAC__StreamMetadata* m,void* context) {
  auto& e=*static_cast<DecoderCore*>(context);
  if(m->type==FLAC__METADATA_TYPE_STREAMINFO) { e.rate=m->data.stream_info.sample_rate;e.channels=m->data.stream_info.channels;e.bits=m->data.stream_info.bits_per_sample;e.total=m->data.stream_info.total_samples; }
 }
 static void error(const FLAC__StreamDecoder*,FLAC__StreamDecoderErrorStatus,void* context) { static_cast<DecoderCore*>(context)->failed=true; }
 static FLAC__StreamDecoderWriteStatus write(const FLAC__StreamDecoder*,const FLAC__Frame* f,const FLAC__int32* const data[],void* context) {
  auto& e=*static_cast<DecoderCore*>(context);
  if(f->header.sample_rate!=e.rate || f->header.channels!=e.channels || f->header.bits_per_sample!=e.workerBits) { e.failed=true;return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT; }
  std::array<int32_t,512> scratch{};
  for(unsigned pos=0;pos<f->header.blocksize;) {
   if(e.cancel.load()) return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
   unsigned frames=std::min<unsigned>({f->header.blocksize-pos,256,e.ring.freeSpace()/e.channels});
   if(!frames) { std::this_thread::sleep_for(std::chrono::milliseconds(1));continue; }
   for(unsigned i=0;i<frames;i++) for(unsigned c=0;c<e.channels;c++) scratch[i*e.channels+c]=alignPcm(data[c][pos+i],e.workerBits);
   e.ring.push(scratch.data(),frames*e.channels);pos+=frames;e.decoded.fetch_add(frames);
  }
  return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
 }
 void gate() { gated.store(true);while(consumers.load()!=0) std::this_thread::sleep_for(std::chrono::microseconds(100)); }
 void haltWorker() { cancel=true;if(worker.joinable()) worker.join(); }
 void launch() {
  cancel=false;
  ring.sizeForStream(rate,channels);
  worker=std::thread([this] {
   setpriority(PRIO_PROCESS,0,-19);
   uint64_t expected=timelineOffset+total;
   while(!cancel.load() && !failed.load()) {
    if(FLAC__stream_decoder_get_state(decoder)==FLAC__STREAM_DECODER_END_OF_STREAM) {
     std::lock_guard<std::mutex> command(producerCommands);
     if(expected && decoded.load()!=expected) {failed=true;break;}
     if(!nextReady.load(std::memory_order_acquire)) {eof=true;break;}
     // Both decoders were initialized off the realtime path. Only this producer writes the ring.
     auto* replacement=nextSource->decoder;
     FLAC__stream_decoder_finish(decoder);FLAC__stream_decoder_delete(decoder);
     decoder=replacement;nextSource->decoder=nullptr;workerBits=nextSource->bits;
     boundary.store(expected,std::memory_order_relaxed);expected+=nextSource->total;
     nextReady.store(false,std::memory_order_release);
     boundaryPending.store(true,std::memory_order_release);
     continue;
    }
    if(!FLAC__stream_decoder_process_single(decoder)) { if(!cancel.load()) failed=true;break; }
   }
   if(!cancel.load()) {
    if(expected && decoded.load()!=expected) failed=true; // Detect truncated streams even if decoder reports EOF.
    eof=true;
   }
  });
 }
 void prefill() {
  // Prepare 250 ms of source PCM before ungating, bounded by half the ring.
  // Real SAF reads/decoder scheduling can exceed a single low-latency burst after a seek.
  const auto target=std::min<uint32_t>((1u<<17),std::max<uint32_t>(8192,(rate/4)*channels));
  for(int i=0;i<500 && ring.available()<target && !eof.load() && !failed.load();i++)
   std::this_thread::sleep_for(std::chrono::milliseconds(1));
 }
 void close() {
  gate();haltWorker();
  if(decoder) { FLAC__stream_decoder_finish(decoder);FLAC__stream_decoder_delete(decoder);decoder=nullptr; }
  nextReady=false;boundaryPending=false;nextSource.reset();activeSource.reset();
  state=Stopped;
 }
 struct PipeInput { int fd;std::atomic<bool>* cancelled; };
 static int readPipe(void* cookie,char* data,int length) {
  auto& pipe=*static_cast<PipeInput*>(cookie);
  pollfd pfd{pipe.fd,POLLIN,0};
  for(int i=0;i<40 && !pipe.cancelled->load();++i) {
   int ready=::poll(&pfd,1,50);
   if(ready>0) return static_cast<int>(::read(pipe.fd,data,length));
   if(ready<0 && errno!=EINTR) return -1;
  }
  errno=ETIMEDOUT;return -1;
 }
 static int closePipe(void* cookie) {
  std::unique_ptr<PipeInput> pipe(static_cast<PipeInput*>(cookie));return ::close(pipe->fd);
 }
 FILE* inputFile(int copy,bool canSeek) {
  if(canSeek) return fdopen(copy,"rb");
  auto pipe=std::make_unique<PipeInput>(PipeInput{copy,&cancel});
  auto* f=funopen(pipe.get(),readPipe,nullptr,nullptr,closePipe);
  if(f) pipe.release();
  return f;
 }
 bool open(int fd) {
  close();ring.resetQuiescent();submitted=0;decoded=0;starvation=0;base=generation=actual=total=0;timelineOffset=hardwareOffset=hardwareOrigin=0;rate=channels=bits=workerBits=0;eof=false;failed=false;
  const int copy=dup(fd);if(copy<0) {state=Error;return false;}
  seekable=lseek(copy,0,SEEK_SET)>=0;
  cancel=false;FILE* file=inputFile(copy,seekable);if(!file) {::close(copy);state=Error;return false;}
  decoder=FLAC__stream_decoder_new();if(!decoder) {fclose(file);state=Error;return false;}
  // libFLAC owns file even when initialization fails after allocation begins.
  if(FLAC__stream_decoder_init_FILE(decoder,file,write,metadata,error,this)!=FLAC__STREAM_DECODER_INIT_STATUS_OK) {close();state=Error;return false;}
  if(!FLAC__stream_decoder_process_until_end_of_metadata(decoder) || failed.load() || !rate || channels<1 || channels>2 || bits<4 || bits>32) {close();state=Error;return false;}
  workerBits=bits;state=Prepared;launch();prefill();if(failed.load()) {close();state=Error;return false;}return true;
 }
 // Control-only. One pending next track; seek is rejected while committed to this boundary.
 int queueNext(int fd) {
  if(state==Error || state==Stopped || nextSource || eof.load() || !total) return InvalidState;
  auto n=std::make_unique<NextSource>();const int copy=dup(fd);if(copy<0) return DecodeError;
  FILE* file=inputFile(copy,lseek(copy,0,SEEK_SET)>=0);if(!file) {::close(copy);return DecodeError;}
  n->decoder=FLAC__stream_decoder_new();if(!n->decoder) {fclose(file);return DecodeError;}
  // Metadata callbacks need NextSource, PCM callbacks need DecoderCore: initialize metadata first,
  // then use a forwarding context whose lifetime is retained until this boundary is committed.
  if(FLAC__stream_decoder_init_FILE(n->decoder,file,nextWrite,NextSource::metadata,NextSource::error,n.get())!=FLAC__STREAM_DECODER_INIT_STATUS_OK) return DecodeError;
  if(!FLAC__stream_decoder_process_until_end_of_metadata(n->decoder) || !n->valid || !n->total || n->bits<4 || n->bits>32) return DecodeError;
  if(n->rate!=rate || n->channels!=channels || n->bits!=bits) return OutputError;
  std::lock_guard<std::mutex> command(producerCommands);
  if(eof.load()) return InvalidState;
  n->owner=this;nextSource=std::move(n);nextReady.store(true,std::memory_order_release);return Ok;
 }
 bool cancelNext() {
  std::lock_guard<std::mutex> command(producerCommands);
  if(!nextSource) return true;
  if(!nextReady.load()) return false;
  nextReady=false;nextSource.reset();return true;
 }
 static FLAC__StreamDecoderWriteStatus nextWrite(const FLAC__StreamDecoder* d,const FLAC__Frame* f,const FLAC__int32* const data[],void* context) {
  auto& n=*static_cast<NextSource*>(context);return write(d,f,data,n.owner);
 }
 int pause() {
  if(state!=Playing && state!=Draining) return InvalidState;
  gate();state=Paused;return Ok;
 }
 int resume() {
  if(state!=Prepared && state!=Paused) return InvalidState;
  state=eof.load()?Draining:Playing;gated=false;return Ok;
 }
 int canSeek() const { if(state==Idle || state==Stopped || state==Error || nextSource) return InvalidState;return seekable?Ok:NonSeekable; }
 int seek(int64_t requested) {
  const int valid=canSeek();if(valid!=Ok) return valid;
  const auto previous=state.load();gate();haltWorker();
  const auto target=clampSeek(requested,total);
  generation++;ring.resetQuiescent();eof=false;failed=false;cancel=false;timelineOffset=hardwareOffset=hardwareOrigin=0;hardwareOrigin=target;base=actual=target;submitted=target;decoded=target;
  // Cancellation may leave libFLAC ABORTED. flush preserves STREAMINFO and seek tables.
  if(!FLAC__stream_decoder_flush(decoder) || (target!=total && !FLAC__stream_decoder_seek_absolute(decoder,target))) {failed=true;state=Error;return DecodeError;}
  if(target==total) eof=true;else {launch();prefill();}
  if(failed.load()) {gate();haltWorker();state=Error;return DecodeError;}
  state=previous==Paused?Paused:Prepared; // Output owner resumes only after hardware baseline reset.
  return Ok;
 }
 // Realtime: no locks, allocation, JNI, I/O, sleeps or logging. Gate handshake is seq_cst.
 uint32_t readRingPcm(int32_t* destination,uint32_t frames) {
  consumers.fetch_add(1);
  if(gated.load()) {consumers.fetch_sub(1);return 0;}
  auto count=ring.pull(destination,frames*channels)/channels;
  submitted.fetch_add(count,std::memory_order_relaxed);
  if(count<frames && !eof.load()) starvation.fetch_add(1,std::memory_order_relaxed);
  consumers.fetch_sub(1);return count;
 }
 uint64_t submittedForTrack() const {const auto s=submitted.load();return s>timelineOffset?s-timelineOffset:0;}
 void updatePosition(uint64_t relative) {
  if(boundaryPending.load(std::memory_order_acquire) && relative+hardwareOrigin>=boundary.load()) {
   timelineOffset=boundary.load();hardwareOffset=timelineOffset-hardwareOrigin;bits=nextSource->bits;total=nextSource->total;
   base=0;generation++;boundaryPending=false;
   activeSource=std::move(nextSource);
  }
  actual=playbackPosition(base,relative>hardwareOffset?relative-hardwareOffset:0,submittedForTrack(),total);
 }
 void poll() {
  if(failed.load()) {gate();haltWorker();state=Error;}
  else if(state==Playing && eof.load()) state=Draining;
  if(state==Draining && eof.load() && ring.available()==0 && actual==total) {gate();state=Stopped;}
 }
};
