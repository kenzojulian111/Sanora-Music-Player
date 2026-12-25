#pragma once
#include "pcm_packer.h"
#include <algorithm>
#include <cmath>
#include <array>
#include <atomic>

// Signed I32 stays integer until gain, filtering, or final dither actually requires DSP.
class Dsp64 {
    struct Peak {
        double b0,b1,b2,a1,a2;
        double z1[2]{},z2[2]{};
        double apply(double x, int ch) {
            const double y=b0*x+z1[ch];
            z1[ch]=b1*x-a1*y+z2[ch];
            z2[ch]=b2*x-a2*y;
            return y;
        }

    };
    struct Bank {
        std::array<Peak,15> filters{};
        int count=0;
        double preamp=1, dry=1;
        double process(double x,int ch,double bypass) {
            double wet=x;
            for(int i=0;i<count;++i) wet=filters[i].apply(wet,ch);
            return wet*preamp*(1-bypass)+x*dry*bypass;
        }
    } banks[2];
    // A single producer owns the inactive bank until the consumer finishes the fade.
    std::atomic<bool> pending{false}, bypass{false};
    std::atomic<int> active{0};
    double step=.001, mix=0, compare=0;
    double gain = 1;
    uint32_t seed = 1;
    int width = 4;
    bool noise = false;
    double uniform() {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        return seed * 0x1p-32;
    }
public:
    void reset() {
        for(auto& b:banks) for(auto& f:b.filters) for(int ch=0;ch<2;++ch) f.z1[ch]=f.z2[ch]=0;
    }
    int filterCount() const { return banks[active.load()].count; }
    double headroomGain() const { return banks[active.load()].preamp; }
    void compareDry(bool held) { bypass=held; }
    bool equalize(unsigned rate,const double* data,int n) {
        if(pending.load() || !rate || !data || n<2 || n>77 || (n-2)%5) return false;
        for(int i=0;i<n;++i) if(!std::isfinite(data[i])) return false;
        if(data[0]<=0 || data[0]>1 || data[1]<0 || data[1]>1) return false;
        Bank next;
        next.preamp=data[0];next.dry=data[1];
        for(int i=2;i<n;i+=5) {
            if(std::abs(data[i+4])>=1 || std::abs(data[i+3])>=1+data[i+4]) return false;
            next.filters[next.count++]={data[i],data[i+1],data[i+2],data[i+3],data[i+4]};
        }
        banks[1-active.load()]=next;
        pending=true;
        return true;
    }
    void configure(unsigned bits, int bytes, double replayGain, bool enableDither, uint32_t randomSeed, unsigned rate=48000) {
        step=1./(.025*rate);
        pending=false; active=0; bypass=false; compare=mix=0;
        banks[0]=banks[1]=Bank{};
        width = bytes;
        gain = replayGain;
        noise = enableDither && width > 0 && bits > unsigned(width * 8);
        seed = randomSeed ? randomSeed : 1;
    }
    bool dithering() const { return noise; }
    bool processing() const {
        const auto& b=banks[active.load()];
        // dry/bypass change the output mix, so the integer fast path must not
        // be taken just because the filters are flat.
        return pending.load() || b.count || b.preamp!=1 || b.dry!=1 || gain!=1 || noise || bypass.load();
    }
    double processSample(double value, int ch) {
        value *= gain;
        if(!ch) {
            compare=std::clamp(compare+(bypass.load()?step:-step),0.,1.);
            if(pending.load()) {
                if(mix>=1) { active=1-active.load(); mix=0; pending=false; }
                else mix=std::min(1.,mix+step);
            }
        }
        const int i=active.load();
        const double a=banks[i].process(value,ch,compare);
        return mix>0 ? a*(1-mix)+banks[1-i].process(value,ch,compare)*mix : a;
    }
    void write(double value, uint8_t* dst, int ch) {
        value=processSample(value,ch);
        if (width == -4) {
            const float f = static_cast<float>(std::clamp(value, -1., 1.));
            std::memcpy(dst, &f, sizeof(f));
            return;
        }
        const double scale = double(1u << (width * 8 - 1));
        double units = value * scale;
        if (noise) {
            const double first = uniform();
            units += first - uniform();
        }
        const auto rounded = std::round(units);
        // Extreme EQ/gain can produce NaN/Inf; casting that to int is UB, so
        // fall back to silence instead.
        const auto sample = static_cast<int32_t>(std::isfinite(rounded) ? std::clamp(rounded, -scale, scale - 1) : 0.0);
        packPcm(alignPcm(sample, width * 8), dst, width);
    }
    void writeBlock(const int32_t* pcm, int samples, int channels, uint8_t* dst) {
        const int step = std::abs(width);
        if (!processing()) {
            for (int i=0; i<samples; ++i) packPcm(pcm[i], dst+i*step, width);
            return;
        }
        for (int i=0; i<samples; ++i) write(pcm[i] * 0x1p-31, dst+i*step, i%channels);
    }
};
