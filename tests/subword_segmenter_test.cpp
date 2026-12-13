#include "neurocore/subword_segmenter.hpp"
#include <cassert>
#include <cmath>
#include <iostream>

int main() {
    neurocore::SubwordSegmenter segmenter(3, 12, 0.35F);
    neurocore::AcousticSegment out;
    neurocore::AcousticFeatureFrame vowel;
    vowel.bands[4] = 1.0F; vowel.bands[5] = 0.7F;
    vowel.pitchHz = 120.0F; vowel.pitchConfidence = 0.9F;
    for (int i = 0; i < 5; ++i) assert(!segmenter.push(vowel, out));

    neurocore::AcousticFeatureFrame fricative;
    fricative.bands[18] = 1.0F; fricative.bands[19] = 0.8F;
    fricative.onset = 0.8F;
    assert(segmenter.push(fricative, out));
    assert(out.frames.size() == 5);
    assert(out.boundaryStrength >= 0.35F);
    assert(segmenter.pendingFrames() == 1);

    assert(segmenter.flush(out));
    assert(out.frames.size() == 1);
    assert(!segmenter.flush(out));

    segmenter.reset();
    neurocore::AcousticFeatureFrame invalid;
    invalid.bands[0] = NAN; invalid.pitchHz = NAN; invalid.onset = INFINITY;
    assert(!segmenter.push(invalid, out));
    assert(segmenter.pendingFrames() == 1);
    assert(segmenter.push(fricative, out) == false);
    std::cout << "Unsupervised acoustic segmentation source test passed\n";
}
