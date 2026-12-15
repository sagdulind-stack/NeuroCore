#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <mutex>
#include <random>
#include <string>
#include <vector>

namespace {
constexpr int V=256, E=24, H=64, WINDOW=96;
struct Model {
 std::vector<float> emb, wx, wh, bh, wo, bo;
 std::uint64_t trained=0;
 bool ready=false;
 Model():emb(V*E),wx(H*E),wh(H*H),bh(H),wo(V*H),bo(V) {
  std::mt19937 rng(73191); std::uniform_real_distribution<float>d(-0.08f,0.08f);
  for(auto* a:{&emb,&wx,&wh,&wo}) for(auto&x:*a)x=d(rng);
 }
 bool load(const std::string&p){
  std::ifstream f(p,std::ios::binary); if(!f)return false;
  std::uint32_t magic=0; f.read((char*)&magic,4); if(magic!=0x4E434C4D)return false;
  f.read((char*)&trained,sizeof(trained));
  for(auto*a:{&emb,&wx,&wh,&bh,&wo,&bo}) f.read((char*)a->data(),(std::streamsize)(a->size()*sizeof(float)));
  ready=f.good(); return ready;
 }
 bool save(const std::string&p){
  std::ofstream f(p+".tmp",std::ios::binary|std::ios::trunc); if(!f)return false;
  std::uint32_t magic=0x4E434C4D; f.write((char*)&magic,4); f.write((char*)&trained,sizeof(trained));
  for(auto*a:{&emb,&wx,&wh,&bh,&wo,&bo}) f.write((char*)a->data(),(std::streamsize)(a->size()*sizeof(float)));
  f.flush(); if(!f.good())return false; f.close(); std::remove(p.c_str()); return std::rename((p+".tmp").c_str(),p.c_str())==0;
 }
 void train(const std::string&s,int epochs){
  if(s.size()<2)return;
  const int n=(int)std::min<std::size_t>(s.size(),180000);
  std::vector<int>x(n); for(int i=0;i<n;i++)x[i]=(unsigned char)s[i];
  const float lr=0.012f;
  for(int ep=0;ep<epochs;ep++){
   for(int start=0;start<n-1;start+=WINDOW){
    int len=std::min(WINDOW,n-1-start);
    std::vector<float> hs((len+1)*H,0), probs(len*V,0);
    for(int t=0;t<len;t++){
     const float* prev=&hs[t*H]; float* cur=&hs[(t+1)*H];
     int token=x[start+t];
     for(int j=0;j<H;j++){
      float z=bh[j]; const float* er=&emb[token*E];
      for(int k=0;k<E;k++)z+=wx[j*E+k]*er[k];
      for(int k=0;k<H;k++)z+=wh[j*H+k]*prev[k];
      cur[j]=std::tanh(z);
     }
     float mx=-1e30f; float* pr=&probs[t*V];
     for(int v=0;v<V;v++){float z=bo[v];for(int j=0;j<H;j++)z+=wo[v*H+j]*cur[j];pr[v]=z;mx=std::max(mx,z);}
     float sum=0;for(int v=0;v<V;v++){pr[v]=std::exp(std::max(-40.0f,pr[v]-mx));sum+=pr[v];}
     for(int v=0;v<V;v++)pr[v]/=sum;
    }
    std::vector<float> ge(emb.size(),0),gx(wx.size(),0),gh(wh.size(),0),gbh(H,0),gwo(wo.size(),0),gbo(V,0),dhNext(H,0);
    for(int t=len-1;t>=0;t--){
     float* pr=&probs[t*V]; int target=x[start+t+1]; float lossGrad[V];
     for(int v=0;v<V;v++){float g=pr[v]-(v==target?1.0f:0.0f);lossGrad[v]=g;gbo[v]+=g;for(int j=0;j<H;j++)gwo[v*H+j]+=g*hs[(t+1)*H+j];}
     float dh[H]; for(int j=0;j<H;j++){float g=dhNext[j];for(int v=0;v<V;v++)g+=wo[v*H+j]*lossGrad[v];float hval=hs[(t+1)*H+j];dh[j]=g*(1.0f-hval*hval);gbh[j]+=dh[j];}
     int token=x[start+t]; const float* prev=&hs[t*H]; const float* er=&emb[token*E];
     for(int j=0;j<H;j++){for(int k=0;k<E;k++){gx[j*E+k]+=dh[j]*er[k];ge[token*E+k]+=wx[j*E+k]*dh[j];}for(int k=0;k<H;k++)gh[j*H+k]+=dh[j]*prev[k];}
     for(int k=0;k<H;k++){float g=0;for(int j=0;j<H;j++)g+=wh[j*H+k]*dh[j];dhNext[k]=g;}
    }
    auto update=[&](std::vector<float>&w,const std::vector<float>&g){for(size_t i=0;i<w.size();i++)w[i]-=lr*std::clamp(g[i],-2.0f,2.0f);};
    update(emb,ge);update(wx,gx);update(wh,gh);update(bh,gbh);update(wo,gwo);update(bo,gbo);
    trained++;
   }
  }
  ready=true;
 }
 std::string generate(const std::string&prompt,int maxTokens){
  if(!ready||prompt.empty())return {};
  std::vector<float> state(H,0);
  for(unsigned char token:prompt){
   float next[H]; for(int j=0;j<H;j++){float z=bh[j];for(int k=0;k<E;k++)z+=wx[j*E+k]*emb[token*E+k];for(int k=0;k<H;k++)z+=wh[j*H+k]*state[k];next[j]=std::tanh(z);}std::copy(next,next+H,state.begin());
  }
  std::mt19937 rng((unsigned)trained+0xC0FFEE); std::string out;
  for(int t=0;t<maxTokens;t++){
   std::vector<std::pair<float,int>> ranked; ranked.reserve(V);
   for(int v=0;v<V;v++){
    float z=bo[v];for(int j=0;j<H;j++)z+=wo[v*H+j]*state[j];
    z/=0.82f;
    const size_t recentStart=out.size()>48?out.size()-48:0;
    if(std::find(out.begin()+recentStart,out.end(),(char)v)!=out.end())z-=0.75f;
    ranked.emplace_back(z,v);
   }
   std::partial_sort(ranked.begin(),ranked.begin()+24,ranked.end(),
       [](const auto&a,const auto&b){return a.first>b.first;});
   float mx=ranked.front().first,sum=0;
   float probabilities[24];
   for(int i=0;i<24;i++){probabilities[i]=std::exp(std::max(-40.0f,ranked[i].first-mx));sum+=probabilities[i];}
   std::uniform_real_distribution<float>d(0,sum);float pick=d(rng);int token=ranked[23].second;
   for(int i=0;i<24;i++){pick-=probabilities[i];if(pick<=0){token=ranked[i].second;break;}}
   if(token==0||token=='
'||token=='\r')break;out.push_back((char)token);
   float next[H];for(int j=0;j<H;j++){float z=bh[j];for(int k=0;k<E;k++)z+=wx[j*E+k]*emb[token*E+k];for(int k=0;k<H;k++)z+=wh[j*H+k]*state[k];next[j]=std::tanh(z);}std::copy(next,next+H,state.begin());
  }
  std::string valid;
  for(size_t i=0;i<out.size();){
   unsigned char b=(unsigned char)out[i]; size_t count=b<0x80?1:(b>=0xC2&&b<=0xDF?2:(b>=0xE0&&b<=0xEF?3:(b>=0xF0&&b<=0xF4?4:0)));
   if(count==0||i+count>out.size()){i++;continue;}
   bool ok=true; for(size_t j=1;j<count;j++)if(((unsigned char)out[i+j]&0xC0)!=0x80)ok=false;
   if(ok){valid.append(out,i,count);i+=count;}else i++;
  }
  return valid;
 }
};
std::mutex mutex; Model model; std::string loadedPath;
std::string str(JNIEnv*e,jstring s){if(!s)return{};const char*p=e->GetStringUTFChars(s,nullptr);if(!p)return{};std::string r(p);e->ReleaseStringUTFChars(s,p);return r;}
}
extern "C" JNIEXPORT jboolean JNICALL Java_org_neurocore_app_NeuroLanguageModelBridge_nativeTrain(JNIEnv*e,jobject,jstring path,jstring text,jint epochs){
 std::lock_guard<std::mutex>l(mutex);auto p=str(e,path);auto data=str(e,text);if(p.empty()||data.size()<2)return JNI_FALSE;
 if(loadedPath!=p){model=Model();model.load(p);loadedPath=p;}
 model.train(data,std::clamp((int)epochs,1,5));return model.save(p)?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jstring JNICALL Java_org_neurocore_app_NeuroLanguageModelBridge_nativeGenerate(JNIEnv*e,jobject,jstring path,jstring prompt,jint maxTokens){
 std::lock_guard<std::mutex>l(mutex);auto p=str(e,path);if(loadedPath!=p){model=Model();model.load(p);loadedPath=p;}
 auto result=model.generate(str(e,prompt),std::clamp((int)maxTokens,1,500));return e->NewStringUTF(result.c_str());
}
extern "C" JNIEXPORT jlong JNICALL Java_org_neurocore_app_NeuroLanguageModelBridge_nativeTrainedSteps(JNIEnv*e,jobject,jstring path){std::lock_guard<std::mutex>l(mutex);auto p=str(e,path);if(loadedPath!=p){model=Model();model.load(p);loadedPath=p;}return (jlong)model.trained;}
