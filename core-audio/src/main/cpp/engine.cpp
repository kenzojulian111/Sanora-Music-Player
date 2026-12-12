#include <jni.h>
#include "decoder_core.h"
#include <oboe/Oboe.h>
#include <mutex>
#include <sstream>
#include <cstring>

class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
 DecoderCore core;
 std::shared_ptr<oboe::AudioStream> stream;
 bool direct=false,shared=false;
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
 bool open(int fd,bool forceShared,bool useDirect=false) {
  close();direct=useDirect;shared=forceShared;fallback=lastError="none";disconnected=false;hardwareBase=0;directHead.reset();
  if(!core.open(fd)) {lastError="Invalid/corrupt FLAC or unsupported source";return false;}
  if(direct) return true; // Prepared: AudioTrack must be created before start.
  auto attempt=[&](oboe::SharingMode mode) {
   oboe::AudioStreamBuilder b;
   b.setAudioApi(oboe::AudioApi::AAudio)->setDirection(oboe::Direction::Output)
    ->setSharingMode(mode)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
    ->setSampleRate(core.rate)->setChannelCount(core.channels)->setFormat(oboe::AudioFormat::I32)
    ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None)
    ->setChannelConversionAllowed(false)->setFormatConversionAllowed(false)
    ->setUsage(oboe::Usage::Media)->setContentType(oboe::ContentType::Music)->setDataCallback(this)->setErrorCallback(this);
   return b.openStream(stream);
  };
  auto result=attempt(shared?oboe::SharingMode::Shared:oboe::SharingMode::Exclusive);
  if(needsSharedRetry(shared,result==oboe::Result::OK)) {fallback=std::string("Exclusive failed: ")+oboe::convertToText(result);result=attempt(oboe::SharingMode::Shared);}
  if(result!=oboe::Result::OK) {fail(oboe::convertToText(result));return false;}
  if(!shared && stream->getSharingMode()!=oboe::SharingMode::Exclusive) fallback="Shared returned for Exclusive request";
  if(stream->getSampleRate()!=static_cast<int>(core.rate) || stream->getChannelCount()!=static_cast<int>(core.channels) || stream->getFormat()!=oboe::AudioFormat::I32) {fail("Actual client differs from requested source PCM");return false;}
  hardwareBase=stream->getFramesRead();return true;
 }
 oboe::DataCallbackResult onAudioReady(oboe::AudioStream*,void* output,int32_t frames) override {
  const auto n=core.readRingPcm(static_cast<int32_t*>(output),frames);
  std::memset(static_cast<int32_t*>(output)+n*core.channels,0,(frames-n)*core.channels*sizeof(int32_t));
  return oboe::DataCallbackResult::Continue; // Control poll performs EOF stop after hardware drain.
 }
 void onErrorAfterClose(oboe::AudioStream*,oboe::Result) override {disconnected=true;}
 void position() {
  if(stream) core.updatePosition(static_cast<uint64_t>(std::max<int64_t>(0,stream->getFramesRead()-hardwareBase)));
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
  if(stream) {auto r=stream->requestFlush();waitStable();if(r!=oboe::Result::OK) {fail(oboe::convertToText(r));return DecoderCore::OutputError;}}
  result=core.seek(target);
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
  if(!direct || !destination || frames<=0 || frames>4096 || (bytes!=3 && bytes!=4) || static_cast<uint64_t>(frames)*core.channels*bytes>destinationCapacity) return -2;
  const auto count=core.readRingPcm(directScratch.data(),frames);
  for(uint32_t i=0;i<count*core.channels;i++) packPcm(directScratch[i],destination+i*bytes,bytes);
  if(!count && !core.gated.load() && core.eof.load()) return core.failed.load()?-3:-1;
  return count;
 }
 std::string report() {
  poll();std::ostringstream s;
  s<<"State: "<<DecoderCore::name(core.state)<<"\nSOURCE: FLAC "<<core.bits<<" bit / "<<core.rate<<" Hz / "<<core.channels<<" channels; frames="<<core.total;
  s<<"\nPOSITION: seekBaseFrame="<<core.base<<" ringSubmittedFrames="<<core.submittedForTrack()<<" actualPlaybackFrame="<<core.actual
   <<" positionMs="<<(core.rate?core.actual*1000/core.rate:0)<<" durationMs="<<(core.rate?core.total*1000/core.rate:0)<<" seekGeneration="<<core.generation;
  s<<"\nPCM: signed I32 left-aligned unity gain; no DSP/app SRC";
  if(direct) s<<"\nOUTPUT: Direct PCM; Oboe unopened";
  else s<<"\nREQUEST: AAudio "<<(shared?"Shared":"Exclusive")<<" rate="<<core.rate<<" I32 LowLatency";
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
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(open)(JNIEnv*,jobject,jint fd,jboolean shared) {std::lock_guard<std::mutex> l(control);return engine.open(fd,shared);}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(openDirect)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.open(fd,false,true);}
extern "C" JNIEXPORT void JNICALL JNI_FN(stop)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.close();}
extern "C" JNIEXPORT jstring JNICALL JNI_FN(report)(JNIEnv* env,jobject) {std::lock_guard<std::mutex> l(control);return env->NewStringUTF(engine.report().c_str());}
#define GETTER(name,type,expression) extern "C" JNIEXPORT type JNICALL JNI_FN(name)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);engine.position();return (expression);}
GETTER(sourceRate,jint,engine.core.rate)
GETTER(sourceChannels,jint,engine.core.channels)
GETTER(sourceBits,jint,engine.core.bits)
GETTER(nativeGetState,jint,engine.core.state.load())
GETTER(nativeGetTotalFrames,jlong,engine.core.total)
GETTER(nativeGetSampleRate,jint,engine.core.rate)
GETTER(nativeGetRingSubmittedFrames,jlong,engine.core.submittedForTrack())
GETTER(nativeGetSeekGeneration,jlong,engine.core.generation)
GETTER(nativeGetSeekBaseFrame,jlong,engine.core.base)
GETTER(nativeGetActualPlaybackFrame,jlong,engine.core.actual)
GETTER(nativeGetPositionMs,jlong,engine.core.rate?engine.core.actual*1000/engine.core.rate:0)
GETTER(nativeGetDurationMs,jlong,engine.core.rate?engine.core.total*1000/engine.core.rate:0)
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativePause)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.pause();}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeResume)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.resume();}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeSeekToFrame)(JNIEnv*,jobject,jlong target) {std::lock_guard<std::mutex> l(control);return engine.seek(target);}
extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeCanSeek)(JNIEnv*,jobject) {std::lock_guard<std::mutex> l(control);return engine.core.canSeek();}
extern "C" JNIEXPORT void JNICALL JNI_FN(nativeUpdateDirectHead)(JNIEnv*,jobject,jlong head,jboolean reset) {
 std::lock_guard<std::mutex> l(control);
 if(reset) engine.directHead.reset(static_cast<uint32_t>(head));
 engine.core.updatePosition(engine.directHead.update(static_cast<uint32_t>(head)));
}
extern "C" JNIEXPORT jboolean JNICALL JNI_FN(bindDirectBuffer)(JNIEnv* env,jobject,jobject buffer) {
 std::lock_guard<std::mutex> l(control);
 engine.destination=static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));auto size=env->GetDirectBufferCapacity(buffer);
 engine.destinationCapacity=size>0?size:0;return engine.destination && engine.destinationCapacity;
}
// The transition into JNI is allowed for the blocking feeder. Body uses no JNI API/locks.
extern "C" JNIEXPORT jint JNICALL JNI_FN(readDirectPcm)(JNIEnv*,jobject,jint frames,jint bytes) {return engine.readDirect(frames,bytes);}

extern "C" JNIEXPORT jint JNICALL JNI_FN(nativeSetNextTrack)(JNIEnv*,jobject,jint fd) {std::lock_guard<std::mutex> l(control);return engine.core.queueNext(fd);}
