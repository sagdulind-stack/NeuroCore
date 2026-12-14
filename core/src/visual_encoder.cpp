#include "neurocore/visual_encoder.hpp"
#include <algorithm>
#include <cstdlib>
#include <array>
#include <cmath>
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
    double globalMean=0.0;
    for(std::size_t i=0;i<w*h;i++)globalMean+=p[i]/255.0;
    globalMean/=static_cast<double>(w*h);
    double variance=0.0;
    for(std::size_t i=0;i<w*h;i++){const double delta=p[i]/255.0-globalMean;variance+=delta*delta;}
    const double globalStd=std::max(0.035,std::sqrt(variance/static_cast<double>(w*h)));
    const auto normalize=[&](std::uint8_t pixel){
        const double z=(pixel/255.0-globalMean)/(6.0*globalStd)+0.5;
        return static_cast<float>(std::clamp(z,0.0,1.0));
    };
    for(std::size_t gy=0;gy<grid;gy++)for(std::size_t gx=0;gx<grid;gx++){
        double lum=0,gxSum=0,gySum=0;std::size_t count=0;
        const std::size_t x0=gx*w/grid,x1=std::max(x0+1,(gx+1)*w/grid);
        const std::size_t y0=gy*h/grid,y1=std::max(y0+1,(gy+1)*h/grid);
        for(std::size_t y=y0;y<std::min(h,y1);y++)for(std::size_t x=x0;x<std::min(w,x1);x++){
            const float v=normalize(p[y*w+x]);lum+=v;hist[std::min<std::size_t>(63,static_cast<std::size_t>(v*64))]+=1;
            const float left=normalize(p[y*w+(x?x-1:x)]),right=normalize(p[y*w+std::min(w-1,x+1)]);
            const float up=normalize(p[(y?y-1:y)*w+x]),down=normalize(p[std::min(h-1,y+1)*w+x]);
            gxSum+=std::abs(right-left);gySum+=std::abs(down-up);count++;
        }
        const std::size_t index=gy*grid+gx;const double denom=std::max<std::size_t>(1,count);
        d[index]=static_cast<float>(lum/denom);d[64+index]=static_cast<float>(gxSum/denom);d[128+index]=static_cast<float>(gySum/denom);
    }
    const double total=static_cast<double>(w)*h;for(std::size_t i=0;i<hist.size();i++)d[192+i]=static_cast<float>(hist[i]/total);
    return d;
}


std::vector<VisualRegion> VisualEncoder::detectAndTrackRegions(const std::uint8_t* p,std::size_t w,std::size_t h) {
    std::vector<VisualRegion> found;
    if(!p||w<8||h<8||w>(16U*1024U*1024U)/h){regions_.clear();return found;}
    const std::size_t area=w*h;
    double mean=0.0;for(std::size_t i=0;i<area;i++)mean+=p[i];mean/=static_cast<double>(area);
    double variance=0.0;for(std::size_t i=0;i<area;i++){const double delta=p[i]-mean;variance+=delta*delta;}
    const double globalStd=std::max(8.0,std::sqrt(variance/static_cast<double>(area)));
    std::vector<std::uint8_t> mask(area,0),visited(area,0);
    const double threshold=std::max(18.0, globalStd*0.42);
    for(std::size_t y=1;y+1<h;y++)for(std::size_t x=1;x+1<w;x++){
        const std::size_t i=y*w+x;
        const double contrast=std::abs(static_cast<double>(p[i])-mean);
        const int gx=static_cast<int>(p[i+1])-static_cast<int>(p[i-1]);
        const int gy=static_cast<int>(p[i+w])-static_cast<int>(p[i-w]);
        const double edge=std::sqrt(static_cast<double>(gx*gx+gy*gy));
        mask[i]=(contrast>threshold||edge>52.0)?1:0;
    }
    constexpr int dx[8]={-1,0,1,-1,1,-1,0,1};
    constexpr int dy[8]={-1,-1,-1,0,0,1,1,1};
    std::vector<std::size_t> queue;queue.reserve(area/8);
    for(std::size_t start=0;start<area;start++){
        if(!mask[start]||visited[start])continue;
        queue.clear();queue.push_back(start);visited[start]=1;
        std::size_t minX=w,minY=h,maxX=0,maxY=0;double lum=0,edgeSum=0;
        for(std::size_t q=0;q<queue.size();q++){
            const std::size_t i=queue[q],x=i%w,y=i/w;
            minX=std::min(minX,x);maxX=std::max(maxX,x);minY=std::min(minY,y);maxY=std::max(maxY,y);
            lum+=p[i];
            const int gx=static_cast<int>(p[std::min(w-1,x+1)+y*w])-static_cast<int>(p[(x?x-1:x)+y*w]);
            const int gy=static_cast<int>(p[x+std::min(h-1,y+1)*w])-static_cast<int>(p[x+(y?y-1:y)*w]);
            edgeSum+=std::sqrt(static_cast<double>(gx*gx+gy*gy));
            for(int k=0;k<8;k++){
                const int nx=static_cast<int>(x)+dx[k],ny=static_cast<int>(y)+dy[k];
                if(nx<0||ny<0||nx>=static_cast<int>(w)||ny>=static_cast<int>(h))continue;
                const std::size_t ni=static_cast<std::size_t>(ny)*w+static_cast<std::size_t>(nx);
                if(mask[ni]&&!visited[ni]){visited[ni]=1;queue.push_back(ni);}
            }
        }
        if(queue.size()<std::max<std::size_t>(6,area/1200))continue;
        VisualRegion r;
        r.centerX=(static_cast<float>(minX+maxX)*0.5F)/static_cast<float>(w);
        r.centerY=(static_cast<float>(minY+maxY)*0.5F)/static_cast<float>(h);
        r.width=static_cast<float>(maxX-minX+1)/static_cast<float>(w);
        r.height=static_cast<float>(maxY-minY+1)/static_cast<float>(h);
        r.areaFraction=static_cast<float>(queue.size())/static_cast<float>(area);
        r.meanLuminance=static_cast<float>(std::clamp(0.5+(lum/static_cast<double>(queue.size())-mean)/(6.0*globalStd),0.0,1.0));
        r.edgeStrength=static_cast<float>(std::clamp(edgeSum/(queue.size()*std::max(48.0,globalStd*3.0)),0.0,1.0));
        r.descriptor[0]=r.width;r.descriptor[1]=r.height;r.descriptor[2]=r.areaFraction;
        std::array<float,8> luminanceHistogram{},orientationHistogram{},occupancy{};
        double orientationTotal=0.0;
        const double boxW=std::max<std::size_t>(1,maxX-minX+1),boxH=std::max<std::size_t>(1,maxY-minY+1);
        for(const auto pixelIndex:queue){
            const std::size_t px=pixelIndex%w,py=pixelIndex/w;
            const float normalized=static_cast<float>(std::clamp(0.5+(static_cast<double>(p[pixelIndex])-mean)/(6.0*globalStd),0.0,1.0));
            const std::size_t lumBin=std::min<std::size_t>(7,static_cast<std::size_t>(normalized*8.0F));
            luminanceHistogram[lumBin]+=1.0F;
            const int gx=static_cast<int>(p[std::min(w-1,px+1)+py*w])-static_cast<int>(p[(px?px-1:px)+py*w]);
            const int gy=static_cast<int>(p[px+std::min(h-1,py+1)*w])-static_cast<int>(p[px+(py?py-1:py)*w]);
            const double magnitude=std::sqrt(static_cast<double>(gx*gx+gy*gy));
            double angle=std::atan2(static_cast<double>(gy),static_cast<double>(gx));
            if(angle<0)angle+=2.0*3.14159265358979323846;
            const std::size_t edgeBin=std::min<std::size_t>(7,static_cast<std::size_t>(angle/(2.0*3.14159265358979323846)*8.0));
            orientationHistogram[edgeBin]+=static_cast<float>(magnitude);orientationTotal+=magnitude;
            const std::size_t cellX=std::min<std::size_t>(3,static_cast<std::size_t>((px-minX)/boxW*4.0));
            const std::size_t cellY=std::min<std::size_t>(1,static_cast<std::size_t>((py-minY)/boxH*2.0));
            occupancy[cellY*4+cellX]+=1.0F;
        }
        const float regionPixels=static_cast<float>(queue.size());
        for(std::size_t bin=0;bin<8;bin++){
            r.descriptor[3+bin]=luminanceHistogram[bin]/regionPixels;
            r.descriptor[11+bin]=orientationTotal>0.0?static_cast<float>(orientationHistogram[bin]/orientationTotal):0.0F;
            r.descriptor[19+bin]=occupancy[bin]/regionPixels;
        }
        found.push_back(r);
    }
    std::sort(found.begin(),found.end(),[](const auto&a,const auto&b){return a.areaFraction>b.areaFraction;});
    if(found.size()>16)found.resize(16);
    std::vector<bool> used(regions_.size(),false);
    for(auto& region:found){
        float best=0.18F;std::size_t bestIndex=regions_.size();
        for(std::size_t i=0;i<regions_.size();i++)if(!used[i]){
            const float dx=region.centerX-regions_[i].centerX,dy=region.centerY-regions_[i].centerY;
            const float distance=std::sqrt(dx*dx+dy*dy);
            const float sizeDelta=std::abs(region.width-regions_[i].width)+std::abs(region.height-regions_[i].height);
            const float score=distance+sizeDelta*0.2F;
            if(score<best){best=score;bestIndex=i;}
        }
        if(bestIndex<regions_.size()){region.trackId=regions_[bestIndex].trackId;used[bestIndex]=true;}
        else region.trackId=nextTrackId_++;
    }
    regions_=found;
    return found;
}

void VisualEncoder::reset() noexcept { previousFrame_.clear(); previousWidth_=0; previousHeight_=0; regions_.clear(); nextTrackId_=1; }
}
