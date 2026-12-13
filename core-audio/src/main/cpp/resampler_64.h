#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

// Only the blocking AudioTrack writer uses this filter. Phase is in exact output-rate units.
class Sinc64 {
 static constexpr int radius=64, phases=512;
 std::vector<double> coefficients;
 int32_t history[256][2]{};
 uint64_t consumed=0, position=0;
 unsigned inRate=0,outRate=0;
 uint32_t randState=42;
 static double i0(double x) {
  double sum=1,term=1;
  for(int i=1;i<=20;++i) {term*=x*x/(4*i*i);sum+=term;}
  return sum;
 }
 double uniform() {randState=1664525*randState+1013904223;return randState/4294967296.0;}
public:
 void reset() {consumed=position=0;}
 void configure(unsigned input,unsigned output) {
  inRate=input;outRate=output;reset();
  if(input==output) return;
  coefficients.resize(phases*2*radius);
  const double cutoff=0.94*std::min(1.,double(output)/input);
  for(int phase=0;phase<phases;++phase) {
   auto* row=&coefficients[phase*2*radius];double sum=0;
   for(int i=0;i<2*radius;i++) {
    double x=i-radius+1-double(phase)/phases;
    double t=3.141592653589793*cutoff*x;
    row[i]=(t==0?1:std::sin(t)/t)*i0(8.6*std::sqrt(std::max(0.,1-x*x/(radius*radius))));sum+=row[i];
   }
   for(int i=0;i<2*radius;i++) row[i]/=sum;
  }
 }
 bool enabled() const {return inRate!=outRate;}
 template<class Pull> int render(int32_t* dst,int frames,int channels,bool dither,Pull pull) {
  int made=0;
  while(made<frames) {
   uint64_t center=position/outRate;
   while(consumed<=center+radius) {
    auto count=pull(history[consumed%256]);
    if(count==0) return made;
    if(count<0) break;
    consumed++;
   }
   if(center>=consumed) return made?made:-1;
   auto* row=&coefficients[(position%outRate)*phases/outRate*2*radius];
   for(int ch=0;ch<channels;ch++) {
    double value=0;
    for(int i=0;i<radius*2;i++) {
     auto index=center+i+1-radius;
     if(index<consumed) value+=history[index%256][ch]*row[i];
    }
    if(dither) value=std::round(value/65536.+uniform()-uniform())*65536.;
    dst[made*channels+ch]=static_cast<int32_t>(std::clamp(std::round(value),-2147483648.,2147483647.));
   }
   position+=inRate;made++;
  }
  return made;
 }
};
