struct VoskModel {};
struct VoskRecognizer {};
extern "C" {
VoskModel* vosk_model_new(const char*) { return new VoskModel; }
void vosk_model_free(VoskModel* model) { delete model; }
VoskRecognizer* vosk_recognizer_new(VoskModel*, float) { return new VoskRecognizer; }
void vosk_recognizer_free(VoskRecognizer* recognizer) { delete recognizer; }
int vosk_recognizer_accept_waveform(VoskRecognizer* recognizer, const char* data, int length) { return length; }
// The first sample of each test frame selects a Vosk accept result.
int vosk_recognizer_accept_waveform_s(VoskRecognizer*, const short* data, int length) { return length ? data[0] : 0; }
int vosk_recognizer_accept_waveform_f(VoskRecognizer*, const float* data, int length) { return length ? int(data[0]) : 0; }
const char* vosk_recognizer_result(VoskRecognizer*) { return R"({"text":"hello"})"; }
const char* vosk_recognizer_partial_result(VoskRecognizer*) { return R"({"partial":"draft"})"; }
const char* vosk_recognizer_final_result(VoskRecognizer*) { return R"({"text":"tail"})"; }
void vosk_recognizer_reset(VoskRecognizer* recognizer) {  }
void vosk_set_log_level(int log_level) {  }
}
