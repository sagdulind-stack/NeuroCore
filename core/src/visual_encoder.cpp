#include "neurocore/visual_encoder.hpp"
#include <algorithm>
#include <cstdlib>\n#include <array>\n#include <cmath>
namespace neurocore {
std::vector<SensorySpike> VisualEncoder::processGrayFrame(const std::uint8_t* p, std::size_t w, std::size_t h) {
    std::vector<SensorySpike> out;
    if (!p || w < 3 || h < 3 || w > (16U*1024U*1024U)/h) return out;
    const std::size_t area=w*h, stride=std::max<std::size_t>(1,area/4096);
    const bool hasPrevious = previousFrame_.size()==area && previousWidth_==w && previousHeight_==h;
    for (std::size_t i=w+1; i+ w+1<area; i+=stride) {
        const int center=p[i];
        const int contrast=std::abs(center-static_cast<int>(p[i+1]))+std::abs(center-static_cast<int>(p[i+w]));
        const int motion=hasPrevious ? std::abs(center-static_cast<int>(previousFrame_[i])) : 0;
        const int response=std::max(contrast,motion);
        if (response>36) out.push_back({static_cast<ChannelId>((i/stride)%256),std::min(1.0F,response/255.0F)});
    }
    previousFrame_.assign(p,p+area);
    previousWidth_=w;
    previousHeight_=h;
    return out;
}

std::vector<float> VisualEncoder::describeGrayFrame(const std::uint8_t* p,std::size_t w,std::size_t h) const {
    if(!p||w<8||h<8||w>(16U*1024U*1024U)/h)return {};
    constexpr std::size_t grid=8;
    std::vector<float> d(256,0.0F);
    std::array<float,64> hist{};
    for(std::size_t gy=0;gy<grid;gy++)for(std::size_t gx=0;gx<grid;gx++){
        double lum=0,gxSum=0,gySum=0;std::size_t count=0;
        const std::size_t x0=gx*w/grid,x1=std::max(x0+1,(gx+1)*w/grid);
        const std::size_t y0=gy*h/grid,y1=std::max(y0+1,(gy+1)*h/grid);
        for(std::size_t y=y0;y<std::min(h,y1);y++)for(std::size_t x=x0;x<std::min(w,x1);x++){
            const float v=p[y*w+x]/255.0F;lum+=v;hist[std::min<std::size_t>(63,static_cast<std::size_t>(v*64))]+=1;
            const float left=p[y*w+(x?x-1:x)]/255.0F,right=p[y*w+std::min(w-1,x+1)]/255.0F;
            const float up=p[(y?y-1:y)*w+x]/255.0F,down=p[std::min(h-1,y+1)*w+x]/255.0F;
            gxSum+=std::abs(right-left);gySum+=std::abs(down-up);count++;
        }
        const std::size_t index=gy*grid+gx;const double denom=std::max<std::size_t>(1,count);
        d[index]=static_cast<float>(lum/denom);d[64+index]=static_cast<float>(gxSum/denom);d[128+index]=static_cast<float>(gySum/denom);
    }
    const double total=static_cast<double>(w)*h;for(std::size_t i=0;i<hist.size();i++)d[192+i]=static_cast<float>(hist[i]/total);
    return d;
}
\nvoid VisualEncoder::reset() noexcept { previousFrame_.clear(); previousWidth_=0; previousHeight_=0; }
}
