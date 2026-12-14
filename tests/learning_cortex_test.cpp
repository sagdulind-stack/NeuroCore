#include "neurocore/learning_cortex.hpp"
#include <cassert>
#include <algorithm>
#include <filesystem>
int main(){
 neurocore::LearningCortex c; neurocore::AcousticPattern a{};a.spectrum[3]=1;a.spectrum[8]=.5F;a.pitchHz=220;a.pitchConfidence=.9F;
 neurocore::AcousticPattern b=a;b.spectrum[3]=.1F;b.spectrum[8]=1.0F;b.pitchHz=180;b.onset=.8F;
 auto temporalId=c.teachSoundSequence("слог МА","МА",{a,b,a});assert(temporalId);
 assert(c.composeWrittenForm("МАМА")==std::vector<std::uint64_t>({temporalId,temporalId}));
 neurocore::AcousticPattern anonA{};anonA.spectrum[14]=1.0F;anonA.pitchHz=145;anonA.pitchConfidence=.8F;
 neurocore::AcousticPattern anonB{};anonB.spectrum[17]=.9F;anonB.pitchHz=155;anonB.onset=.5F;
 auto anonymousId=c.teachSoundSequence("","",{anonA,anonB});assert(anonymousId);
 assert(c.findSound(anonymousId)->userLabel.empty()&&c.findSound(anonymousId)->writtenForm.empty());
 assert(c.teachSoundSequence("","",{anonA,anonB})==anonymousId);
 assert(c.findSound(anonymousId)->repetitions==2);
 assert(c.teachSoundSequence("user label","",{anonA,anonB})==anonymousId);
 assert(c.findSound(anonymousId)->userLabel=="user label");
 assert(c.teachSoundSequence("","",{anonA,anonB})==anonymousId);
 assert(c.findSound(anonymousId)->userLabel=="user label");
 auto temporalMatch=c.recognizeSoundSequence({a,b,a});assert(temporalMatch.id==temporalId&&temporalMatch.confidence>.99F);
 auto reinforcedTemporalId=c.teachSoundSequence("слог МА","МА",{a,a,b,a});assert(reinforcedTemporalId==temporalId);
 assert(c.sounds().front().repetitions==2);
 assert(c.recognizeSoundSequence({a,b,a}).id==temporalId);
 auto id=c.teachSound("звук А","А",a);assert(id);assert(c.recognizeSound(a).writtenForm=="А");
 auto id2=c.teachSound("звук М","М",a);assert(id2==id); // close samples reinforce; user correction relabels prototype
 auto p=c.teachPhrase({id},"пользовательское значение");assert(p);assert(c.recognizePhrase({id}).id==p);
 auto v=c.teachVisual("чашка",{.1F,.9F,.2F});assert(v);assert(c.recognizeVisual({.1F,.9F,.2F}).id==v);
 auto anonymousVisual=c.teachVisual("",{.7F,.1F,.4F});assert(anonymousVisual);
 assert(c.teachVisual("",{.7F,.1F,.4F})==anonymousVisual);
 assert(c.teachVisual("позже подписано",{.7F,.1F,.4F})==anonymousVisual);
 assert(c.teachVisual("",{.7F,.1F,.4F})==anonymousVisual);
 auto visualIt=std::find_if(c.visuals().begin(),c.visuals().end(),[&](const auto& item){return item.id==anonymousVisual;});
 assert(visualIt!=c.visuals().end()&&visualIt->userLabel=="позже подписано");
 std::vector<float> regionDescriptor(27,0.0F);regionDescriptor[0]=.25F;regionDescriptor[7]=.8F;regionDescriptor[19]=.4F;
 auto region=c.teachVisual("обученная область",regionDescriptor);assert(region);
 assert(c.recognizeVisual(regionDescriptor).id==region);
 std::vector<std::vector<float>> motionFrames{{.1F,.2F,.3F},{.2F,.3F,.4F},{.3F,.4F,.5F}};
 auto visualSequence=c.teachVisualSequence(motionFrames);assert(visualSequence);
 assert(c.recognizeVisualSequence(motionFrames).id==visualSequence);
 auto crossModal=c.teachCrossModalAssociation(v,{id,temporalId});assert(crossModal);
 assert(c.recallCrossModalAssociation(v,{id,temporalId}).id==crossModal);
 c.teachVoiceSample(120,130,.2F,.3F);assert(c.voiceProfile().samples==1);
 auto turn=c.teachDialogueTurn(0,{id},"привет","Здравствуй!");assert(turn);assert(c.recallDialogueTurn(0,{id}).response=="Здравствуй!");
 auto next=c.teachDialogueTurn(turn,{id},"как дела","Хорошо.");assert(next);assert(c.recallDialogueTurn(turn,{id}).response=="Хорошо.");
 auto path=std::filesystem::temp_directory_path()/"neurocore-learning-test.bin";assert(c.save(path));
 neurocore::LearningCortex d;assert(d.load(path));assert(d.recognizeSound(a).id==id);assert(d.recognizeSoundSequence({a,b,a}).id==temporalId);
 assert(d.composeWrittenForm("МАМА")==std::vector<std::uint64_t>({temporalId,temporalId}));assert(d.recognizeSoundSequence({anonA,anonB}).id==anonymousId);assert(d.findSound(anonymousId)->userLabel=="user label");assert(d.recognizeVisual({.7F,.1F,.4F}).id==anonymousVisual);assert(d.recognizeVisualSequence(motionFrames).id==visualSequence);assert(d.recallCrossModalAssociation(v,{id,temporalId}).id==crossModal);assert(d.recognizePhrase({id}).id==p);assert(d.dialogueTurns().size()==2);assert(d.recallDialogueTurn(turn,{id}).response=="Хорошо.");std::filesystem::remove(path);
}
