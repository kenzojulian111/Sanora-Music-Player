#include <jni.h>
#include "resampler_64.h"
#include "decoder_core.h"
#include <oboe/Oboe.h>
#include <mutex>
#include <sstream>
#include <cstring>

class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
 DecoderCore core;
 std::shared_ptr<oboe::AudioStream> stream;
 bool direct=false,shared=false,lowLatency=false;
 std::atomic<bool> disconnected{false};
 int64_t hardwareBase=0;
 PlaybackHead32 directHead;
 uint8_t* destination=nullptr;size_t destinationCapacity=0;
 std::array<int32_t,8192> directScratch{};
 std::string fallback="none",lastError="none";
 void waitStable() {
  if(!stream) return;
  for(int i=0;i<100;i++) {
   auto state=stream->getState();
   if(state!=oboe::StreamState::Pausing && state!=oboe::StreamState::Flushing && state!=oboe::StreamState::Starting && state!=oboe::StreamState::Stopping) return;
   oboe::StreamState next;stream->waitForStateChange(state,&next,20'000'000);
  }
 }
 void close() {
  core.gate();
  if(stream) {stream->requestStop();stream->close();stream.reset();}
  core.close(); // Bound buffer remains owned until managed feeder joins before replacement.
 }
 void fail(const std::string& reason) {lastError=reason;close();core.state=DecoderCore::Error;}
 Sinc64 sinc;
 double gain=1;
 int32_t scaled(int32_t s) const {
  return gain==1 ? s : static_cast<int32_t>(std::clamp(std::round(s*gain),-2147483648.,2147483647.));
 }
 int width=4;
 unsigned outputRate=0;
 bool open(int fd) {
  close();direct=true;shared=false;lowLatency=false;fallback=lastError="none";disconnected=false;hardwareBase=0;directHead.reset();
  if(!core.open(fd)) {lastError="Invalid/corrupt FLAC or unsupported source";return false;}
  outputRate=core.rate;sinc.configure(core.rate,core.rate);return true;
 }
 bool configure(int encoding,int rate,bool oboeOutput,bool forceShared,bool requestLowLatency) {
  if(stream) {stream->close();stream.reset();}
  direct=!oboeOutput;shared=forceShared;lowLatency=requestLowLatency && core.rate<=48000 && core.bits<24;
  outputRate=rate;sinc.configure(core.rate,rate);directHead.reset();
  if(direct) return true;
  const auto format=encoding==2?oboe::AudioFormat::I16:encoding==21?oboe::AudioFormat::I24:encoding==4?oboe::AudioFormat::Float:oboe::AudioFormat::I32;
  width=encoding==2?2:encoding==21?3:encoding==4?-4:4;
  auto attempt=[&](oboe::SharingMode mode) {
   oboe::AudioStreamBuilder b;
   b.setAudioApi(oboe::AudioApi::AAudio)->setDirection(oboe::Direction::Output)
    ->setSharingMode(mode)->setPerformanceMode(lowLatency?oboe::PerformanceMode::LowLatency:oboe::PerformanceMode::None)
    ->setSampleRate(outputRate)->setChannelCount(core.channels)->setFormat(format)
    ->setBufferCapacityInFrames((outputRate*12+99)/100)
    ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None)
    ->setChannelConversionAllowed(false)->setFormatConversionAllowed(false)
    ->setUsage(oboe::Usage::Media)->setContentType(oboe::ContentType::Music)->setDataCallback(this)->setErrorCallback(this);
   return b.openStream(stream);
  };
  auto result=attempt(shared?oboe::SharingMode::Shared:oboe::SharingMode::Exclusive);
  if(needsSharedRetry(shared,result==oboe::Result::OK)) {fallback=std::string("Exclusive failed: ")+oboe::convertToText(result);result=attempt(oboe::SharingMode::Shared);}
  if(result!=oboe::Result::OK) {fallback=oboe::convertToText(result);return false;}
  if(!shared && stream->getSharingMode()!=oboe::SharingMode::Exclusive) fallback="Shared returned for Exclusive request";
  if(stream->getSampleRate()!=static_cast<int>(outputRate) || stream->getChannelCount()!=static_cast<int>(core.channels) || stream->getFormat()!=format) {stream->close();stream.reset();return false;}
  // Music transport favors scheduling margin over interactive instrument latency.
  stream->setBufferSizeInFrames(stream->getBufferCapacityInFrames());
  hardwareBase=stream->getFramesRead();return true;
 }
 oboe::DataCallbackResult onAudioReady(oboe::AudioStream*,void* output,int32_t frames) override {
  auto* dst=static_cast<uint8_t*>(output);
  while(frames>0) {
   int block=std::min(frames,4096);
   const int n=sinc.enabled()?sinc.render(directScratch.data(),block,core.channels,false,[this](int32_t* frame) {
    if(core.readRingPcm(frame,1)) return 1;
    return core.eof.load()?-1:0;
   }):static_cast<int>(core.readRingPcm(directScratch.data(),block));
   const int ready=std::max(0,n);
   for(unsigned i=0;i<ready*core.channels;i++) packPcm(scaled(directScratch[i]),dst+i*std::abs(width),width);
   std::memset(dst+ready*core.channels*std::abs(width),0,(block-ready)*core.channels*std::abs(width));
   dst+=block*core.channels*std::abs(width);frames-=block;
  }
  return oboe::DataCallbackResult::Continue; // Control poll performs EOF stop after hardware drain.
 }
 void onErrorAfterClose(oboe::AudioStream*,oboe::Result) override {disconnected=true;}
 void position() {
  if(stream) {
   const auto outputFrames=static_cast<uint64_t>(std::max<int64_t>(0,stream->getFramesRead()-hardwareBase));
   core.updatePosition((outputFrames*core.rate+outputRate-1)/outputRate);
  }
 }
 int pause() {
  position();int result=core.pause();if(result) return result;
  if(stream) {auto r=stream->requestPause();waitStable();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}position();}
  return 0;
 }
 int resume() {
  const int result=core.resume();if(result) return result;
  if(stream) {auto r=stream->requestStart();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}}
  return 0;
 }
 int seek(int64_t target) {
  int result=core.canSeek();if(result) return result;
  const bool wasPlaying=core.state==DecoderCore::Playing || core.state==DecoderCore::Draining;
  if(wasPlaying && pause()!=0) return DecoderCore::OutputError;
  if(stream && stream->getState()!=oboe::StreamState::Open) {auto r=stream->requestFlush();waitStable();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}}
  sinc.reset();result=core.seek(target);
  if(result) {fail("FLAC seek failed");return result;}
  hardwareBase=stream?stream->getFramesRead():0;directHead.reset();
  if(wasPlaying) return resume();
  return 0;
 }
 void poll() {
  position();core.poll();
  if(disconnected.load()) {fail("Output disconnected");return;}
  if(core.state==DecoderCore::Error) {fail("FLAC decode error / truncated source");return;}
  if(core.state==DecoderCore::Stopped && stream) {stream->requestStop();stream->close();stream.reset();core.close();}
 }
 int readDirect(int frames,int bytes) {
  if(!direct || !destination || frames<=0 || frames>4096 || (bytes!=2 && bytes!=3 && bytes!=4 && bytes!=-4) || static_cast<uint64_t>(frames)*core.channels*std::abs(bytes)>destinationCapacity) return -2;
  int count=sinc.enabled()?sinc.render(directScratch.data(),frames,core.channels,bytes==2 && core.bits>16,[this](int32_t* frame) {
   if(core.readRingPcm(frame,1)) return 1;
   return core.eof.load()?-1:0;
  }):static_cast<int>(core.readRingPcm(directScratch.data(),frames));
  if(count<0) return -1;
  for(uint32_t i=0;i<count*core.channels;i++) packPcm(scaled(directScratch[i]),destination+i*std::abs(bytes),bytes);
  if(!count && !core.gated.load() && core.eof.load()) return core.failed.load()?-3:-1;
  return count;
 }
 std::string report() {
  poll();std::ostringstream s;
  s<<"State: "<<DecoderCore::name(core.state)<<"\nSOURCE: FLAC "<<core.bits<<" bit / "<<core.rate<<" Hz / "<<core.channels<<" channels; frames="<<core.total;
  s<<"\nPOSITION: seekBaseFrame="<<core.base<<" ringSubmittedFrames="<<core.submittedForTrack()<<" actualPlaybackFrame="<<core.actual
   <<" positionMs="<<(core.rate?core.actual*1000/core.rate:0)<<" durationMs="<<(core.rate?core.total*1000/core.rate:0)<<" seekGeneration="<<core.generation;
  s<<"\nPCM: signed I32 left-aligned "<<(sinc.enabled()?"Sinc64":"source rate");
  if(direct) s<<"\nOUTPUT: Direct PCM; Oboe unopened";
  else s<<"\nREQUEST: AAudio "<<(shared?"Shared":"Exclusive")<<" rate="<<core.rate<<" width="<<width<<" "<<(lowLatency?"LowLatency":"None");
  if(stream) s<<"\nACTUAL: sharing="<<oboe::convertToText(stream->getSharingMode())<<" rate="<<stream->getSampleRate()<<" format="<<oboe::convertToText(stream->getFormat())
   <<" performance="<<oboe::convertToText(stream->getPerformanceMode())<<" device="<<stream->getDeviceId()<<" state="<<oboe::convertToText(stream->getState())
   <<" xruns="<<(stream->getXRunCount()?stream->getXRunCount().value():-1)
   <<"\nHARDWARE (platform-reported, not physical): rate="<<stream->getHardwareSampleRate()<<" format="<<oboe::convertToText(stream->getHardwareFormat());
  s<<"\nFallback: "<<fallback<<"; error="<<lastError<<"\nRing starvation="<<core.starvation.load()<<" eof="<<core.eof.load()<<" decodeError="<<core.failed.load()<<" disconnected="<<disconnected.load()
   <<"\nStream/position counters do not verify physical DAC timing or bit-perfect output.";return s.str();
 }
};
static Engine engine;
static std::mutex control;
#define JNI_FN(name) Java_com_sonora_core_audio_NativeEngine_##name
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(configureOutput)(JNIEnv*,jobject,jint enc,jint rate,jboolean oboe,jboolean shared,jboolean low,jdouble gain) {std::lock_guard<std::mutex> l(control);engine.gain=gain;return engine.configure(enc,rate,oboe,shared,low);}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(openDirect)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.open(fd);}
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

extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeSetNextTrack)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.core.queueNext(fd);}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(nativeCancelNext)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.core.cancelNext();}

// One coherent control-path snapshot. All allocations/JNI calls stay outside PCM consumers.
extern "C" JNIEXPORT jobject JNICALL JNI_FN(nativeSnapshot)(JNIEnv* env,jobject) {
 std::lock_guard<std::mutex> l(control);
 const auto detail=engine.report(); // Poll lifecycle once, before capturing every field.
 auto& c=engine.core;
 auto* stream=engine.stream.get();
 int32_t xrunCount=-1;
 if(stream) {auto xruns=stream->getXRunCount();if(xruns) xrunCount=xruns.value();}
 const jlong values[]={
  c.state.load(),c.rate,c.bits,c.channels,static_cast<jlong>(c.total),
  static_cast<jlong>(c.actual),static_cast<jlong>(c.submittedForTrack()),
  static_cast<jlong>(c.rate?c.actual*1000/c.rate:0),static_cast<jlong>(c.rate?c.total*1000/c.rate:0),
  static_cast<jlong>(c.generation),stream?stream->getSampleRate():0,stream?stream->getChannelCount():0,
  stream?stream->getSessionId():0,stream?stream->getDeviceId():0,xrunCount,
  c.starvation.load(),c.failed.load()?1:0,stream?stream->getHardwareSampleRate():0,
  stream?stream->getHardwareChannelCount():0,c.canSeek()==DecoderCore::Ok?1:0,engine.shared?1:0,engine.direct?1:0,engine.lowLatency?1:0
 };
 const char* strings[]={detail.c_str(),engine.fallback.c_str(),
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
