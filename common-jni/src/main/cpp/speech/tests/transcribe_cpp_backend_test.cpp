// Retain the production adapter + owner session, fake only the pinned upstream C API.
#include "../../common/logging.h"
#include <cstdio>
#include <cstdarg>
// Capture only this test's platform log sink on every host, including Android.
namespace fixture {
std::string warnings;
void capture(const char* format, ...) {
    char line[512];
    va_list args;
    va_start(args, format);
    std::vsnprintf(line, sizeof line, format, args);
    va_end(args);
    warnings += line;
}
}
#undef STT_LOG_EMIT
#define STT_LOG_EMIT(android_level, level_tag, tag, ...) fixture::capture(__VA_ARGS__)
#include "../expansion/transcribe_cpp_backend.cpp"
#include "../speech_session.h"
#include <cassert>
#include <iostream>
#include <utility>
struct transcribe_model { std::string arch, variant; };
struct transcribe_session { std::string text, language; int samples = 0, lastDecode = 0; bool truncated = false; };
struct transcribe_diarize_session { int samples = 0; };
namespace fixture {
int models=0,sessions=0,calls=0,checks=0; bool failLoad=false,failSession=false,failRun=false,truncated=false,badVariant=false;
std::string nextArch="cohere_asr",nextVariant="cohere-transcribe-arabic-07-2026";
std::string requested, backendName;
transcribe_log_callback logCallback=nullptr; void* logUserdata=nullptr;
void check(bool v) { ++checks; if(!v) throw std::runtime_error("Native STT assertion " + std::to_string(checks)); }
template<class F> void fails(F f,const std::string& expected) { try {f();throw std::runtime_error("MISSING ERROR");} catch(const std::exception& e){check(std::string(e.what()).find(expected)!=std::string::npos);} }
}
extern "C" {
void transcribe_log_set(transcribe_log_callback cb,void* userdata){fixture::logCallback=cb;fixture::logUserdata=userdata;}
const char* transcribe_status_string(int s){return s==0?"OK":"fixture engine failure";}
void transcribe_backend_init_params_init(transcribe_backend_init_params* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_init_backends_ex(const transcribe_backend_init_params*){return TRANSCRIBE_OK;}
void transcribe_model_load_params_init(transcribe_model_load_params* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_model_load_file(const char* path,const transcribe_model_load_params* p,transcribe_model** out){
 fixture::requested=p->backend==TRANSCRIBE_BACKEND_CPU?"cpu":"vulkan";*out=nullptr;
 if(fixture::failLoad)return TRANSCRIBE_ERR_BACKEND;
 if (std::string(path) == "diar.gguf") {
    *out=new transcribe_model{"nemotron3_diar","Nemotron-3-Diarization"}; ++fixture::models;
    return TRANSCRIBE_OK;
 }
 *out=new transcribe_model{fixture::nextArch,fixture::badVariant?"wrong":fixture::nextVariant};++fixture::models;return TRANSCRIBE_OK;}
void transcribe_diarize_info_init(transcribe_diarize_info* p){*p={};}
transcribe_status transcribe_diarize_get_info(const transcribe_model*, transcribe_diarize_info* p) {
    p->sample_rate=16000; p->max_speakers=8; p->supports_streaming=true; return TRANSCRIBE_OK;
}
void transcribe_diarize_session_params_init(transcribe_diarize_session_params* p){*p={};}
transcribe_status transcribe_diarize_session_init(transcribe_model*, const transcribe_diarize_session_params* p,
                                                  transcribe_diarize_session** out) {
    fixture::check(p->n_threads==2); *out=new transcribe_diarize_session; ++fixture::sessions; return TRANSCRIBE_OK;
}
void transcribe_diarize_session_free(transcribe_diarize_session* p){if(p){delete p;--fixture::sessions;}}
void transcribe_diarize_params_init(transcribe_diarize_params* p){*p={};}
void transcribe_nemotron3_diar_diarize_ext_init(transcribe_nemotron3_diar_diarize_ext* p){*p={};}
transcribe_status transcribe_diarize_stream_begin(transcribe_diarize_session*,const transcribe_diarize_params* p) {
    fixture::check(p->family!=nullptr); return TRANSCRIBE_OK;
}
void transcribe_diarize_stream_reset(transcribe_diarize_session* p){p->samples=0;}
transcribe_status transcribe_diarize_stream_feed(transcribe_diarize_session* p,const float*,int n) {
    if(fixture::failRun)return TRANSCRIBE_ERR_BACKEND;
    p->samples+=n; return TRANSCRIBE_OK;
}
transcribe_status transcribe_diarize_stream_flush(transcribe_diarize_session*){return TRANSCRIBE_OK;}
void transcribe_diarize_result_init(transcribe_diarize_result* p){*p={};}
transcribe_status transcribe_diarize_get_result(const transcribe_diarize_session* p,transcribe_diarize_result* out) {
    out->processed_ms=p->samples/16; return TRANSCRIBE_OK;
}
void transcribe_speaker_segment_init(transcribe_speaker_segment* p){*p={};}
int transcribe_diarize_n_segments(const transcribe_diarize_session* p){return p->samples>6400 ? 2 : 1;}
transcribe_status transcribe_diarize_get_segment(const transcribe_diarize_session* p,int i,transcribe_speaker_segment* out) {
    // Overlap for 100 ms. Only the first speaker should receive those samples.
    out->speaker_id=i==0 ? 1 : 8;
    out->t0_ms=i==0 ? 0 : 400;
    out->t1_ms=std::min(i==0 ? 500 : 1000,p->samples/16);
    return TRANSCRIBE_OK;
}
void transcribe_model_free(transcribe_model* p){if(p){--fixture::models;delete p;}}
const char* transcribe_model_arch_string(const transcribe_model* p){return p->arch.c_str();}
const char* transcribe_model_variant_string(const transcribe_model* p){return p->variant.c_str();}
const char* transcribe_model_backend(const transcribe_model*){
 return fixture::backendName.empty()?fixture::requested.c_str():fixture::backendName.c_str();}
void transcribe_capabilities_init(transcribe_capabilities* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_model_get_capabilities(const transcribe_model*,transcribe_capabilities* p){p->native_sample_rate=16000;p->supports_streaming=true;return TRANSCRIBE_OK;}
void transcribe_session_params_init(transcribe_session_params* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_session_init(transcribe_model*,const transcribe_session_params* p,transcribe_session** out){
 fixture::check(p->struct_size==sizeof(*p)&&p->n_threads==2);*out=nullptr;if(fixture::failSession)return TRANSCRIBE_ERR_OOM;
 *out=new transcribe_session;++fixture::sessions;return TRANSCRIBE_OK;}
void transcribe_session_free(transcribe_session* p){if(p){--fixture::sessions;delete p;}}
void transcribe_run_params_init(transcribe_run_params* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_run(transcribe_session* p,const float*,int,const transcribe_run_params* opts){
 ++fixture::calls;if(fixture::failRun)return TRANSCRIBE_ERR_BACKEND;p->text="مرحبا Hello.";p->language=opts->language?opts->language:"ar";p->truncated=fixture::truncated;return TRANSCRIBE_OK;}
bool transcribe_was_truncated(const transcribe_session* p){return p->truncated;}
const char* transcribe_full_text(const transcribe_session* p){return p->text.c_str();}
const char* transcribe_detected_language(const transcribe_session* p){return p->language.c_str();}
void transcribe_stream_reset(transcribe_session* p){p->text.clear();p->language.clear();p->samples=p->lastDecode=0;p->truncated=false;}
void transcribe_stream_params_init(transcribe_stream_params* p){*p={};p->struct_size=sizeof(*p);}
void transcribe_voxtral_realtime_stream_ext_init(transcribe_voxtral_realtime_stream_ext* p){*p={};p->ext.size=sizeof(*p);p->ext.kind=TRANSCRIBE_EXT_KIND_VOXTRAL_REALTIME_STREAM;}
bool transcribe_model_accepts_ext_kind(const transcribe_model*,transcribe_ext_slot,uint32_t kind){return kind==TRANSCRIBE_EXT_KIND_VOXTRAL_REALTIME_STREAM;}
transcribe_status transcribe_stream_begin(transcribe_session*,const transcribe_run_params* p,const transcribe_stream_params* s){fixture::check(!p->language&&s->family);return TRANSCRIBE_OK;}
void transcribe_stream_update_init(transcribe_stream_update* p){*p={};p->struct_size=sizeof(*p);}
transcribe_status transcribe_stream_feed(transcribe_session* p,const float*,int n,transcribe_stream_update* out){
 if(fixture::failRun)return TRANSCRIBE_ERR_BACKEND;
 p->samples+=n;
 out->result_changed=p->samples-p->lastDecode>=8000;
 if(out->result_changed){p->lastDecode=p->samples;p->text="مرحبا Hello.";p->language="ar";}return TRANSCRIBE_OK;}
transcribe_status transcribe_stream_finalize(transcribe_session* p,transcribe_stream_update*){
 if(fixture::failRun)return TRANSCRIBE_ERR_BACKEND;
 p->text="مرحبا Hello.";p->language="ar";p->truncated=fixture::truncated;return TRANSCRIBE_OK;}
}
HearthSpeechConfig config(const char* lang="ar"){return {sizeof(HearthSpeechConfig),"fixture.gguf","","","","",lang,2,3,1000,200,-45,HEARTH_TRANSCRIBE_ACCELERATION,""};}
HearthSpeechBacklogStats stats(const stt::speech::SpeechNativeSession& s) {
    HearthSpeechBacklogStats out{}; fixture::check(s.backlog(out)); return out;
}
int main(){using namespace fixture;using namespace stt::speech;std::vector<float> audio(16000,.25f);
 const HearthSpeechBacklogStatsFn statsFn = hearth_speech_backlog_stats_v1;
 const auto& c=*hearth_cohere_backend_v1();
 {SpeechNativeSession s(c,config(),statsFn);check(models==1&&sessions==1);check(s.executionInfo().find("primary compute: " HEARTH_TRANSCRIBE_ACCELERATION)!=std::string::npos);
 std::string out=s.push(audio.data(),16000,0);out+=s.finish();check(out.find("Hello.")!=std::string::npos);
 const auto drained=stats(s);check(drained.pending_samples==0);check(drained.decoded_samples==16000);check(drained.dropped_samples==0);check(drained.decode_failures==0);
 s.reset();out=s.push(audio.data(),8000,0);out+=s.finish();check(out.find("\"final\":true")!=std::string::npos);}
 check(models==0&&sessions==0);
 {check(fixture::logCallback!=nullptr);
  check(fixture::logUserdata==nullptr);
  const std::string warning="ggml_vulkan: Vulkan0: vkGetDeviceProcAddr(vkGetBufferDeviceAddress) is null, disabling buffer device address";
  warnings.clear();
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,warning.c_str(),fixture::logUserdata);
  check(warnings=="Vulkan entry point unavailable, disabling buffer device address");
  warnings.clear();
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,nullptr,fixture::logUserdata);
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_INFO,warning.c_str(),fixture::logUserdata);
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,"cannot memory-map /private/model.gguf",fixture::logUserdata);
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,(warning+"\nprivate metadata").c_str(),fixture::logUserdata);
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,("ggml_vulkan: Vulkan/secret"+warning.substr(20)).c_str(),fixture::logUserdata);
  check(warnings.empty());
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_ERROR,"engine detail",fixture::logUserdata);
  check(stt::speech::expansion::engineError=="engine detail");
  fixture::logCallback(TRANSCRIBE_LOG_LEVEL_WARN,"second warning",fixture::logUserdata);
  check(stt::speech::expansion::engineError=="engine detail");
  check(warnings.empty());
  stt::speech::expansion::engineError.clear();}
 fails([&]{SpeechNativeSession s(c,config("auto"));},"requires ar or en");
 badVariant=true;fails([&]{SpeechNativeSession s(c,config());},"architecture/variant mismatch");badVariant=false;check(models==0&&sessions==0);
 failLoad=true;fails([&]{SpeechNativeSession s(c,config());},"fixture engine failure");failLoad=false;
 failSession=true;fails([&]{SpeechNativeSession s(c,config());},"fixture engine failure");failSession=false;check(models==0&&sessions==0);
 {SpeechNativeSession s(c,config(),statsFn);failRun=true;s.push(audio.data(),16000,0);
 auto failedOut=s.finish();check(failedOut.find("\"final\":true")==std::string::npos);
 auto failed=stats(s);check(failed.decode_failures==1);check(std::string(failed.last_error).find("fixture engine failure")!=std::string::npos);
 failRun=false;s.reset();failedOut=s.push(audio.data(),16000,0);failedOut+=s.finish();check(failedOut.find("\"final\":true")!=std::string::npos);}
 {SpeechNativeSession s(c,config(),statsFn);truncated=true;s.push(audio.data(),16000,0);
 auto failedOut=s.finish();check(failedOut.find("\"final\":true")==std::string::npos);
 const auto failed=stats(s);check(failed.decode_failures==1);check(std::string(failed.last_error).find("truncated")!=std::string::npos);truncated=false;}
 if (std::string(HEARTH_TRANSCRIBE_ACCELERATION) == "vulkan") {
  for (const auto& [reported, normalized] : {std::pair{"Vulkan", "vulkan"}, {"Vulkan0", "vulkan0"},
                                            {"Vulkan12", "vulkan12"}, {"vUlKaN9", "vulkan9"}}) {
   backendName = reported;
   {
    SpeechNativeSession s(c, config());
    check(s.executionInfo().find(std::string("primary compute: ") + normalized + " · ") != std::string::npos);
   }
   check(models == 0 && sessions == 0);
  }
  for (const auto& [reported, normalized] : {std::pair{"cpu", "cpu"}, {"VulkanFallback", "vulkanfallback"},
                                            {"Vulkan-1", "vulkan-1"}, {"Vulkan0CPU", "vulkan0cpu"},
                                            {"Vulkan0 ", "vulkan0 "}, {u8"Vulkan\uFF11", u8"vulkan\uFF11"}}) {
   backendName = reported;
   fails([&] { SpeechNativeSession s(c, config()); }, std::string("resolved to ") + normalized + ".");
   check(models == 0 && sessions == 0);
  }
 }
 backendName = "cpu0";
 fails([&] { SpeechNativeSession s(c, config()); }, "resolved to cpu0.");
 backendName.clear();
 check(models == 0 && sessions == 0);
 nextArch="cohere_v2";nextVariant="cohere-transcribe-2.0-nano";
 const auto& v2=*hearth_cohere_v2_backend_v1();
 {SpeechNativeSession s(v2,config("fr"),statsFn);s.push(audio.data(),16000,0);check(s.finish().find("\"language\":\"fr\"")!=std::string::npos);}
 fails([&]{SpeechNativeSession s(v2,config("auto"));},"source declaration");
 auto paired=config("en");paired.encoder="diar.gguf";
 {SpeechNativeSession s(v2,paired,statsFn);check(models==2&&sessions==2);
  for (int pass=0;pass<2;pass++){
   const int before=calls;
   check(s.push(audio.data(),8000,0).find("\"events\":[]")!=std::string::npos);
   // The decode lane is asynchronous, so collect events from every drain in
   // this pass instead of assuming they all arrive in finish().
   auto tail=s.push(audio.data(),8000,8000);
   tail+=s.finish();
   check(tail.find("[S1] ")!=std::string::npos && tail.find("\"audioEndSamples\":8000")!=std::string::npos);
   check(tail.find("[S8] ")!=std::string::npos && tail.find("\"audioEndSamples\":16000")!=std::string::npos);
   check(calls==before+2);
   s.reset();
  }
  failRun=true;fails([&]{s.push(audio.data(),8000,0);},"fixture engine failure");failRun=false;
 }
 check(models==0&&sessions==0);
#ifndef __ANDROID__
 {SpeechNativeSession s(*hearth_cohere_v2_file_backend_v1(),paired);
  auto out=s.push(audio.data(),16000,0);out+=s.finish();
  check(out.find("[S1] ")!=std::string::npos);
  check(out.find("[S8] ")!=std::string::npos);
 }
#endif
 nextVariant="cohere-transcribe-2.0";
 {SpeechNativeSession s(v2,config("en"));auto out=s.push(audio.data(),16000,0);out+=s.finish();check(out.find("Hello.")!=std::string::npos);}
 fails([&]{SpeechNativeSession s(v2,paired);},"architecture/variant mismatch");
 nextVariant="cohere-transcribe-2.0-nano";
 paired.encoder="wrong.gguf";
 fails([&]{SpeechNativeSession s(v2,paired);},"Expected NVIDIA");
 fails([&]{SpeechNativeSession s(v2,config("xx"));},"source declaration");
 badVariant=true;fails([&]{SpeechNativeSession s(v2,config("fr"));},"architecture/variant mismatch");badVariant=false;check(models==0&&sessions==0);
 nextArch="funasr_nano";nextVariant="fun-asr-mlt-nano-2512";
 {SpeechNativeSession s(*hearth_funasr_backend_v1(),config("auto"),statsFn);s.push(audio.data(),16000,0);check(s.finish().find("\"language\":\"ar\"")!=std::string::npos);}
 nextArch="voxtral_realtime";nextVariant="voxtral-mini-4b-realtime-2602";
 {SpeechNativeSession s(*hearth_voxtral_backend_v1(),config("auto"),statsFn);HearthSpeechBacklogStats noStats{};noStats.size=sizeof(noStats);check(!s.backlog(noStats));
 auto part=s.push(audio.data(),8000,0);check(part.find("\"final\":false")!=std::string::npos);auto final=s.push(audio.data(),8000,8000);check(final.find("\"final\":true")!=std::string::npos);check(final.find("\"utteranceId\":1")!=std::string::npos);
 check(s.finish().find("\"events\":[]")!=std::string::npos);s.reset();s.push(audio.data(),8000,0);check(s.finish().find("\"final\":true")!=std::string::npos);}
 {SpeechNativeSession s(*hearth_voxtral_backend_v1(),config("auto"));s.push(audio.data(),8000,0);truncated=true;fails([&]{s.finish();},"truncated");truncated=false;}
 fails([&]{SpeechNativeSession s(*hearth_voxtral_backend_v1(),config("xx"));},"source declaration");
 {SpeechNativeSession s(*hearth_voxtral_backend_v1(),config("ar"));check(s.push(audio.data(),16000,0).find("\"language\":\"ar\"")!=std::string::npos);}
 {SpeechNativeSession s(*hearth_voxtral_backend_v1(),config("auto"));std::vector<float> silence(16000,0);check(s.push(silence.data(),16000,0).find("\"events\":[]")!=std::string::npos);check(s.finish().find("\"events\":[]")!=std::string::npos);}
 check(models==0&&sessions==0);std::cout<<"transcribe_cpp_backend_test (" HEARTH_TRANSCRIBE_ACCELERATION "): "<<checks<<" checks PASS\n";
}
