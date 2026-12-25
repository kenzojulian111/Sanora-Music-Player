#pragma once
#include "core_primitives.h"
#include "pcm_policy.h"
#include "provider_input.h"
#include <FLAC/stream_decoder.h>
#include <thread>
#include <chrono>
#include <array>
#include <memory>
#include <mutex>
#include <sys/resource.h>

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
 std::atomic<bool> gated{true}, eof{false}, failed{false};
 std::atomic<uint64_t> producerGeneration{0};
 // PCM producers currently inside a ring push. pcmSeek waits for this to
 // drain before resetting the ring (its indices may only be reset while
 // both sides are quiescent).
 std::atomic<uint32_t> producers{0};
 std::atomic<uint32_t> providerTimeouts{0};
 std::atomic<State> state{Idle};
 uint64_t total=0,base=0,generation=0,actual=0;
 std::atomic<unsigned> rate{0},channels{0},bits{0};
 const char* openError="none";
 bool seekable=false;
 // True when fed by writePcm() (streamed decode) instead of a FLAC Source.
 bool pcmMode=false;
 struct Source {
  DecoderCore& owner;
  uint64_t token;
  ProviderInput input;
  FLAC__StreamDecoder* decoder=nullptr;
  uint64_t total=0,nextFrame=0;
  unsigned rate=0,channels=0,bits=0,minBlock=0,maxBlock=0;
  bool valid=true,atEnd=false,seekFragment=false,shortBlock=false;
  explicit Source(DecoderCore& core):owner(core),token(core.producerGeneration.load()),input(core.providerTimeouts) {}
  ~Source() {if(decoder) FLAC__stream_decoder_delete(decoder);}
  static FLAC__StreamDecoderReadStatus read(const FLAC__StreamDecoder*,FLAC__byte* bytes,size_t* size,void* context) {
   auto& s=*static_cast<Source*>(context);
   const auto n=s.input.read(bytes,*size,s.owner.producerGeneration,s.token);
   *size=n>0?n:0;
   if(n<0) return FLAC__STREAM_DECODER_READ_STATUS_ABORT;
   s.atEnd=n==0;
   return n==0?FLAC__STREAM_DECODER_READ_STATUS_END_OF_STREAM:FLAC__STREAM_DECODER_READ_STATUS_CONTINUE;
  }
  static FLAC__StreamDecoderSeekStatus seek(const FLAC__StreamDecoder*,FLAC__uint64 offset,void* context) {
   auto& s=*static_cast<Source*>(context);
   if(offset>INT64_MAX) return FLAC__STREAM_DECODER_SEEK_STATUS_ERROR;
   s.input.position=offset;s.atEnd=false;return FLAC__STREAM_DECODER_SEEK_STATUS_OK;
  }
  static FLAC__StreamDecoderTellStatus tell(const FLAC__StreamDecoder*,FLAC__uint64* offset,void* context) {
   *offset=static_cast<Source*>(context)->input.position;return FLAC__STREAM_DECODER_TELL_STATUS_OK;
  }
  static FLAC__StreamDecoderLengthStatus length(const FLAC__StreamDecoder*,FLAC__uint64* size,void* context) {
   const auto length=static_cast<Source*>(context)->input.length();
   if(length<0) return FLAC__STREAM_DECODER_LENGTH_STATUS_UNSUPPORTED;
   *size=length;return FLAC__STREAM_DECODER_LENGTH_STATUS_OK;
  }
  static FLAC__bool eof(const FLAC__StreamDecoder*,void* context) {return static_cast<Source*>(context)->atEnd;}
  static void metadata(const FLAC__StreamDecoder*,const FLAC__StreamMetadata* m,void* context) {
   auto& n=*static_cast<Source*>(context);
   if(m->type!=FLAC__METADATA_TYPE_STREAMINFO) return;
   if(n.rate || m->length!=FLAC__STREAM_METADATA_STREAMINFO_LENGTH) {n.valid=false;return;}
   const auto& info=m->data.stream_info;
   n.total=info.total_samples;n.rate=info.sample_rate;n.channels=info.channels;n.bits=info.bits_per_sample;
   n.minBlock=info.min_blocksize;n.maxBlock=info.max_blocksize;
   if(!n.rate || n.rate>FLAC__MAX_SAMPLE_RATE || n.channels<1 || n.channels>2 ||
      n.bits<FLAC__MIN_BITS_PER_SAMPLE || n.bits>FLAC__MAX_BITS_PER_SAMPLE ||
      n.minBlock<FLAC__MIN_BLOCK_SIZE || n.maxBlock<n.minBlock || n.maxBlock>FLAC__MAX_BLOCK_SIZE) n.valid=false;
  }
  static void error(const FLAC__StreamDecoder*,FLAC__StreamDecoderErrorStatus,void* context) {static_cast<Source*>(context)->valid=false;}
  bool open(int fd) {
   if(!input.open(fd)) return false;
   decoder=FLAC__stream_decoder_new();
   if(!decoder || FLAC__stream_decoder_init_stream(decoder,read,input.seekable()?seek:nullptr,tell,length,eof,write,metadata,error,this)!=FLAC__STREAM_DECODER_INIT_STATUS_OK) return false;
   if(!FLAC__stream_decoder_process_single(decoder) || !valid || !rate) return false;
   if(!FLAC__stream_decoder_process_until_end_of_metadata(decoder) || !valid ||
      FLAC__stream_decoder_get_state(decoder)!=FLAC__STREAM_DECODER_SEARCH_FOR_FRAME_SYNC) return false;
   input.beginPlayback();
   return true;
  }
 };
 std::unique_ptr<Source> nextSource;
 std::unique_ptr<Source> activeSource;
 std::mutex producerCommands; // Decoder/control only. Never acquired by PCM consumers.
 std::atomic<bool> nextReady{false}, boundaryPending{false};
 std::atomic<uint64_t> boundary{0};
 uint64_t timelineOffset=0,hardwareOffset=0,hardwareOrigin=0;
 std::thread worker;
 ~DecoderCore() { close(); }
 static const char* name(State s) { static const char* names[]={"Idle","Prepared","Playing","Paused","Draining","Stopped","Error"};return (s>=Idle && s<=Error)?names[s]:"Unknown"; }
 static FLAC__StreamDecoderWriteStatus write(const FLAC__StreamDecoder*,const FLAC__Frame* f,const FLAC__int32* const data[],void* context) {
  auto& s=*static_cast<Source*>(context);
  auto& e=s.owner;
  const auto& h=f->header;
  // libFLAC trims the first frame on seek. Otherwise only the final block may be short.
  const bool shortBlock=!s.seekFragment && h.blocksize<s.minBlock;
  if(!s.valid || !s.rate || h.sample_rate!=s.rate || h.channels!=s.channels || h.bits_per_sample!=s.bits ||
     !h.blocksize || h.blocksize>s.maxBlock || s.shortBlock || h.number_type!=FLAC__FRAME_NUMBER_TYPE_SAMPLE_NUMBER ||
     h.number.sample_number!=s.nextFrame || (s.total && (shortBlock?s.nextFrame+h.blocksize!=s.total:s.nextFrame+h.blocksize>s.total))) {
   s.valid=false;return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
  }
  s.shortBlock=shortBlock;
  s.seekFragment=false;
  std::array<int32_t,512> scratch{};
  for(unsigned pos=0;pos<f->header.blocksize;) {
   if(e.producerGeneration!=s.token) return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
   unsigned frames=std::min<unsigned>({f->header.blocksize-pos,256,e.ring.freeSpace()/e.channels});
   if(!frames) { std::this_thread::sleep_for(std::chrono::milliseconds(1));continue; }
   for(unsigned i=0;i<frames;i++) for(unsigned c=0;c<e.channels;c++) scratch[i*e.channels+c]=alignPcm(data[c][pos+i],s.bits);
   e.ring.push(scratch.data(),frames*e.channels);pos+=frames;e.decoded.fetch_add(frames);
  }
  s.nextFrame+=h.blocksize;
  return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
 }
 // Bounded gate: a wedged realtime callback (device disconnect mid-callback)
 // must not spin the JNI control thread forever holding the control mutex.
 // Returns false on timeout; callers propagate OutputError.
 bool gate() {
  gated.store(true);
  const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(2);
  while(consumers.load()!=0) {
   if(std::chrono::steady_clock::now()>=deadline) return false;
   std::this_thread::sleep_for(std::chrono::microseconds(100));
  }
  return true;
 }
 void haltWorker() { ++producerGeneration;if(worker.joinable()) worker.join(); }
 void launch() {
  worker=std::thread([this,token=producerGeneration.load()] {
   setpriority(PRIO_PROCESS,0,-19);
   auto* source=activeSource.get();
   uint64_t expected=timelineOffset+total;
   while(token==producerGeneration && !failed.load()) {
    if(FLAC__stream_decoder_get_state(source->decoder)==FLAC__STREAM_DECODER_END_OF_STREAM) {
     std::lock_guard<std::mutex> command(producerCommands);
     if((expected && decoded.load()!=expected) || !source->nextFrame) {failed=true;break;}
     if(!nextReady.load(std::memory_order_acquire)) {eof=true;break;}
     // Both decoders were initialized off the realtime path. Only this producer writes the ring.
     source=nextSource.get();
     boundary.store(expected,std::memory_order_relaxed);expected+=nextSource->total;
     nextReady.store(false,std::memory_order_release);
     boundaryPending.store(true,std::memory_order_release);
     continue;
    }
    if(!FLAC__stream_decoder_process_single(source->decoder) || !source->valid ||
       FLAC__stream_decoder_get_state(source->decoder)==FLAC__STREAM_DECODER_ABORTED) {
     if(token==producerGeneration) failed=true;
     break;
    }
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
  nextReady=false;boundaryPending=false;nextSource.reset();activeSource.reset();
  state=Stopped;
 }
 bool open(int fd) {
  seekable=false;
  pcmMode=false;
  close();ring.resetQuiescent();submitted=0;decoded=0;starvation=0;base=generation=actual=total=0;timelineOffset=hardwareOffset=hardwareOrigin=0;rate=channels=bits=0;eof=false;failed=false;
  activeSource=std::make_unique<Source>(*this);
  if(!activeSource->open(fd)) {
   openError=activeSource->channels>2?"Unsupported FLAC channel layout (mono or stereo required)":"Invalid or unreadable FLAC metadata";
   close();failed=true;state=Error;return false;
  }
  rate=activeSource->rate;channels=activeSource->channels;bits=activeSource->bits;total=activeSource->total;seekable=activeSource->input.seekable();
  ring.sizeForStream(rate,channels,activeSource->maxBlock);
  state=Prepared;launch();prefill();
  if(failed.load()) {openError="Invalid or truncated FLAC audio";close();state=Error;return false;}
  openError="none";return true;
 }
 // Control-only. One pending next track; seek is rejected while committed to this boundary.
 // PCM ingress mode (streamed sources decoded outside libFLAC, e.g. AAC via
 // MediaCodec): same ring/DSP/output path, fed by writePcm() from a decode
 // thread instead of the FLAC producer thread. No source object is owned.
 bool openPcm(unsigned rate_, unsigned channels_, uint64_t total_) {
  if(!rate_ || channels_<1 || channels_>2) return false;
  close();ring.resetQuiescent();submitted=0;decoded=0;starvation=0;base=generation=actual=0;timelineOffset=hardwareOffset=hardwareOrigin=0;boundaryPending=false;nextReady=false;
  rate=rate_;channels=channels_;bits=16;total=total_;seekable=true;eof=false;failed=false;
  pcmMode=true;
  // Network-fed PCM needs more than the FLAC default half-second: a stalled
  // ranged read must not starve the output. Two seconds, capped by the ring.
  ring.sizeForStream(rate,channels,rate*2);
  state=Prepared;openError="none";return true;
 }
 // Control-only: waits until PCM mode has buffered [targetMs] (bounded), so
 // playback starts with margin instead of an almost empty ring.
 void prefillPcm(unsigned targetMs) {
  if(!rate || !channels) return;
  const auto target=std::min<uint32_t>(ring.capacitySamples(),
   static_cast<uint32_t>(static_cast<uint64_t>(rate)*channels*targetMs/1000));
  for(int i=0;i<750 && ring.available()<target && !failed.load() && !eof.load();i++)
   std::this_thread::sleep_for(std::chrono::milliseconds(2));
 }
 // Producer thread only. Blocks while the ring is full; returns -2 when the
 // generation token changed (seek/close) so a joining control thread never
 // waits on it, and -1 only when the stream itself failed. Callers must not
 // report -2 as a failure for the generation that replaced them.
 int writePcm(const int32_t* data,uint32_t frames) {
  const auto token=producerGeneration.load();
  uint32_t done=0;
  std::array<int32_t,512> scratch{};
  while(done<frames) {
   if(token!=producerGeneration.load()) return -2;
   if(failed.load()) return -1;
   uint32_t space=ring.freeSpace()/channels;
   if(!space) {std::this_thread::sleep_for(std::chrono::milliseconds(2));continue;}
   uint32_t n=std::min({frames-done,space,256u});
   for(uint32_t i=0;i<n*channels;i++) scratch[i]=data[done*channels+i];
   producers.fetch_add(1,std::memory_order_acq_rel);
   if(token!=producerGeneration.load()) {producers.fetch_sub(1,std::memory_order_release);return -2;}
   if(failed.load()) {producers.fetch_sub(1,std::memory_order_release);return -1;}
   ring.push(scratch.data(),n*channels);decoded.fetch_add(n);
   producers.fetch_sub(1,std::memory_order_release);
   done+=n;
  }
  return static_cast<int>(frames);
 }
 int pcmSeek(uint64_t target) {
  if(!gate()) return OutputError;
  ++producerGeneration;
  // A PCM producer may be mid-push; reset only after it has left the ring.
  // Bounded for the same reason as gate(): a producer wedged in a push must
  // not deadlock seek/close on the control thread.
  {
   const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(2);
   while(producers.load(std::memory_order_acquire)) {
    if(std::chrono::steady_clock::now()>=deadline) return OutputError;
    std::this_thread::yield();
   }
  }
  ring.resetQuiescent();eof=false;failed=false;
  if(total && target>total) target=total;
  generation++;base=actual=target;submitted=decoded=target;timelineOffset=0;hardwareOffset=0;hardwareOrigin=target;boundaryPending=false;
  state=Paused;return Ok;
 }
 void pcmEof() {eof=true;}
 void pcmFail() {failed=true;}
 int queueNext(int fd) {
  if(state==Error || state==Stopped || nextSource || eof.load() || failed.load() || !total) return InvalidState;
  auto n=std::make_unique<Source>(*this);
  if(!n->open(fd) || !n->total) return DecodeError;
  if(n->rate!=rate || n->channels!=channels || n->bits!=bits) return OutputError;
  std::lock_guard<std::mutex> command(producerCommands);
  if(eof.load() || failed.load()) return InvalidState;
  nextSource=std::move(n);nextReady.store(true,std::memory_order_release);return Ok;
 }
 bool cancelNext() {
  std::lock_guard<std::mutex> command(producerCommands);
  if(!nextSource) return true;
  if(!nextReady.load()) return false;
  nextReady=false;nextSource.reset();return true;
 }
 int pause() {
  if(state!=Playing && state!=Draining) return InvalidState;
  if(!gate()) return OutputError;
  state=Paused;return Ok;
 }
 int resume() {
  // A PCM seek already resumes when it was playing, so a controller's
  // follow-up resume must be a harmless no-op instead of InvalidState.
  if(state==Playing || state==Draining) return Ok;
  if((state!=Prepared && state!=Paused) || failed.load()) return InvalidState;
  state=eof.load()?Draining:Playing;gated=false;return Ok;
 }
 int canSeek() const {
  if(state==Idle || state==Stopped || state==Error || nextSource || failed) return InvalidState;
  // PCM ingress owns no FLAC Source, but it is seekable through pcmSeek().
  if(!activeSource) return pcmMode && seekable && total ? Ok : InvalidState;
  return seekable && total ? Ok : NonSeekable;
 }
 int seek(int64_t requested) {
  const int valid=canSeek();if(valid!=Ok) return valid;
  if(!activeSource) return InvalidState;
  const auto previous=state.load();if(!gate()) return OutputError;haltWorker();
  const auto target=clampSeek(requested,total);
  generation++;ring.resetQuiescent();eof=false;failed=false;timelineOffset=hardwareOffset=hardwareOrigin=0;hardwareOrigin=target;base=actual=target;submitted=target;decoded=target;
  auto* decoder=activeSource->decoder;
  ring.sizeForStream(rate,channels,activeSource->maxBlock);
  activeSource->nextFrame=target;activeSource->seekFragment=target!=0;activeSource->shortBlock=false;
  activeSource->token=producerGeneration.load();activeSource->input.beginSeek();
  // Cancellation may leave libFLAC ABORTED. flush preserves STREAMINFO and seek tables.
  if(!FLAC__stream_decoder_flush(decoder) || (target!=total && !FLAC__stream_decoder_seek_absolute(decoder,target)) || !activeSource->valid) {failed=true;state=Error;return DecodeError;}
  activeSource->input.beginPlayback();
  if(target==total) eof=true;else {launch();prefill();}
  if(failed.load()) {gate();haltWorker();state=Error;return DecodeError;}
  state=previous==Paused?Paused:Prepared; // Output owner resumes only after hardware baseline reset.
  return Ok;
 }
 // Realtime: no locks, allocation, JNI, I/O, sleeps or logging. Gate handshake is seq_cst.
 uint32_t readRingPcm(int32_t* destination,uint32_t frames) {
  consumers.fetch_add(1);
  if(gated.load() || failed.load()) {consumers.fetch_sub(1);return 0;}
  auto count=ring.pull(destination,frames*channels)/channels;
  submitted.fetch_add(count,std::memory_order_relaxed);
  if(count<frames && !eof.load()) starvation.fetch_add(1,std::memory_order_relaxed);
  consumers.fetch_sub(1);return count;
 }
 uint64_t submittedForTrack() const {const auto s=submitted.load();return s>timelineOffset?s-timelineOffset:0;}
 void updatePosition(uint64_t relative) {
  if(boundaryPending.load(std::memory_order_acquire) && submitted.load()>=boundary.load() && relative>=boundary.load()-hardwareOrigin) {
   timelineOffset=boundary.load();hardwareOffset=timelineOffset-hardwareOrigin;total=nextSource->total;
   base=0;generation++;boundaryPending=false;
   activeSource=std::move(nextSource);seekable=activeSource->input.seekable();
  }
  if(!total && eof.load()) total=decoded.load();
  actual=playbackPosition(base,relative>hardwareOffset?relative-hardwareOffset:0,submittedForTrack(),total);
 }
 void poll() {
  if(failed.load()) {gate();haltWorker();state=Error;}
  else if(state==Playing && eof.load()) state=Draining;
  if(!total && eof.load()) total=decoded.load();
  if(state==Draining && eof.load() && !boundaryPending && ring.available()==0 && actual==total) {gate();state=Stopped;}
 }
};
