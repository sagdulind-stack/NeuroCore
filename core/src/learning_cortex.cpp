#include "neurocore/learning_cortex.hpp"
#include <algorithm>
#include <cmath>
#include <cctype>
#include <cstring>
#include <fstream>
#include <limits>
#include <type_traits>
#include <unordered_set>
#include <unordered_map>
#include <utility>

namespace neurocore {
namespace {
template<class T> void put(std::ostream& o,const T& v){o.write(reinterpret_cast<const char*>(&v),sizeof(T));}
template<class T> bool get(std::istream& i,T& v){return static_cast<bool>(i.read(reinterpret_cast<char*>(&v),sizeof(T)));}
bool putString(std::ostream& o,const std::string& s){if(s.size()>65536)return false;std::uint32_t n=static_cast<std::uint32_t>(s.size());put(o,n);o.write(s.data(),n);return static_cast<bool>(o);}
bool getString(std::istream& i,std::string& s){std::uint32_t n{};if(!get(i,n)||n>65536)return false;s.resize(n);return static_cast<bool>(i.read(s.data(),n));}
constexpr std::uint32_t kVersion=4;
}

float visualSequenceSimilarity(const std::vector<std::vector<float>>& a,const std::vector<std::vector<float>>& b) {
 if(a.empty()||b.empty()||a.size()>32||b.size()>32||a.front().empty()||a.front().size()!=b.front().size())return 0.0F;
 const auto similarity=[](const std::vector<float>& x,const std::vector<float>& y){
  if(x.size()!=y.size()||x.empty())return 0.0F;
  double dot=0,xx=0,yy=0;
  for(std::size_t k=0;k<x.size();++k){dot+=x[k]*y[k];xx+=x[k]*x[k];yy+=y[k]*y[k];}
  if(xx*yy<1e-12)return 0.0F;
  return static_cast<float>(std::clamp(dot/std::sqrt(xx*yy),0.0,1.0));
 };
 for(const auto& frame:a)if(frame.size()!=a.front().size())return 0.0F;
 for(const auto& frame:b)if(frame.size()!=a.front().size())return 0.0F;
 std::vector<std::vector<float>> dp(a.size()+1,std::vector<float>(b.size()+1,1e6F));
 dp[0][0]=0.0F;
 for(std::size_t i=1;i<=a.size();++i)dp[i][0]=static_cast<float>(i)*0.25F;
 for(std::size_t j=1;j<=b.size();++j)dp[0][j]=static_cast<float>(j)*0.25F;
 for(std::size_t i=1;i<=a.size();++i)for(std::size_t j=1;j<=b.size();++j){
  const float cost=1.0F-similarity(a[i-1],b[j-1]);
  dp[i][j]=cost+std::min({dp[i-1][j],dp[i][j-1],dp[i-1][j-1]});
 }
 return std::clamp(1.0F-dp.back().back()/static_cast<float>(std::max(a.size(),b.size())),0.0F,1.0F);
}
float LearningCortex::acousticSimilarity(const AcousticPattern&a,const AcousticPattern&b) noexcept {
 double dot=0,aa=0,bb=0;
 for(size_t i=0;i<24;i++){double x=std::max(0.0F,a.spectrum[i]),y=std::max(0.0F,b.spectrum[i]);dot+=x*y;aa+=x*x;bb+=y*y;}
 double spectral=(aa*bb>1e-12)?dot/std::sqrt(aa*bb):((aa+bb<1e-12)?1.0:0.0);
 double pitch=0.5;
 if(a.pitchConfidence>=.3F&&b.pitchConfidence>=.3F&&a.pitchHz>0&&b.pitchHz>0)
   pitch=std::exp(-std::abs(std::log(a.pitchHz/b.pitchHz)));
 double onset=1.0-std::min(1.0,static_cast<double>(std::abs(a.onset-b.onset)));
 return static_cast<float>(std::clamp(.72*spectral+.18*pitch+.10*onset,0.0,1.0));
}
float LearningCortex::vectorSimilarity(const std::vector<float>&a,const std::vector<float>&b) noexcept {
 if(a.empty()||a.size()!=b.size())return 0;
 double dot=0,aa=0,bb=0;
 for(size_t i=0;i<a.size();i++){if(!std::isfinite(a[i])||!std::isfinite(b[i]))return 0;dot+=a[i]*b[i];aa+=a[i]*a[i];bb+=b[i]*b[i];}
 if(aa*bb<1e-12)return 0;
 return static_cast<float>(std::clamp(dot/std::sqrt(aa*bb),0.0,1.0));
}
std::uint64_t LearningCortex::teachSound(const std::string& label,const std::string& written,const AcousticPattern&p){
 if(label.empty()||label.size()>256||written.size()>256)return 0;
 for(auto&v:p.spectrum)if(!std::isfinite(v)||v<0)return 0;
 auto m=recognizeSound(p);
 if(m.id&&m.confidence>=.82F){auto it=std::find_if(sounds_.begin(),sounds_.end(),[&](const auto&x){return x.id==m.id;});if(it!=sounds_.end()){
  const float n=static_cast<float>(it->repetitions);for(size_t i=0;i<24;i++)it->prototype.spectrum[i]=(it->prototype.spectrum[i]*n+p.spectrum[i])/(n+1);
  if(p.pitchConfidence>.3F){it->prototype.pitchHz=(it->prototype.pitchHz*n+p.pitchHz)/(n+1);it->prototype.pitchConfidence=std::max(it->prototype.pitchConfidence,p.pitchConfidence);}
  it->prototype.onset=(it->prototype.onset*n+p.onset)/(n+1);it->repetitions++;if(!label.empty())it->userLabel=label;if(!written.empty())it->writtenForm=written;return it->id;}}
 LearnedSound s; s.id=nextId_++;s.userLabel=label;s.writtenForm=written;s.prototype=p;sounds_.push_back(std::move(s));return sounds_.back().id;
}
const LearnedSound* LearningCortex::findSound(std::uint64_t id) const noexcept {
 auto it=std::find_if(sounds_.begin(),sounds_.end(),[&](const auto& sound){return sound.id==id;});
 return it==sounds_.end()?nullptr:&*it;
}
SoundMatch LearningCortex::recognizeSound(const AcousticPattern&p)const{
 SoundMatch out;float second=0.0F;
 for(const auto&s:sounds_){if(!s.temporalPrototype.empty())continue;float score=acousticSimilarity(p,s.prototype);
  if(score>out.confidence){second=out.confidence;out={s.id,score,s.userLabel,s.writtenForm};}
  else if(score>second)second=score;
 }
 if(out.confidence<.72F||out.confidence-second<.025F)return {};
 return out;
}

namespace {
float sequenceFrameSimilarity(const AcousticPattern& a,const AcousticPattern& b) {
 double dot=0,aa=0,bb=0;
 for(size_t i=0;i<24;i++){double x=std::max(0.0F,a.spectrum[i]),y=std::max(0.0F,b.spectrum[i]);dot+=x*y;aa+=x*x;bb+=y*y;}
 const double spectral=aa*bb>1e-12?dot/std::sqrt(aa*bb):((aa+bb<1e-12)?1.0:0.0);
 double pitch=.5;if(a.pitchConfidence>=.3F&&b.pitchConfidence>=.3F&&a.pitchHz>0&&b.pitchHz>0)pitch=std::exp(-std::abs(std::log(a.pitchHz/b.pitchHz)));
 const double onset=1.0-std::min(1.0,static_cast<double>(std::abs(a.onset-b.onset)));
 return static_cast<float>(std::clamp(.72*spectral+.18*pitch+.10*onset,0.0,1.0));
}
float sequenceSimilarity(const std::vector<AcousticPattern>& a,const std::vector<AcousticPattern>& b) {
 if(a.empty()||b.empty()||a.size()>64||b.size()>64)return 0.0F;
 std::vector<std::vector<float>> dp(a.size()+1,std::vector<float>(b.size()+1,1.0F));
 dp[0][0]=0.0F;
 for(size_t i=1;i<=a.size();++i)dp[i][0]=static_cast<float>(i)*0.35F;
 for(size_t j=1;j<=b.size();++j)dp[0][j]=static_cast<float>(j)*0.35F;
 for(size_t i=1;i<=a.size();++i)for(size_t j=1;j<=b.size();++j){
  const float cost=1.0F-sequenceFrameSimilarity(a[i-1],b[j-1]);
  dp[i][j]=cost+std::min({dp[i-1][j],dp[i][j-1],dp[i-1][j-1]});
 }
 return std::clamp(1.0F-dp.back().back()/static_cast<float>(std::max(a.size(),b.size())),0.0F,1.0F);
}
std::vector<AcousticPattern> reinforceSequence(const std::vector<AcousticPattern>& oldFrames,
                                                    const std::vector<AcousticPattern>& newFrames) {
 if(oldFrames.empty())return newFrames;
 if(newFrames.empty())return oldFrames;
 const std::size_t n=oldFrames.size(),m=newFrames.size();
 std::vector<std::vector<float>> cost(n+1,std::vector<float>(m+1,1e9F));
 std::vector<std::vector<std::uint8_t>> direction(n+1,std::vector<std::uint8_t>(m+1,0));
 cost[0][0]=0.0F;
 for(std::size_t i=1;i<=n;i++){cost[i][0]=static_cast<float>(i)*0.35F;direction[i][0]=1;}
 for(std::size_t j=1;j<=m;j++){cost[0][j]=static_cast<float>(j)*0.35F;direction[0][j]=2;}
 for(std::size_t i=1;i<=n;i++)for(std::size_t j=1;j<=m;j++){
  const float diagonal=cost[i-1][j-1],up=cost[i-1][j],left=cost[i][j-1];
  float best=diagonal;std::uint8_t dir=0;
  if(up<best){best=up;dir=1;}
  if(left<best){best=left;dir=2;}
  cost[i][j]=best+1.0F-sequenceFrameSimilarity(oldFrames[i-1],newFrames[j-1]);
  direction[i][j]=dir;
 }
 std::vector<std::pair<std::size_t,std::size_t>> path;
 std::size_t i=n,j=m;
 while(i>0||j>0){
  if(i>0&&j>0&&direction[i][j]==0){path.emplace_back(i-1,j-1);--i;--j;}
  else if(i>0&&(j==0||direction[i][j]==1)){path.emplace_back(i-1,j?j-1:0);--i;}
  else {path.emplace_back(i?i-1:0,j-1);--j;}
 }
 std::reverse(path.begin(),path.end());
 std::vector<AcousticPattern> merged;merged.reserve(path.size());
 for(const auto& pair:path){
  const auto& a=oldFrames[pair.first];const auto& b=newFrames[pair.second];
  AcousticPattern frame{};
  for(std::size_t band=0;band<24;band++)frame.spectrum[band]=(a.spectrum[band]+b.spectrum[band])*0.5F;
  const float confidenceSum=a.pitchConfidence+b.pitchConfidence;
  if(confidenceSum>1e-5F)frame.pitchHz=(a.pitchHz*a.pitchConfidence+b.pitchHz*b.pitchConfidence)/confidenceSum;
  else frame.pitchHz=(a.pitchHz+b.pitchHz)*0.5F;
  frame.pitchConfidence=std::clamp(confidenceSum*0.5F,0.0F,1.0F);
  frame.onset=(a.onset+b.onset)*0.5F;
  merged.push_back(frame);
 }
 if(merged.size()>64){
  std::vector<AcousticPattern> bounded;bounded.reserve(64);
  for(std::size_t k=0;k<64;k++)bounded.push_back(merged[k*(merged.size()-1)/63]);
  return bounded;
 }
 return merged;
}
AcousticPattern averageSequence(const std::vector<AcousticPattern>& frames) {
 AcousticPattern out{};if(frames.empty())return out;
 for(const auto& f:frames){for(size_t i=0;i<24;i++)out.spectrum[i]+=f.spectrum[i];if(f.pitchConfidence>out.pitchConfidence){out.pitchHz=f.pitchHz;out.pitchConfidence=f.pitchConfidence;}out.onset=std::max(out.onset,f.onset);}
 const float n=static_cast<float>(frames.size());for(auto& x:out.spectrum)x/=n;return out;
}
}
SoundMatch LearningCortex::recognizeSoundSequence(const std::vector<AcousticPattern>& frames) const {
 if(frames.empty()||frames.size()>64)return {};
 SoundMatch best;float second=0.0F;
 for(const auto& sound:sounds_){
  const float score=sound.temporalPrototype.empty()?(frames.size()==1?sequenceFrameSimilarity(frames.front(),sound.prototype):0.0F):sequenceSimilarity(frames,sound.temporalPrototype);
  if(score>best.confidence){second=best.confidence;best={sound.id,score,sound.userLabel,sound.writtenForm};}
  else if(score>second)second=score;
 }
 if(best.confidence<0.72F||best.confidence-second<0.025F)return {};
 return best;
}
std::uint64_t LearningCortex::teachSoundSequence(const std::string& label,const std::string& written,const std::vector<AcousticPattern>& frames) {
 if(label.size()>256||written.size()>256||frames.empty()||frames.size()>64)return 0;
 for(const auto& frame:frames){for(float x:frame.spectrum)if(!std::isfinite(x)||x<0)return 0;if(!std::isfinite(frame.pitchHz)||!std::isfinite(frame.pitchConfidence)||!std::isfinite(frame.onset))return 0;}
 const auto match=recognizeSoundSequence(frames);
 if(match.id&&match.confidence>=0.84F){
  auto it=std::find_if(sounds_.begin(),sounds_.end(),[&](const auto& x){return x.id==match.id;});
  if(it!=sounds_.end()){it->temporalPrototype=it->temporalPrototype.empty()?frames:reinforceSequence(it->temporalPrototype,frames);it->prototype=averageSequence(it->temporalPrototype);if(!label.empty())it->userLabel=label;if(!written.empty())it->writtenForm=written;++it->repetitions;return it->id;}
 }
 LearnedSound sound;sound.id=nextId_++;sound.userLabel=label;sound.writtenForm=written;sound.temporalPrototype=frames;sound.prototype=averageSequence(frames);sounds_.push_back(std::move(sound));return sounds_.back().id;
}
std::vector<std::uint64_t> LearningCortex::composeWrittenForm(const std::string& text) const {
 if(text.empty()||text.size()>256)return {};
 std::vector<std::uint64_t> result;
 std::size_t position=0;
 while(position<text.size()){
  const unsigned char current=static_cast<unsigned char>(text[position]);
  if(std::isspace(current)||std::ispunct(current)){++position;continue;}
  // Ignore common UTF-8 punctuation during speech rendering; pauses are
  // inserted between the learned acoustic units by VoiceSynth's caller.
  if(text.compare(position,3,"—")==0||text.compare(position,3,"…")==0||
     text.compare(position,3,"“")==0||text.compare(position,3,"”")==0||
     text.compare(position,2,"«")==0||text.compare(position,2,"»")==0){
   position+=text.compare(position,3,"—")==0||text.compare(position,3,"…")==0||
             text.compare(position,3,"“")==0||text.compare(position,3,"”")==0?3:2;
   continue;
  }
  const LearnedSound* best=nullptr;
  for(const auto& sound:sounds_){
   const auto& form=sound.writtenForm;
   if(form.empty()||form.size()>text.size()-position)continue;
   if(text.compare(position,form.size(),form)!=0)continue;
   if(!best||form.size()>best->writtenForm.size()||
      (form.size()==best->writtenForm.size()&&sound.repetitions>best->repetitions))best=&sound;
  }
  if(!best)return {};
  result.push_back(best->id);
  if(result.size()>64)return {};
  position+=best->writtenForm.size();
 }
 return result;
}
std::uint64_t LearningCortex::teachPhrase(const std::vector<std::uint64_t>&ids,const std::string&meaning){
 if(ids.empty()||ids.size()>128||meaning.size()>4096)return 0;
 for(auto id:ids)if(std::none_of(sounds_.begin(),sounds_.end(),[&](const auto&s){return s.id==id;}))return 0;
 for(auto&p:phrases_)if(p.soundIds==ids){p.repetitions++;p.userMeaning=meaning;return p.id;}
 PhraseTrace p;p.id=nextId_++;p.soundIds=ids;p.userMeaning=meaning;phrases_.push_back(std::move(p));return phrases_.back().id;
}
PhraseMatch LearningCortex::recognizePhrase(const std::vector<std::uint64_t>&ids)const{
 PhraseMatch out;for(const auto&p:phrases_){if(p.soundIds.size()!=ids.size())continue;size_t same=0;for(size_t i=0;i<ids.size();i++)if(ids[i]==p.soundIds[i])same++;float score=ids.empty()?0:static_cast<float>(same)/ids.size();if(score>out.confidence)out={p.id,score,p.userMeaning};}if(out.confidence<.8F)return {};return out;
}
std::uint64_t LearningCortex::teachVisual(const std::string&label,const std::vector<float>&d){
 if(label.size()>256||d.empty()||d.size()>65536)return 0;for(float x:d)if(!std::isfinite(x))return 0;
 auto m=recognizeVisual(d);if(m.id&&m.confidence>=.9F){auto it=std::find_if(visuals_.begin(),visuals_.end(),[&](const auto&v){return v.id==m.id;});if(it!=visuals_.end()){float n=static_cast<float>(it->repetitions);for(size_t i=0;i<d.size();i++)it->descriptor[i]=(it->descriptor[i]*n+d[i])/(n+1);it->repetitions++;if(!label.empty())it->userLabel=label;return it->id;}}
 VisualPrototype v;v.id=nextId_++;v.userLabel=label;v.descriptor=d;visuals_.push_back(std::move(v));return visuals_.back().id;
}
VisualMatch LearningCortex::recognizeVisual(const std::vector<float>&d)const{
 VisualMatch out;float second=0.0F;
 for(const auto&v:visuals_){float s=vectorSimilarity(d,v.descriptor);
  if(s>out.confidence){second=out.confidence;out={v.id,s,v.userLabel};}
  else if(s>second)second=s;
 }
 if(out.confidence<.85F||out.confidence-second<.03F)return {};
 return out;
}


std::uint64_t LearningCortex::teachVisualSequence(const std::vector<std::vector<float>>& frames){
 if(frames.empty()||frames.size()>32||frames.front().empty()||frames.front().size()>65536)return 0;
 const auto dimensions=frames.front().size();
 for(const auto& frame:frames){if(frame.size()!=dimensions)return 0;for(float value:frame)if(!std::isfinite(value))return 0;}
 const auto match=recognizeVisualSequence(frames);
 if(match.id&&match.confidence>=0.88F){
  auto it=std::find_if(visualSequences_.begin(),visualSequences_.end(),[&](const auto& item){return item.id==match.id;});
  if(it!=visualSequences_.end()){
   const std::size_t length=std::max(it->frames.size(),frames.size());
   std::vector<std::vector<float>> merged(length,std::vector<float>(dimensions,0.0F));
   for(std::size_t i=0;i<length;i++){
    const auto& oldFrame=it->frames[std::min(it->frames.size()-1,i*(it->frames.size()-1)/std::max<std::size_t>(1,length-1))];
    const auto& newFrame=frames[std::min(frames.size()-1,i*(frames.size()-1)/std::max<std::size_t>(1,length-1))];
    for(std::size_t k=0;k<dimensions;k++)merged[i][k]=(oldFrame[k]*it->repetitions+newFrame[k])/(it->repetitions+1.0F);
   }
   it->frames=std::move(merged);++it->repetitions;return it->id;
  }
 }
 VisualSequenceTrace trace;trace.id=nextId_++;trace.frames=frames;visualSequences_.push_back(std::move(trace));return visualSequences_.back().id;
}
VisualSequenceMatch LearningCortex::recognizeVisualSequence(const std::vector<std::vector<float>>& frames)const{
 VisualSequenceMatch best;float second=0.0F;
 for(const auto& trace:visualSequences_){const float score=visualSequenceSimilarity(frames,trace.frames);if(score>best.confidence){second=best.confidence;best={trace.id,score};}else if(score>second)second=score;}
 if(best.confidence<0.78F||best.confidence-second<0.025F)return {};
 return best;
}
std::uint64_t LearningCortex::teachCrossModalAssociation(std::uint64_t visualId,const std::vector<std::uint64_t>& soundIds){
 if(visualId==0||soundIds.empty()||soundIds.size()>32||
    std::none_of(visuals_.begin(),visuals_.end(),[&](const auto& item){return item.id==visualId;}))return 0;
 for(const auto id:soundIds)if(!findSound(id))return 0;
 for(auto& trace:crossModalTraces_)if(trace.visualId==visualId&&trace.soundIds==soundIds){++trace.repetitions;return trace.id;}
 if(crossModalTraces_.size()>=16384)return 0;
 CrossModalTrace trace;trace.id=nextId_++;trace.visualId=visualId;trace.soundIds=soundIds;crossModalTraces_.push_back(std::move(trace));return crossModalTraces_.back().id;
}
CrossModalMatch LearningCortex::recallCrossModalAssociation(std::uint64_t visualId,const std::vector<std::uint64_t>& soundIds)const{
 CrossModalMatch best;
 if(visualId==0||soundIds.empty())return best;
 for(const auto& trace:crossModalTraces_){
  const float visualScore=trace.visualId==visualId?1.0F:0.0F;
  const std::size_t n=std::max(trace.soundIds.size(),soundIds.size());
  std::size_t same=0;for(std::size_t i=0;i<std::min(trace.soundIds.size(),soundIds.size());++i)if(trace.soundIds[i]==soundIds[i])++same;
  const float soundScore=n?static_cast<float>(same)/static_cast<float>(n):0.0F;
  const float score=0.65F*visualScore+0.35F*soundScore;
  if(score>best.confidence)best={trace.id,score,trace.soundIds};
 }
 if(best.confidence<0.75F)return {};
 return best;
}
std::uint64_t LearningCortex::teachDialogueTurn(std::uint64_t previous,const std::vector<std::uint64_t>& ids,const std::string& userText,const std::string& response){
 if(ids.empty()||ids.size()>128||userText.empty()||userText.size()>4096||response.empty()||response.size()>8192)return 0;
 if(previous&&std::none_of(dialogueTurns_.begin(),dialogueTurns_.end(),[&](const auto&t){return t.id==previous;}))return 0;
 for(auto id:ids)if(std::none_of(sounds_.begin(),sounds_.end(),[&](const auto&s){return s.id==id;}))return 0;
 for(auto&turn:dialogueTurns_)if(turn.previousTurnId==previous&&turn.recognizedSoundIds==ids){turn.userText=userText;turn.learnedResponse=response;++turn.repetitions;return turn.id;}
 DialogueTurn turn;turn.id=nextId_++;turn.previousTurnId=previous;turn.recognizedSoundIds=ids;turn.userText=userText;turn.learnedResponse=response;dialogueTurns_.push_back(std::move(turn));return dialogueTurns_.back().id;
}
DialogueMatch LearningCortex::recallDialogueTurn(std::uint64_t previous,const std::vector<std::uint64_t>& ids)const{
 DialogueMatch best;
 for(const auto&t:dialogueTurns_){if(t.previousTurnId!=previous||t.recognizedSoundIds.empty()||ids.empty())continue;
  const std::size_t n=std::max(t.recognizedSoundIds.size(),ids.size());
  std::vector<std::vector<float>> dp(t.recognizedSoundIds.size()+1,std::vector<float>(ids.size()+1,0.0F));
  for(size_t i=1;i<dp.size();++i)for(size_t j=1;j<dp[i].size();++j){float m=t.recognizedSoundIds[i-1]==ids[j-1]?1.0F:0.0F;dp[i][j]=std::max({dp[i-1][j-1]+m,dp[i-1][j],dp[i][j-1]});}
  float score=dp.back().back()/static_cast<float>(n);if(score>best.confidence)best={t.id,score,t.learnedResponse};
 }
 if(best.confidence<0.8F)return {};return best;
}

DialogueMatch LearningCortex::recallDialogueText(std::uint64_t previous,const std::string& userText) const {
 if(userText.empty()||userText.size()>4096)return {};
 const DialogueTurn* best=nullptr;
 for(const auto& turn:dialogueTurns_){
  if(turn.previousTurnId==previous&&turn.userText==userText&&(!best||turn.repetitions>best->repetitions))best=&turn;
 }
 return best?DialogueMatch{best->id,1.0F,best->learnedResponse}:DialogueMatch{};
}

void LearningCortex::teachVoiceSample(float measuredPitch,float targetPitch,float measuredTilt,float targetTilt){
 if(!std::isfinite(measuredPitch)||!std::isfinite(targetPitch)||!std::isfinite(measuredTilt)||!std::isfinite(targetTilt)||measuredPitch<=0||targetPitch<=0)return;
 float p=std::clamp(targetPitch/measuredPitch,.5F,2.0F),f=std::clamp(targetTilt-measuredTilt,-1.0F,1.0F);
 float n=static_cast<float>(voice_.samples);voice_.pitchScale=(voice_.pitchScale*n+p)/(n+1);
 voice_.formantScale=std::clamp(voice_.formantScale+f*.025F,.75F,1.25F);
 voice_.breathiness=std::clamp(voice_.breathiness+std::abs(f)*.01F,0.0F,.25F);voice_.samples++;
}
bool LearningCortex::save(const std::filesystem::path&path)const{
 auto tmp=path;tmp += ".tmp";std::ofstream o(tmp,std::ios::binary|std::ios::trunc);if(!o)return false;
 const char magic[8]={'N','C','L','E','A','R','N','1'};o.write(magic,8);put(o,kVersion);put(o,nextId_);
 auto count=[&](size_t n){if(n>1000000)return false;put(o,static_cast<std::uint32_t>(n));return true;};
 if(!count(sounds_.size()))return false;for(const auto&s:sounds_){put(o,s.id);put(o,s.repetitions);if(!putString(o,s.userLabel)||!putString(o,s.writtenForm))return false;for(float x:s.prototype.spectrum)put(o,x);put(o,s.prototype.pitchHz);put(o,s.prototype.pitchConfidence);put(o,s.prototype.onset);put(o,static_cast<std::uint32_t>(s.temporalPrototype.size()));for(const auto&f:s.temporalPrototype){for(float x:f.spectrum)put(o,x);put(o,f.pitchHz);put(o,f.pitchConfidence);put(o,f.onset);}}
 if(!count(phrases_.size()))return false;for(const auto&p:phrases_){put(o,p.id);put(o,p.repetitions);if(!putString(o,p.userMeaning))return false;put(o,static_cast<std::uint32_t>(p.soundIds.size()));for(auto id:p.soundIds)put(o,id);}
 if(!count(visuals_.size()))return false;for(const auto&v:visuals_){put(o,v.id);put(o,v.repetitions);if(!putString(o,v.userLabel))return false;put(o,static_cast<std::uint32_t>(v.descriptor.size()));for(float x:v.descriptor)put(o,x);}
 if(!count(dialogueTurns_.size()))return false;for(const auto&t:dialogueTurns_){put(o,t.id);put(o,t.previousTurnId);put(o,t.repetitions);if(!putString(o,t.userText)||!putString(o,t.learnedResponse))return false;put(o,static_cast<std::uint32_t>(t.recognizedSoundIds.size()));for(auto id:t.recognizedSoundIds)put(o,id);}
 put(o,voice_.pitchScale);put(o,voice_.formantScale);put(o,voice_.breathiness);put(o,voice_.samples);
 if(!count(visualSequences_.size()))return false;
 for(const auto& trace:visualSequences_){put(o,trace.id);put(o,trace.repetitions);put(o,static_cast<std::uint32_t>(trace.frames.size()));for(const auto& frame:trace.frames){put(o,static_cast<std::uint32_t>(frame.size()));for(float value:frame)put(o,value);}}
 if(!count(crossModalTraces_.size()))return false;
 for(const auto& trace:crossModalTraces_){put(o,trace.id);put(o,trace.visualId);put(o,trace.repetitions);put(o,static_cast<std::uint32_t>(trace.soundIds.size()));for(auto id:trace.soundIds)put(o,id);}
 o.flush();if(!o)return false;o.close();std::error_code ec;auto previous=path;previous += ".previous";std::filesystem::remove(previous,ec);ec.clear();if(std::filesystem::exists(path,ec)){ec.clear();std::filesystem::rename(path,previous,ec);if(ec)return false;}ec.clear();std::filesystem::rename(tmp,path,ec);if(ec){std::error_code restore;if(std::filesystem::exists(previous,restore))std::filesystem::rename(previous,path,restore);return false;}std::filesystem::remove(previous,ec);return true;
}
bool LearningCortex::load(const std::filesystem::path&path){
 std::ifstream i(path,std::ios::binary);if(!i)return false;char magic[8]{};i.read(magic,8);const char expected[8]={'N','C','L','E','A','R','N','1'};std::uint32_t ver{};std::uint64_t next{};if(!i||std::memcmp(magic,expected,8)||!get(i,ver)||(ver<1||ver>kVersion)||!get(i,next))return false;
 std::vector<LearnedSound> sounds;std::vector<PhraseTrace> phrases;std::vector<VisualPrototype> visuals;std::vector<DialogueTurn> dialogue;
 auto count=[&](std::uint32_t&n){return get(i,n)&&n<=1000000;};std::uint32_t n{};
 if(!count(n))return false;for(uint32_t x=0;x<n;x++){LearnedSound s;if(!get(i,s.id)||!get(i,s.repetitions)||!getString(i,s.userLabel)||!getString(i,s.writtenForm))return false;for(auto&f:s.prototype.spectrum)if(!get(i,f)||!std::isfinite(f)||f<0)return false;if(!get(i,s.prototype.pitchHz)||!get(i,s.prototype.pitchConfidence)||!get(i,s.prototype.onset)||!std::isfinite(s.prototype.pitchHz)||!std::isfinite(s.prototype.pitchConfidence)||!std::isfinite(s.prototype.onset)||s.prototype.pitchHz<0||s.prototype.pitchConfidence<0||s.prototype.pitchConfidence>1||s.prototype.onset<0||s.prototype.onset>1)return false;if(ver>=3){std::uint32_t frames{};if(!get(i,frames)||frames>64)return false;s.temporalPrototype.resize(frames);for(auto&f:s.temporalPrototype){for(auto&x:f.spectrum)if(!get(i,x)||!std::isfinite(x)||x<0)return false;if(!get(i,f.pitchHz)||!get(i,f.pitchConfidence)||!get(i,f.onset)||!std::isfinite(f.pitchHz)||!std::isfinite(f.pitchConfidence)||!std::isfinite(f.onset)||f.pitchHz<0||f.pitchConfidence<0||f.pitchConfidence>1||f.onset<0||f.onset>1)return false;}}sounds.push_back(std::move(s));}
 if(!count(n))return false;for(uint32_t x=0;x<n;x++){PhraseTrace p;uint32_t m{};if(!get(i,p.id)||!get(i,p.repetitions)||!getString(i,p.userMeaning)||!get(i,m)||m==0||m>128)return false;for(uint32_t j=0;j<m;j++){uint64_t id{};if(!get(i,id))return false;p.soundIds.push_back(id);}phrases.push_back(std::move(p));}
 if(!count(n))return false;for(uint32_t x=0;x<n;x++){VisualPrototype v;uint32_t m{};if(!get(i,v.id)||!get(i,v.repetitions)||!getString(i,v.userLabel)||!get(i,m)||m==0||m>65536)return false;v.descriptor.resize(m);for(auto&f:v.descriptor)if(!get(i,f)||!std::isfinite(f))return false;visuals.push_back(std::move(v));}
 if(ver>=2){if(!count(n))return false;for(uint32_t x=0;x<n;x++){DialogueTurn t;uint32_t m{};if(!get(i,t.id)||!get(i,t.previousTurnId)||!get(i,t.repetitions)||!getString(i,t.userText)||!getString(i,t.learnedResponse)||!get(i,m)||m==0||m>128)return false;for(uint32_t z=0;z<m;z++){uint64_t id{};if(!get(i,id))return false;t.recognizedSoundIds.push_back(id);}dialogue.push_back(std::move(t));}}
 VoiceProfile voice{};
 std::vector<VisualSequenceTrace> visualSequences;
 std::vector<CrossModalTrace> crossModal;
 if(!get(i,voice.pitchScale)||!get(i,voice.formantScale)||!get(i,voice.breathiness)||!get(i,voice.samples)||
    !std::isfinite(voice.pitchScale)||!std::isfinite(voice.formantScale)||!std::isfinite(voice.breathiness)||
    voice.pitchScale<0.5F||voice.pitchScale>2.0F||voice.formantScale<0.75F||voice.formantScale>1.25F||
    voice.breathiness<0.0F||voice.breathiness>0.25F)return false;
 if(ver>=4){
  if(!count(n))return false;
  for(std::uint32_t x=0;x<n;x++){
   VisualSequenceTrace trace;std::uint32_t frames{};
   if(!get(i,trace.id)||!get(i,trace.repetitions)||!get(i,frames)||frames==0||frames>32)return false;
   trace.frames.resize(frames);std::size_t dimensions=0;
   for(auto& frame:trace.frames){std::uint32_t size{};if(!get(i,size)||size==0||size>65536||(dimensions&&size!=dimensions))return false;dimensions=size;frame.resize(size);for(auto& value:frame)if(!get(i,value)||!std::isfinite(value))return false;}
   visualSequences.push_back(std::move(trace));
  }
  if(!count(n))return false;
  for(std::uint32_t x=0;x<n;x++){CrossModalTrace trace;std::uint32_t ids{};if(!get(i,trace.id)||!get(i,trace.visualId)||!get(i,trace.repetitions)||!get(i,ids)||ids==0||ids>32)return false;for(std::uint32_t j=0;j<ids;j++){std::uint64_t id{};if(!get(i,id))return false;trace.soundIds.push_back(id);}crossModal.push_back(std::move(trace));}
 }
 char trailing{};if(i.read(&trailing,1))return false;
 std::unordered_set<std::uint64_t> allIds,soundIds,visualIds,dialogueIds;
 std::unordered_map<std::uint64_t,std::uint64_t> dialogueParents;
 std::uint64_t maxId=0;
 const auto addId=[&](std::uint64_t id){if(id==0||!allIds.insert(id).second)return false;maxId=std::max(maxId,id);return true;};
 for(const auto& sound:sounds)if(!addId(sound.id))return false;else soundIds.insert(sound.id);
 for(const auto& phrase:phrases){if(!addId(phrase.id))return false;for(const auto id:phrase.soundIds)if(!soundIds.count(id))return false;}
 for(const auto& visual:visuals)if(!addId(visual.id))return false;else visualIds.insert(visual.id);
 for(const auto& trace:visualSequences)if(!addId(trace.id))return false;
 for(const auto& trace:crossModal){if(!addId(trace.id)||!visualIds.count(trace.visualId))return false;for(const auto id:trace.soundIds)if(!soundIds.count(id))return false;}
 for(const auto& turn:dialogue){if(!addId(turn.id))return false;dialogueIds.insert(turn.id);dialogueParents.emplace(turn.id,turn.previousTurnId);for(const auto id:turn.recognizedSoundIds)if(!soundIds.count(id))return false;}
 for(const auto& turn:dialogue)if(turn.previousTurnId!=0&&!dialogueIds.count(turn.previousTurnId))return false;
 std::unordered_map<std::uint64_t,std::uint8_t> visitState;
 for(const auto& turn:dialogue){
  std::vector<std::uint64_t> path;std::uint64_t current=turn.id;
  while(current!=0&&visitState[current]==0){
   visitState[current]=1;path.push_back(current);
   const auto parent=dialogueParents.find(current);if(parent==dialogueParents.end())return false;
   current=parent->second;
  }
  if(current!=0&&visitState[current]==1)return false;
  for(const auto id:path)visitState[id]=2;
 }
 if(next==0||next<=maxId)return false;
 sounds_=std::move(sounds);phrases_=std::move(phrases);visuals_=std::move(visuals);visualSequences_=std::move(visualSequences);crossModalTraces_=std::move(crossModal);dialogueTurns_=std::move(dialogue);voice_=voice;nextId_=next;return true;
}
} // namespace neurocore
