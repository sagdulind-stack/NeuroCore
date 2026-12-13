#include "neurocore/visual_encoder.hpp"
#include <algorithm>
#include <cstdlib>
namespace neurocore {
std::vector<SensorySpike> VisualEncoder::processGrayFrame(const std::uint8_t* p, std::size_t w, std::size_t h) {
    std::vector<SensorySpike> out;
    if (!p || w < 3 || h < 3 || w*h > 16U*1024U*1024U) return out;
    const std::size_t area=w*h, stride=std::max<std::size_t>(1,area/4096);
    for (std::size_t i=w+1; i+ w+1<area; i+=stride) {
        const int center=p[i];
        const int contrast=std::abs(center-static_cast<int>(p[i+1]))+std::abs(center-static_cast<int>(p[i+w]));
        const int motion=previousFrame_.size()==area ? std::abs(center-static_cast<int>(previousFrame_[i])) : 0;
        const int response=std::max(contrast,motion);
        if (response>36) out.push_back({static_cast<ChannelId>((i/stride)%256),std::min(1.0F,response/255.0F)});
    }
    previousFrame_.assign(p,p+area);
    return out;
}
void VisualEncoder::reset() noexcept { previousFrame_.clear(); }
}
