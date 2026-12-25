#include <jni.h>
#include "dsp_engine_64.h"
#include "decoder_core.h"
#include "usb_iso_out.h"
#include "usb_music_feed.h"
#include <oboe/Oboe.h>
#include <mutex>
#include <chrono>
#include <memory>
#include <sstream>
#include <cstring>

class OutputErrors final : public oboe::AudioStreamErrorCallback {
public:
 std::atomic<bool> disconnected{false};
 void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override { disconnected=true; }
};

class Engine : public oboe::AudioStreamDataCallback {
public:
 DecoderCore core;
 std::shared_ptr<oboe::AudioStream> stream;
 bool direct=false,shared=false,lowLatency=false;
 std::shared_ptr<OutputErrors> errors;
 int64_t hardwareBase=0;
 PlaybackHead32 directHead;
 uint8_t* destination=nullptr;size_t destinationCapacity=0;
 std::array<int32_t,8192> directScratch{};
 std::string lastError="none";
 std::unique_ptr<UsbIsoSink> usb;
 uint64_t usbBase=0;
 std::shared_ptr<sonora::uac::MusicFeed> music;
 std::atomic<int> usbGainDb{-35};
 void waitStable() {
  if(!stream) return;
  for(int i=0;i<100;i++) {
   auto state=stream->getState();
   if(state!=oboe::StreamState::Pausing && state!=oboe::StreamState::Flushing && state!=oboe::StreamState::Starting && state!=oboe::StreamState::Stopping) return;
   oboe::StreamState next;stream->waitForStateChange(state,&next,20'000'000);
  }
 }
 void close() {
  if(music) {music->retired=true;music.reset();}
  core.gate();
  stopUsb();
  if(stream) {stream->requestStop();stream->close();stream.reset();}
  core.close(); // Bound buffer remains owned until managed feeder joins before replacement.
 }
 void fail(const std::string& reason) {lastError=reason;close();core.state=DecoderCore::Error;}
 double gain=1;
 Dsp64 dsp;
 // Platform outputs retain their original source-rate-only render path.
 int render(uint8_t* dst,int frames) {
  const auto n=core.readRingPcm(directScratch.data(),frames);
  dsp.writeBlock(directScratch.data(),n*core.channels,core.channels,dst);
  return n;
 }
 std::atomic<uint32_t> longestUs{0},overBudget{0},callbacks{0};
 int width=4;
 unsigned outputRate=0;
 int requestedEncoding=0;
 bool open(int fd) {
  close();direct=true;shared=false;lowLatency=false;lastError="none";errors.reset();hardwareBase=0;directHead.reset();requestedEncoding=0;
  if(!core.open(fd)) {lastError=core.openError;return false;}
  outputRate=core.rate;return true;
 }
 bool openPcm(int rate_,int channels_,int64_t total_) {
  close();direct=true;shared=false;lowLatency=false;lastError="none";errors.reset();hardwareBase=0;directHead.reset();requestedEncoding=0;
  if(rate_<=0 || channels_<1 || channels_>2 || total_<0 || !core.openPcm(static_cast<unsigned>(rate_),static_cast<unsigned>(channels_),static_cast<uint64_t>(total_))) {lastError="Invalid PCM source format";return false;}
  outputRate=core.rate;return true;
 }
 int seekPcm(int64_t target) {
  const bool wasPlaying=core.state==DecoderCore::Playing || core.state==DecoderCore::Draining;
  if(wasPlaying && pause()!=0) return DecoderCore::OutputError;
  if(stream && stream->getState()!=oboe::StreamState::Open) {auto r=stream->requestFlush();waitStable();if(r!=oboe::Result::OK) {fail("PCM seek flush failed");return DecoderCore::OutputError;}}
  dsp.reset();const int result=core.pcmSeek(static_cast<uint64_t>(target<0?0:target));
  if(result) {fail("PCM seek failed");return result;}
  hardwareBase=stream?stream->getFramesRead():0;directHead.reset();
  usbBase=usb?usb->framesReaped.load():0;
  if(wasPlaying) return resume();
  return 0;
 }
 int startUsb(int fd,int endpoint,int bytesPerSample,int maxPacketSize,int interval,int feedbackEndpoint,int feedbackMaxPacketSize) {
  if(!core.rate || !core.channels) {lastError="No source open";return -1;}
  if(usb) {usb->stop();usb.reset();}
  auto sink=std::make_unique<UsbIsoSink>();
  if(!sink->open(fd,endpoint,core.rate,core.channels,bytesPerSample,maxPacketSize,interval,feedbackEndpoint,feedbackMaxPacketSize)) {
   lastError=sink->reason;return -1;
  }
  usb=std::move(sink);
  usbBase=usb->framesReaped.load();
  if(!usb->start([this](uint8_t* dst,uint32_t frames){return render(dst,static_cast<int>(frames));})) {
   lastError=usb->reason;usb.reset();return -1;
  }
  return 0;
 }
 int flushUsb() {
  if(!usb) {lastError="USB output is not running";return -1;}
  if(!usb->flush()) {lastError=usb->reason;return -1;}
  usbBase=usb->framesReaped.load();
  return 0;
 }
 void stopUsb() {
  if(!usb) return;
  usb->stop();
  usb.reset();
 }
 oboe::Result configure(int encoding,int rate,bool oboeOutput,bool forceShared,bool requestLowLatency,double level,bool dither) {
  if(!std::isfinite(level) || level<0) return oboe::Result::ErrorIllegalArgument;
  if(!canRenderRate(core.rate,rate)) return oboe::Result::ErrorInvalidRate;
  if(encoding!=2 && encoding!=4 && encoding!=21 && encoding!=22) return oboe::Result::ErrorInvalidFormat;
  if(stream) {
   // Closing the stream under a playing core makes the resume() that
   // follows (JNI configureOutput) fail with InvalidState. Park the core
   // first; the caller resumes it once the new stream is up.
   if(oboeOutput && (core.state==DecoderCore::Playing || core.state==DecoderCore::Draining)) core.pause();
   stream->close();stream.reset();
  }
  errors.reset();requestedEncoding=encoding;
  longestUs=0;overBudget=0;callbacks=0;
  direct=!oboeOutput;shared=forceShared;lowLatency=requestLowLatency && core.rate<=48000 && core.bits<24;
  outputRate=rate;directHead.reset();
  width=encoding==2?2:encoding==21?3:encoding==4?-4:4;
  gain=level;
  dsp.configure(core.bits,width,gain,dither,static_cast<uint32_t>(std::chrono::steady_clock::now().time_since_epoch().count()),rate);
  if(direct) return oboe::Result::OK;
  const auto format=encoding==2?oboe::AudioFormat::I16:encoding==21?oboe::AudioFormat::I24:encoding==4?oboe::AudioFormat::Float:oboe::AudioFormat::I32;

  errors=std::make_shared<OutputErrors>();
  const auto mode=shared?oboe::SharingMode::Shared:oboe::SharingMode::Exclusive;
   oboe::AudioStreamBuilder b;
   b.setAudioApi(oboe::AudioApi::AAudio)->setDirection(oboe::Direction::Output)
    ->setSharingMode(mode)->setPerformanceMode(lowLatency?oboe::PerformanceMode::LowLatency:oboe::PerformanceMode::None)
    ->setSampleRate(outputRate)->setChannelCount(core.channels)->setFormat(format)
    ->setBufferCapacityInFrames((outputRate*12+99)/100)
    ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None)
    ->setChannelConversionAllowed(false)->setFormatConversionAllowed(false)
    ->setUsage(oboe::Usage::Media)->setContentType(oboe::ContentType::Music)->setDataCallback(this)->setErrorCallback(errors);
  auto result=b.openStream(stream);
  if(result!=oboe::Result::OK) return result;
  if(stream->getSampleRate()!=rate) result=oboe::Result::ErrorInvalidRate;
  else if(stream->getChannelCount()!=static_cast<int>(core.channels) || stream->getFormat()!=format) result=oboe::Result::ErrorInvalidFormat;
  if(result!=oboe::Result::OK) {stream->close();stream.reset();return result;}
  // Music transport favors scheduling margin over interactive instrument latency.
  stream->setBufferSizeInFrames(stream->getBufferCapacityInFrames());
  hardwareBase=stream->getFramesRead();return oboe::Result::OK;
 }
 oboe::DataCallbackResult onAudioReady(oboe::AudioStream*,void* output,int32_t frames) override {
  const auto start=std::chrono::steady_clock::now();
  const auto budget=1000000000LL*frames/outputRate;
  auto* dst=static_cast<uint8_t*>(output);
  while(frames>0) {
   int block=std::min(frames,4096);
   const int ready=std::max(0,render(dst,block));
   std::memset(dst+ready*core.channels*std::abs(width),0,(block-ready)*core.channels*std::abs(width));
   dst+=block*core.channels*std::abs(width);frames-=block;
  }
  const auto elapsed=std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now()-start).count();
  const uint32_t us=elapsed/1000;
  if(us>longestUs.load(std::memory_order_relaxed)) longestUs.store(us,std::memory_order_relaxed);
  if(elapsed>budget) overBudget.fetch_add(1,std::memory_order_relaxed);
  callbacks.fetch_add(1,std::memory_order_relaxed);
  return oboe::DataCallbackResult::Continue; // Control poll performs EOF stop after hardware drain.
 }
 void position() {
  if(music) { core.updatePosition(music->head.load(std::memory_order_relaxed)); return; }
  if(stream) {
   const auto outputFrames=static_cast<uint64_t>(std::max<int64_t>(0,stream->getFramesRead()-hardwareBase));
   core.updatePosition((outputFrames*core.rate+outputRate-1)/outputRate);
  } else if(usb) {
   const auto reaped=usb->framesReaped.load(std::memory_order_relaxed);
   core.updatePosition(reaped>usbBase?reaped-usbBase:0);
  }
 }
 int pause() {
  position();int result=core.pause();if(result) return result;
  if(stream) {auto r=stream->requestPause();waitStable();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}position();}
  return 0;
 }
 int resume(bool opening=false) {
  const int result=core.resume();if(result) return result;
  if(stream) {
   auto r=stream->requestStart();
   if(r!=oboe::Result::OK) {
    if(opening) {core.pause();stream->close();stream.reset();return static_cast<int>(r);}
    fail(oboe::convertToText(r));return DecoderCore::OutputError;
   }
  }
  return 0;
 }
 int seek(int64_t target) {
  int result=core.canSeek();if(result) return result;
  const bool wasPlaying=core.state==DecoderCore::Playing || core.state==DecoderCore::Draining;
  if(wasPlaying && pause()!=0) return DecoderCore::OutputError;
  if(stream && stream->getState()!=oboe::StreamState::Open) {auto r=stream->requestFlush();waitStable();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}}
  dsp.reset();result=core.seek(target);
  if(result) {fail("FLAC seek failed");return result;}
  hardwareBase=stream?stream->getFramesRead():0;directHead.reset();
  usbBase=usb?usb->framesReaped.load():0;
  if(wasPlaying) return resume();
  return 0;
 }
 void poll() {
  position();core.poll();
  if(errors && errors->disconnected.load()) {fail("Output disconnected");return;}
  if(usb && usb->failed.load(std::memory_order_acquire)) {fail("USB isochronous output failed");return;}
  if(core.state==DecoderCore::Error && lastError=="none") {fail("FLAC decode error / truncated source");return;}
  if(core.state==DecoderCore::Stopped && stream) {stream->requestStop();stream->close();stream.reset();core.close();}
 }
 int readDirect(int frames,int bytes) {
  if(!direct || !destination || frames<=0 || frames>4096 || (bytes!=2 && bytes!=3 && bytes!=4 && bytes!=-4) || static_cast<uint64_t>(frames)*core.channels*std::abs(bytes)>destinationCapacity) return -2;
  if(bytes!=width) return -2;
  const int count=render(destination,frames);
  if(core.failed.load()) return -3;
  if(count<0) return -1;

  if(!count && !core.gated.load() && core.eof.load()) return core.failed.load()?-3:-1;
  return count;
 }
 int32_t xruns=-1;
 std::string report() {
  poll();std::ostringstream s;
  s<<"State: "<<DecoderCore::name(core.state)<<"\nSOURCE: FLAC "<<core.bits<<" bit / "<<core.rate<<" Hz / "<<core.channels<<" channels; frames="<<core.total;
  s<<"\nPOSITION: seekBaseFrame="<<core.base<<" ringSubmittedFrames="<<core.submittedForTrack()<<" actualPlaybackFrame="<<core.actual
   <<" positionMs="<<(core.rate?core.actual*1000/core.rate:0)<<" durationMs="<<(core.rate?core.total*1000/core.rate:0)<<" seekGeneration="<<core.generation;
  s<<"\nPCM: signed I32 left-aligned source rate (no sample-rate conversion)";
  if(requestedEncoding) s<<" TPDF="<<dsp.dithering()<<" gain="<<gain;
  s<<" ringSamples="<<core.ring.available()<<"/"<<core.ring.capacitySamples();
  if(!direct) s<<"\nAAudio callbacks="<<callbacks.load()<<" peakUs="<<longestUs.load()<<" overBudget="<<overBudget.load();
  if(music) {
   const int trim=usbGainDb.load();
   s<<"\nOUTPUT: Direct USB (UAC) "<<outputRate<<" Hz · SW ";
   if(trim==sonora::uac::kUsbMute) s<<"mute"; else s<<trim<<" dB";
  }
  else if(!requestedEncoding) s<<"\nOUTPUT: No open stream";
  else if(direct) s<<"\nOUTPUT: Direct PCM; Oboe unopened";
  else s<<"\nREQUEST: AAudio "<<(shared?"Shared":"Exclusive")<<" rate="<<outputRate<<" width="<<width<<" "<<(lowLatency?"LowLatency":"None");
  xruns=-1;
  if(stream) {auto count=stream->getXRunCount();if(count) xruns=count.value();}
  if(stream) s<<"\nACTUAL: sharing="<<oboe::convertToText(stream->getSharingMode())<<" rate="<<stream->getSampleRate()<<" format="<<oboe::convertToText(stream->getFormat())
   <<" performance="<<oboe::convertToText(stream->getPerformanceMode())<<" device="<<stream->getDeviceId()<<" state="<<oboe::convertToText(stream->getState())
   <<" xruns="<<xruns
   <<"\nHARDWARE (platform-reported, not physical): rate="<<stream->getHardwareSampleRate()<<" format="<<oboe::convertToText(stream->getHardwareFormat());
  s<<"\nError="<<lastError<<"\nRing starvation="<<core.starvation.load()<<" eof="<<core.eof.load()<<" decodeError="<<core.failed.load()<<" disconnected="<<(errors && errors->disconnected.load())
   <<" providerTimeouts="<<core.providerTimeouts.load();
  if(usb) s<<"\nUSB ISO: "<<(usb->highSpeed?"HighSpeed":"FullSpeed")<<" reapedFrames="<<usb->framesReaped.load()
   <<" errors="<<usb->errors.load()<<" shortPackets="<<usb->shortPackets.load()<<" base="<<usbBase;
  s<<"\nStream/position counters do not verify physical DAC timing or bit-perfect output.";return s.str();
 }
};
static Engine engine;
static std::mutex control;
#define JNI_FN(name) Java_com_sonora_core_audio_NativeEngine_##name
// The caller holds the shared USB lease and has already verified the active
// alt and GET_CUR. Reject any rate mismatch before touching the decoder or DSP.
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(usbMusicPrepare)(JNIEnv*, jobject, jlong id, jint endpoint,
    jboolean high, jint interval, jint capacity, jint rate, jint bytes, jint bits, jboolean bitPerfectRequested, jdouble gain, jint trimDb,
    jint feedbackEndpoint, jint feedbackBytes, jint feedbackInterval, jint feedbackRefresh) {
 using namespace sonora::uac;
 std::lock_guard<std::mutex> l(control);
 auto& c=engine.core;
 if (engine.music || engine.usb || engine.stream || !c.gated.load() || c.pcmMode ||
     (c.state!=DecoderCore::Prepared && c.state!=DecoderCore::Paused) ||
     c.rate<44100 || c.rate>192000 || c.channels<1 || c.channels>2 ||
     rate!=static_cast<int>(c.rate) || !std::isfinite(gain) || gain<0 ||
     endpoint<1 || endpoint>15 || id<=0) return false;
 auto format=PcmFormat::create(bytes,bits);
 const FeedbackPlan feedback{feedbackEndpoint,feedbackBytes,feedbackInterval,feedbackRefresh};
 if (!feedback.valid(high)) return false;
 auto plan=PacketPlan::create(high?PacketSpeed::High:PacketSpeed::Full,interval,capacity,rate,bytes,{rate},feedbackEndpoint!=0);
 if (!format || !plan || plan->packetsPerSecond<1000) return false;
 engine.usbGainDb=safeUsbTrim(trimDb);
 engine.gain=bitPerfectRequested ? 1.0 : gain;
 engine.dsp.configure(c.bits,bytes,engine.gain,false,1,rate);
 engine.music=std::make_shared<MusicFeed>(c,engine.dsp,*plan,*format,rate,endpoint,id,engine.usbGainDb,bitPerfectRequested);
 engine.music->feedback=feedback;
 engine.outputRate=rate;
 engine.requestedEncoding=bytes==2?2:bytes==3?21:22;
 return true;
}
extern "C" JNIEXPORT jint JNICALL JNI_FN(usbMusicRun)(JNIEnv*, jobject, jlong id, jint fd) {
 std::shared_ptr<sonora::uac::MusicFeed> feed;
 {std::lock_guard<std::mutex> l(control);feed=engine.music;}
 if (fd<0 || !feed || feed->id!=id) return -EINVAL;
 return sonora::uac::runMusic(fd,*feed);
}
extern "C" JNIEXPORT void JNICALL JNI_FN(usbMusicGain)(JNIEnv*, jobject, jint db) {
 engine.usbGainDb.store(sonora::uac::safeUsbTrim(db),std::memory_order_relaxed);
}
// Control-plane snapshot. The active lease owns the only producer/consumer pair.
extern "C" JNIEXPORT jlongArray JNICALL JNI_FN(usbMusicPosition)(JNIEnv* env, jobject, jlong id) {
 std::lock_guard<std::mutex> lock(control);
 if (!engine.music || engine.music->id!=id || engine.music->retired.load()) return nullptr;
 engine.position();
 const auto& c=engine.core;
 const auto decoded=c.decoded.load();
 const auto start=engine.music->origin;
 const jlong values[]={id,static_cast<jlong>(c.generation),static_cast<jlong>(decoded>start?decoded-start:0),
     static_cast<jlong>(c.actual),engine.music->lastPacketExact()?1:0};
 constexpr int count=sizeof(values)/sizeof(values[0]);
 auto out=env->NewLongArray(count);
 if(out) env->SetLongArrayRegion(out,0,count,values);
 return out;
}
extern "C" JNIEXPORT jint JNICALL JNI_FN(usbRestorePause)(JNIEnv*, jobject) {
 std::lock_guard<std::mutex> lock(control);
 if(engine.music || engine.stream || engine.usb || engine.core.pcmMode) return DecoderCore::InvalidState;
 return sonora::uac::restoreUsbPause(engine.core);
}
extern "C" JNIEXPORT void JNICALL JNI_FN(usbMusicFinish)(JNIEnv*, jobject, jlong id) {
 std::lock_guard<std::mutex> l(control);
 if (engine.music && engine.music->id==id) {
  engine.music->retired=true;
  engine.position();
  engine.music.reset();
  engine.requestedEncoding=0;
  engine.outputRate=engine.core.rate;
 }
}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(setEq)(JNIEnv* env,jobject,jint rate,jdoubleArray packet) {
 std::lock_guard<std::mutex> l(control);
 if(!packet || rate<=0 || static_cast<unsigned>(rate)!=engine.outputRate) return false;
 const auto n=env->GetArrayLength(packet);
 if(n>77) return false;
 double data[77];
 env->GetDoubleArrayRegion(packet,0,n,data);
 return !env->ExceptionCheck() && engine.dsp.equalize(rate,data,n);
}
extern "C" JNIEXPORT void JNICALL JNI_FN(compareEq)(JNIEnv*,jobject,jboolean held) {
 engine.dsp.compareDry(held);
}
// Reads the active DSP bank only (equalize writes the inactive one), so no
// control lock is needed; used for honest bit-perfect reporting.
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(dspProcessing)(JNIEnv*,jobject) {
 return engine.dsp.processing();
}
extern "C" JNIEXPORT jint JNICALL JNI_FN(configureOutput)(JNIEnv*,jobject,jint enc,jint rate,jboolean useOboe,jboolean shared,jboolean low,jdouble gain,jboolean dither) {
 std::lock_guard<std::mutex> l(control);
 const auto result=engine.configure(enc,rate,useOboe,shared,low,gain,dither);
 if(result!=oboe::Result::OK) return static_cast<int>(result);
 return useOboe?engine.resume(true):0;
}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(openDirect)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.open(fd);}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(openPcm)(JNIEnv*,jobject,jint rate,jint channels,jlong total) {std::lock_guard<std::mutex> l(control);return engine.openPcm(rate,channels,total);}
// Control thread only; touches ring counters (atomics), so it never needs the
// control mutex that a concurrent nativeSnapshot may hold.
extern "C" JNIEXPORT void JNICALL JNI_FN(prefillPcm)(JNIEnv*,jobject,jint targetMs) {engine.core.prefillPcm(static_cast<unsigned>(targetMs));}
extern "C" JNIEXPORT jint JNICALL JNI_FN(writePcm)(JNIEnv* env,jobject,jobject buffer) {
 // Producer thread (MediaCodec decode). No control lock: the ring and the
 // generation token are the synchronization, exactly like libFLAC's writer.
 if(!buffer) return -1;
 const auto address=env->GetDirectBufferAddress(buffer);
 const auto capacity=env->GetDirectBufferCapacity(buffer);
 if(!address || !engine.core.channels || capacity<0) return -1;
 const auto* samples=static_cast<const int16_t*>(address);
 const uint32_t frames=static_cast<uint32_t>(capacity/(2*engine.core.channels));
 std::array<int32_t,4096> scratch{};
 uint32_t done=0;
 while(done<frames) {
  const uint32_t n=std::min(frames-done,1024u);
  for(uint32_t i=0;i<n*engine.core.channels;i++) scratch[i]=alignPcm(samples[done*engine.core.channels+i],16);
  const int written=engine.core.writePcm(scratch.data(),n);
  if(written<0) return written;
  done+=n;
 }
 return static_cast<jint>(frames);
}
extern "C" JNIEXPORT jint JNICALL JNI_FN(writePcm24Packed)(JNIEnv* env,jobject,jobject buffer) {
 // Producer thread (DSD DoP injection). Accepts packed 24-bit little-endian frames
 // so the 8-bit 0x05/0xFA DoP marker and 16 DSD bits stay bit-exact.
 if(!buffer) return -1;
 const auto address=env->GetDirectBufferAddress(buffer);
 const auto capacity=env->GetDirectBufferCapacity(buffer);
 if(!address || !engine.core.channels || capacity<0) return -1;
 const auto* bytes=static_cast<const uint8_t*>(address);
 const uint32_t frames=static_cast<uint32_t>(capacity/(3*engine.core.channels));
 std::array<int32_t,4096> scratch{};
 uint32_t done=0;
 while(done<frames) {
  const uint32_t n=std::min(frames-done,1024u);
  for(uint32_t i=0;i<n*engine.core.channels;i++) {
   const size_t at=static_cast<size_t>(done*engine.core.channels+i)*3;
   const int32_t raw=static_cast<int32_t>(bytes[at]) | (static_cast<int32_t>(bytes[at+1])<<8) | (static_cast<int32_t>(static_cast<int8_t>(bytes[at+2]))<<16);
   scratch[i]=alignPcm(raw,24);
  }
  const int written=engine.core.writePcm(scratch.data(),n);
  if(written<0) return written;
  done+=n;
 }
 return static_cast<jint>(frames);
}
extern "C" JNIEXPORT void JNICALL JNI_FN(pcmEof)(JNIEnv*,jobject) {engine.core.pcmEof();}
extern "C" JNIEXPORT void JNICALL JNI_FN(pcmFail)(JNIEnv* env,jobject) {engine.core.pcmFail();}
extern "C" JNIEXPORT jint JNICALL JNI_FN(pcmSeek)(JNIEnv*,jobject,jlong target) {std::lock_guard<std::mutex> l(control);return engine.seekPcm(target);}
extern "C" JNIEXPORT void JNICALL JNI_FN(stop)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.close();}
extern "C" JNIEXPORT jstring JNICALL JNI_FN(report)(JNIEnv* env,jobject) {std::lock_guard<std::mutex> l(control);return env->NewStringUTF(engine.report().c_str());}
#define GETTER(name,type,expression) extern "C" JNIEXPORT type JNICALL JNI_FN(name)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.position();return (expression);}
GETTER(sourceRate,jint,engine.core.rate)
GETTER(sourceChannels,jint,engine.core.channels)
GETTER(sourceBits,jint,engine.core.bits)
extern "C" JNIEXPORT jlong JNICALL JNI_FN(nativeGetActualPlaybackFrame)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.position();return engine.core.actual;}
extern "C" JNIEXPORT jlong JNICALL JNI_FN(nativeGetRingSubmittedFrames)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.position();return engine.core.submittedForTrack();}
GETTER(nativeGetState,jint,engine.core.state.load())
GETTER(nativeGetTotalFrames,jlong,engine.core.total)
GETTER(nativeGetSampleRate,jint,engine.core.rate)
GETTER(nativeGetSeekGeneration,jlong,engine.core.generation)
GETTER(nativeGetSeekBaseFrame,jlong,engine.core.base)
GETTER(nativeGetPositionMs,jlong,engine.core.rate?engine.core.actual*1000/engine.core.rate:0)
GETTER(nativeGetDurationMs,jlong,engine.core.rate?engine.core.total*1000/engine.core.rate:0)
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativePause)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.pause();}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeResume)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.resume();}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeSeekToFrame)(JNIEnv*,jobject,jlong target) {std::lock_guard<std::mutex> l(control);return engine.seek(target);}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeCanSeek)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.core.canSeek();}
extern "C" JNIEXPORT void JNICALL JNI_FN(nativeUpdateDirectHead)(JNIEnv*,jobject,jlong head,jboolean reset) {
 std::lock_guard<std::mutex> l(control);
 if(reset) engine.directHead.reset(static_cast<uint32_t>(head));
  const auto frames=engine.directHead.update(static_cast<uint32_t>(head));
 if(engine.outputRate) engine.core.updatePosition((frames*engine.core.rate+engine.outputRate-1)/engine.outputRate);
}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(bindDirectBuffer)(JNIEnv* env,jobject,jobject buffer) {
 std::lock_guard<std::mutex> l(control);
 if(!buffer) {engine.destination=nullptr;engine.destinationCapacity=0;return false;}
 engine.destination=static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));auto size=env->GetDirectBufferCapacity(buffer);
 engine.destinationCapacity=size>0?size:0;return engine.destination && engine.destinationCapacity;
}
// The transition into JNI is allowed for the blocking feeder. Body uses no JNI API/locks.
extern "C" JNIEXPORT jint JNICALL JNI_FN(readDirectPcm)(JNIEnv*,jobject,jint frames,jint bytes) {return engine.readDirect(frames,bytes);}
// Isochronous USB output: the Kotlin side owns the UsbDeviceConnection and
// claims/selects the audio interface; the native feeder thread drives usbdevfs
// URBs at the exact source rate (no resampling).
extern "C" JNIEXPORT jint JNICALL JNI_FN(usbStart)(JNIEnv*,jobject,jint fd,jint endpoint,jint bytesPerSample,jint maxPacketSize,jint interval,jint feedbackEndpoint,jint feedbackMaxPacketSize) {
 std::lock_guard<std::mutex> l(control);
 return engine.startUsb(fd,endpoint,bytesPerSample,maxPacketSize,interval,feedbackEndpoint,feedbackMaxPacketSize);
}
extern "C" JNIEXPORT jint JNICALL JNI_FN(usbFlush)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.flushUsb();}
extern "C" JNIEXPORT void JNICALL JNI_FN(usbStop)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.stopUsb();}

extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeSetNextTrack)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.core.queueNext(fd);}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(nativeCancelNext)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.core.cancelNext();}

// One coherent control-path snapshot. All allocations/JNI calls stay outside PCM consumers.
extern "C" JNIEXPORT jobject JNICALL JNI_FN(nativeSnapshot)(JNIEnv* env,jobject) {
 std::lock_guard<std::mutex> l(control);
 const auto detail=engine.report(); // Poll lifecycle once, before capturing every field.
 auto& c=engine.core;
 auto* stream=engine.stream.get();
 const auto xrunCount=engine.xruns;
 const jlong values[]={
  c.state.load(),c.rate,c.bits,c.channels,static_cast<jlong>(c.total),
  static_cast<jlong>(c.actual),static_cast<jlong>(c.submittedForTrack()),
  static_cast<jlong>(c.rate?c.actual*1000/c.rate:0),static_cast<jlong>(c.rate?c.total*1000/c.rate:0),
  static_cast<jlong>(c.generation),stream?stream->getSampleRate():0,stream?stream->getChannelCount():0,
  stream?stream->getSessionId():0,stream?stream->getDeviceId():0,xrunCount,
  c.starvation.load(),c.failed.load()?1:0,stream?stream->getHardwareSampleRate():0,
  stream?stream->getHardwareChannelCount():0,c.canSeek()==DecoderCore::Ok?1:0,engine.shared?1:0,engine.direct?1:0,engine.lowLatency?1:0,
  engine.requestedEncoding?engine.outputRate:0,engine.requestedEncoding,
  c.ring.available(),c.ring.capacitySamples(),0,0,
  engine.requestedEncoding && engine.dsp.dithering()?1:0,engine.dsp.filterCount(),
  static_cast<jlong>(engine.dsp.headroomGain()*1000000),860,93
 };
 const char* strings[]={detail.c_str(),stream?oboe::convertToText(stream->getState()):"",
  stream?oboe::convertToText(stream->getFormat()):"",
  stream?oboe::convertToText(stream->getSharingMode()):"",
  stream?oboe::convertToText(stream->getPerformanceMode()):"",
  stream?oboe::convertToText(stream->getHardwareFormat()):""};
 auto numbers=env->NewLongArray(sizeof(values)/sizeof(values[0]));
 if(!numbers) return nullptr;
 env->SetLongArrayRegion(numbers,0,sizeof(values)/sizeof(values[0]),values);
 auto stringClass=env->FindClass("java/lang/String");
 if(!stringClass) return nullptr;
 auto texts=env->NewObjectArray(6,stringClass,nullptr);
 if(!texts) return nullptr;
 for(int i=0;i<6;i++) {auto value=env->NewStringUTF(strings[i]);if(!value) return nullptr;env->SetObjectArrayElement(texts,i,value);env->DeleteLocalRef(value);}
 auto type=env->FindClass("com/sonora/core/audio/NativeSnapshot");
 if(!type) return nullptr;
 auto constructor=env->GetMethodID(type,"<init>","([J[Ljava/lang/String;)V");
 return constructor?env->NewObject(type,constructor,numbers,texts):nullptr;
}
