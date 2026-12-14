#include "neurocore/voice_synth.hpp"
#include <algorithm>
#include <cmath>
#include <cstdint>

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
}
