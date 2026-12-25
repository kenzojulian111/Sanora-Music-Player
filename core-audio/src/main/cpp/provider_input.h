#pragma once
#include <algorithm>
#include <array>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <poll.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>

// A seekable SAF descriptor can block even after poll reports readiness. Only the
// reader owns the duplicate and touches this buffer. It never holds a decoder pointer.
class ProviderInput {
 using Clock=std::chrono::steady_clock;
 static constexpr auto shutdown=std::chrono::milliseconds(100);
 static constexpr auto timeout=std::chrono::seconds(2);
 // Bound resources if several independent providers never return from kernel I/O.
 inline static std::atomic<unsigned> readers{0};
 struct Exchange {
  std::mutex mutex;
  std::condition_variable changed;
  std::array<unsigned char,16384> bytes;
  size_t requested=0;
  off_t offset=0;
  ssize_t count=0;
  bool ready=false,finished=false,seekable=false;
  std::atomic<bool> stop{false};
  off_t length=-1;

  void serve(int fd) {
   struct stat info{};
   const bool randomAccess=::lseek(fd,0,SEEK_CUR)>=0;
   const auto size=randomAccess && ::fstat(fd,&info)==0?info.st_size:-1;
   std::unique_lock<std::mutex> lock(mutex);
   seekable=randomAccess;length=size;ready=true;changed.notify_one();
   while(true) {
    changed.wait(lock,[&]{return stop || requested;});
    if(stop) break;
    lock.unlock();
    ssize_t result=-1;
    while(!stop) {
     if(!randomAccess) {
      pollfd pollFd{fd,POLLIN,0};
      const int status=::poll(&pollFd,1,20);
      if(status==0 || (status<0 && errno==EINTR)) continue;
      if(status<0) break;
     }
     result=randomAccess?::pread(fd,bytes.data(),requested,offset) : ::read(fd,bytes.data(),requested);
     if(result>=0 || errno!=EINTR) break;
    }
    lock.lock();
    count=result;requested=0;changed.notify_one();
   }
   lock.unlock();
   ::close(fd);
   --readers;
   lock.lock();finished=true;changed.notify_one();
  }
 };
 std::shared_ptr<Exchange> io=std::make_shared<Exchange>();
 std::thread reader;
 std::atomic<uint32_t>& timeouts;
 bool timedOut=false;
 void abandon() {
  if(!timedOut) {timedOut=true;++timeouts;}
  io->stop=true;io->changed.notify_one();
 }
public:
 explicit ProviderInput(std::atomic<uint32_t>& counter):timeouts(counter) {}
 ~ProviderInput() {
  if(!reader.joinable()) return;
  std::unique_lock<std::mutex> lock(io->mutex);
  io->stop=true;io->changed.notify_one();
  if(!io->changed.wait_for(lock,shutdown,[&]{return io->finished;})) {
   abandon();reader.detach();return;
  }
  lock.unlock();reader.join();
 }
 bool open(int fd) {
  if(readers.fetch_add(1)>=8) {--readers;return false;}
  const int copy=::dup(fd);
  if(copy<0) {--readers;return false;}
  try { reader=std::thread([state=io,copy]{state->serve(copy);}); }
  catch(const std::system_error&) {::close(copy);--readers;return false;}
  std::unique_lock<std::mutex> lock(io->mutex);
  if(!io->changed.wait_for(lock,timeout,[&]{return io->ready;})) {abandon();return false;}
  return true;
 }
 bool seekable() const {return io->seekable;}
 off_t length() const {return io->length;}
 off_t position=0;
 Clock::time_point deadline=Clock::now()+timeout;
 void beginSeek() {deadline=Clock::now()+timeout;io->stop=false;timedOut=false;}
 void beginPlayback() {deadline=Clock::time_point::max();}
 ssize_t read(unsigned char* data,size_t length,const std::atomic<uint64_t>& current,uint64_t token) {
  std::unique_lock<std::mutex> lock(io->mutex);
  if(io->stop || current!=token || !length) return -1;
  const auto end=std::min(deadline,Clock::now()+timeout);
  if(Clock::now()>=end) {abandon();return -1;}
  io->offset=position;io->requested=std::min(length,io->bytes.size());io->changed.notify_one();
  while(io->requested) {
   if(current!=token) {
    // A fast read may still finish in time for an in-place seek. Discard its bytes.
    if(!io->changed.wait_for(lock,shutdown,[&]{return !io->requested;})) abandon();
    return -1;
   }
   if(Clock::now()>=end) {abandon();return -1;}
   io->changed.wait_for(lock,std::chrono::milliseconds(10));
  }
  if(current!=token) return -1;
  if(io->count>0) {std::memcpy(data,io->bytes.data(),io->count);position+=io->count;}
  return io->count;
 }
};
