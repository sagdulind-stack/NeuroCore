#include "neurocore/voice_synth.hpp"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstddef>

namespace neurocore {
namespace {
constexpr double kPi = 3.14159265358979323846;

double formantGain(double frequency, double center, double width) {
    const double z = (frequency - center) / width;
    return std::exp(-0.5 * z * z);
}
}

VoiceSynth::VoiceSynth(int sampleRate) : sampleRate_(sampleRate > 0 ? sampleRate : 16000) {}

std::vector<std::int16_t> VoiceSynth::generateOpenVowel(int durationMs) const { return generateOpenVowel(durationMs,1.0F,1.0F,0.0F); }

std::vector<std::int16_t> VoiceSynth::generateOpenVowel(int durationMs,float pitchScale,float formantScale,float breathiness) const {
    const int safeDuration = std::clamp(durationMs, 150, 1500);
    const std::size_t count = static_cast<std::size_t>(sampleRate_) *
        static_cast<std::size_t>(safeDuration) / 1000U;
    std::vector<double> signal(count, 0.0);
    if (count == 0) return {};

    // A simple three-formant vocal-tract approximation for an open "a"-like vowel.
    const float safePitch = std::clamp(pitchScale, 0.5F, 2.0F);
    const float safeFormant = std::clamp(formantScale, 0.75F, 1.25F);
    const float safeBreath = std::clamp(breathiness, 0.0F, 0.25F);
    const double f1 = 730.0 * safeFormant, f2 = 1090.0 * safeFormant, f3 = 2440.0 * safeFormant;
    constexpr double b1 = 110.0, b2 = 150.0, b3 = 220.0;
    constexpr int harmonics = 48;
    double peak = 0.0;

    for (std::size_t i = 0; i < count; ++i) {
        const double t = static_cast<double>(i) / sampleRate_;
        const double vibrato = 1.2 * std::sin(2.0 * kPi * 4.8 * t);
        const double f0 = std::clamp((128.0 + vibrato) * safePitch, 55.0, 320.0);
        const double phase = std::fmod(t * f0, 1.0);
        const double attack = std::min(1.0, t / 0.025);
        const double release = std::min(1.0, (static_cast<double>(count) / sampleRate_ - t) / 0.045);
        const double envelope = std::clamp(std::min(attack, release), 0.0, 1.0);

        double sample = 0.0;
        for (int h = 1; h <= harmonics; ++h) {
            const double frequency = f0 * h;
            if (frequency >= sampleRate_ * 0.48) break;
            const double spectral = 0.08 +
                1.35 * formantGain(frequency, f1, b1) +
                1.10 * formantGain(frequency, f2, b2) +
                0.72 * formantGain(frequency, f3, b3);
            sample += (std::sin(2.0 * kPi * h * phase) / h) * spectral;
        }
        // Deterministic noise source avoids platform-dependent RNG and tonal "breath".
        std::uint32_t noiseState = static_cast<std::uint32_t>(i) * 1664525U + 1013904223U;
        noiseState ^= noiseState >> 13U;
        const double breathNoise = (static_cast<double>(noiseState & 0xffffU) / 32767.5) - 1.0;
        signal[i] = (sample + breathNoise * safeBreath * 0.35) * envelope;
        peak = std::max(peak, std::abs(signal[i]));
    }

    const double scale = peak > 0.0 ? 0.82 / peak : 0.0;
    std::vector<std::int16_t> pcm(count);
    for (std::size_t i = 0; i < count; ++i) {
        const double value = std::clamp(signal[i] * scale, -1.0, 1.0);
        pcm[i] = static_cast<std::int16_t>(value * 32767.0);
    }
    return pcm;
}

std::vector<std::int16_t> VoiceSynth::generateLearnedSound(
    const std::array<float,24>& spectrum,float pitchHz,float pitchConfidence,float onset,
    int durationMs,float pitchScale) const {
    const int duration=std::clamp(durationMs,60,900);
    const std::size_t count=static_cast<std::size_t>(sampleRate_)*static_cast<std::size_t>(duration)/1000U;
    std::vector<std::int16_t> pcm(count);
    if(count==0)return pcm;
    std::array<double,24> bands{};
    double bandTotal=0.0;
    for(std::size_t i=0;i<bands.size();i++){
        bands[i]=std::isfinite(spectrum[i])?std::clamp(static_cast<double>(spectrum[i]),0.0,1.0):0.0;
        bandTotal+=bands[i];
    }
    if(bandTotal<1e-8)return pcm;
    const bool voiced=pitchConfidence>=0.35F&&pitchHz>=55.0F&&pitchHz<=500.0F;
    const double f0=voiced?std::clamp(static_cast<double>(pitchHz)*std::clamp(pitchScale,0.5F,2.0F),55.0,400.0):0.0;
    double peak=0.0;
    std::vector<double> signal(count,0.0);
    for(std::size_t i=0;i<count;i++){
        const double t=static_cast<double>(i)/sampleRate_;
        const double attack=std::min(1.0,t/(onset>0.5F?0.004:0.012));
        const double release=std::min(1.0,(static_cast<double>(count)/sampleRate_-t)/0.025);
        const double envelope=std::clamp(std::min(attack,release),0.0,1.0);
        std::uint32_t state=static_cast<std::uint32_t>(i)*747796405U+2891336453U;
        state^=state>>16U;state*=2246822519U;state^=state>>13U;
        const double noise=(static_cast<double>(state&0xffffU)/32767.5)-1.0;
        double sample=0.0;
        if(voiced){
            const double phase=2.0*kPi*f0*t;
            for(int harmonic=1;harmonic<=48;harmonic++){
                const double frequency=f0*harmonic;
                if(frequency>=sampleRate_*0.48)break;
                const std::size_t band=std::min<std::size_t>(23,static_cast<std::size_t>(frequency/(sampleRate_*0.5)*24.0));
                sample+=std::sin(phase*harmonic)*bands[band]/harmonic;
            }
            sample+=noise*0.025;
        }else{
            sample=noise*0.0;
            for(std::size_t band=0;band<24;band++){
                const double frequency=(static_cast<double>(band)+0.5)*(sampleRate_*0.5)/24.0;
                const double phaseOffset=static_cast<double>((band*7919U)%997U)/997.0;
                sample+=std::sin(2.0*kPi*frequency*t+phaseOffset*2.0*kPi)*bands[band];
            }
            sample+=noise*0.08;
        }
        signal[i]=sample*envelope;
        peak=std::max(peak,std::abs(signal[i]));
    }
    const double scale=peak>1e-9?0.8/peak:0.0;
    for(std::size_t i=0;i<count;i++)pcm[i]=static_cast<std::int16_t>(std::clamp(signal[i]*scale,-1.0,1.0)*32767.0);
    return pcm;
}

std::vector<std::int16_t> VoiceSynth::generateLearnedSequence(
    const std::vector<AcousticPattern>& frames,int frameDurationMs,float pitchScale) const {
    if(frames.empty()||frames.size()>64)return {};
    const int frameMs=std::clamp(frameDurationMs,18,80);
    constexpr std::size_t overlapMs=5;
    const std::size_t overlap=static_cast<std::size_t>(sampleRate_)*overlapMs/1000U;
    std::vector<std::int16_t> output;
    output.reserve(static_cast<std::size_t>(sampleRate_)*frames.size()*static_cast<std::size_t>(frameMs)/1000U);
    for(const auto& frame:frames){
        auto part=generateLearnedSound(frame.spectrum,frame.pitchHz,frame.pitchConfidence,
                                       frame.onset,frameMs,pitchScale);
        if(part.empty())continue;
        if(output.empty()){output=std::move(part);continue;}
        const std::size_t fade=std::min({overlap,output.size(),part.size()});
        const std::size_t start=output.size()-fade;
        for(std::size_t i=0;i<fade;i++){
            const double alpha=static_cast<double>(i+1)/static_cast<double>(fade+1);
            const double mixed=static_cast<double>(output[start+i])*(1.0-alpha)+
                               static_cast<double>(part[i])*alpha;
            output[start+i]=static_cast<std::int16_t>(std::clamp(mixed,-32768.0,32767.0));
        }
        output.insert(output.end(),part.begin()+static_cast<std::ptrdiff_t>(fade),part.end());
    }
    return output;
}

}
