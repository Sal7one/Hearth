#include "paddle_ocr.h"
#include "paddle_input.h"
#include "model_path.h"
#include "../onnx/include/onnxruntime/onnxruntime_c_api.h"
#include <atomic>
#include <array>
#include <mutex>
#include <thread>
#include <utility>

namespace hearth::ocr {
namespace {
const OrtApi* api() { static const OrtApi* a=OrtGetApiBase()->GetApi(ORT_API_VERSION);if(!a)throw std::runtime_error("ONNX Runtime API unavailable for PaddleOCR");return a; }
void check(OrtStatus* status) {if(status){std::string error=api()->GetErrorMessage(status);api()->ReleaseStatus(status);throw std::runtime_error(error);}}
struct Tensor {
    OrtValue* value = nullptr;
    Tensor() = default;
    Tensor(const Tensor&) = delete;
    Tensor(Tensor&& other) noexcept : value(std::exchange(other.value, nullptr)) {}
    ~Tensor() { if (value) api()->ReleaseValue(value); }
};
struct Shape {OrtTensorTypeAndShapeInfo* value=nullptr;~Shape(){if(value)api()->ReleaseTensorTypeAndShapeInfo(value);}};
struct Names {OrtAllocator* allocator=nullptr;char* in=nullptr;char* out=nullptr;~Names(){if(in)allocator->Free(allocator,in);if(out)allocator->Free(allocator,out);}};

struct ImageModel {
    OrtSession* session = nullptr;
    std::string inputName, outputName;
};

struct InferenceOutput {
    Tensor tensor;
    std::array<int64_t, 4> shape{};
    size_t rank = 0;
    const float* data = nullptr;
};
}
struct PaddleOcr::Impl {
    OrtEnv* env=nullptr;OrtSessionOptions* options=nullptr;OrtMemoryInfo* memory=nullptr;OrtRunOptions* run=nullptr;
    ImageModel det, rec;
    PaddleInput inputImage;
    std::mutex mutex;std::atomic<bool> cancelled{false};int classes;
    explicit Impl(int n):classes(n){}
    ~Impl(){if(rec.session)api()->ReleaseSession(rec.session);if(det.session)api()->ReleaseSession(det.session);if(run)api()->ReleaseRunOptions(run);if(memory)api()->ReleaseMemoryInfo(memory);if(options)api()->ReleaseSessionOptions(options);if(env)api()->ReleaseEnv(env);}
    void initialize(const std::string& d,const std::string& r) {
        check(api()->CreateEnv(ORT_LOGGING_LEVEL_ERROR,"hearth-ocr",&env));check(api()->CreateSessionOptions(&options));
        int threads = 2;
#if defined(__APPLE__) && defined(__aarch64__)
        if (std::thread::hardware_concurrency() >= 8) threads = 4;
#endif
        check(api()->SetIntraOpNumThreads(options, threads));check(api()->SetInterOpNumThreads(options,1));
        check(api()->SetSessionGraphOptimizationLevel(options,ORT_ENABLE_ALL));
        // No spinning while the camera is idle; preserve battery between analyses.
        check(api()->AddSessionConfigEntry(options,"session.intra_op.allow_spinning","0"));
        check(api()->CreateCpuMemoryInfo(OrtArenaAllocator,OrtMemTypeDefault,&memory));check(api()->CreateRunOptions(&run));
        openModel(det, d);
        openModel(rec, r);
    }

    void openModel(ImageModel& model, const std::string& path) {
        check(api()->CreateSession(env, nativeModelPath(path).c_str(), options, &model.session));
        size_t inputs = 0;
        check(api()->SessionGetInputCount(model.session, &inputs));
        if (inputs != 1) throw std::runtime_error("PaddleOCR requires one image input");
        Names names;
        check(api()->GetAllocatorWithDefaultOptions(&names.allocator));
        check(api()->SessionGetInputName(model.session, 0, names.allocator, &names.in));
        check(api()->SessionGetOutputName(model.session, 0, names.allocator, &names.out));
        model.inputName = names.in;
        model.outputName = names.out;
    }

    InferenceOutput infer(const ImageModel& model, float* data, int w, int h) {
        if (cancelled.load()) throw std::runtime_error("OCR cancelled");
        Tensor input;
        InferenceOutput output;
        const int64_t shape[]{1, 3, h, w};
        const size_t bytes = static_cast<size_t>(3) * h * w * sizeof(float);
        check(api()->CreateTensorWithDataAsOrtValue(memory, data, bytes, shape, 4,
                                                   ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &input.value));
        const OrtValue* values[]{input.value};
        const char* inputs[]{model.inputName.c_str()};
        const char* outputs[]{model.outputName.c_str()};
        check(api()->Run(model.session, run, inputs, values, 1, outputs, 1, &output.tensor.value));

        Shape info;
        check(api()->GetTensorTypeAndShape(output.tensor.value, &info.value));
        ONNXTensorElementDataType type;
        check(api()->GetTensorElementType(info.value, &type));
        if (type != ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) throw std::runtime_error("OCR output must be float32");
        check(api()->GetDimensionsCount(info.value, &output.rank));
        if (output.rank > output.shape.size()) throw std::runtime_error("Unexpected OCR output rank");
        check(api()->GetDimensions(info.value, output.shape.data(), output.rank));
        size_t count;
        check(api()->GetTensorShapeElementCount(info.value, &count));
        if (count > 50000000) throw std::runtime_error("OCR output exceeds memory bound");
        void* buffer = nullptr;
        check(api()->GetTensorMutableData(output.tensor.value, &buffer));
        // Keep the OrtValue alive while geometry/CTC read its storage.
        output.data = static_cast<const float*>(buffer);
        return output;
    }
};
PaddleOcr::PaddleOcr(const std::string& d,const std::string& r,int classes):impl(std::make_unique<Impl>(classes)){if(classes<2||classes>30000)throw std::invalid_argument("Invalid OCR dictionary size");impl->initialize(d,r);}
PaddleOcr::~PaddleOcr()=default;
void PaddleOcr::cancel(){impl->cancelled.store(true);if(impl->run){auto status=api()->RunOptionsSetTerminate(impl->run);if(status)api()->ReleaseStatus(status);}}
std::vector<Line> PaddleOcr::recognize(const uint32_t* pixels,int width,int height,int maxSide) {
    std::lock_guard<std::mutex> lock(impl->mutex);
    if(!pixels||width<1||height<1||width>2048||height>2048||maxSide<320||maxSide>960)throw std::invalid_argument("OCR image must be at most 2048 pixels per side");
    float scale=std::min(1.f,float(maxSide)/std::max(width,height));
    int w=std::max(32,int(std::round(width*scale/32))*32),h=std::max(32,int(std::round(height*scale/32))*32);
    std::vector<Box> boxes;
    int detectorWidth, detectorHeight;
    {
        auto* input = impl->inputImage.prepare(pixels, width, height, {0,0,width,height,1}, w, h, w, true);
        const auto probabilities = impl->infer(impl->det, input, w, h);
        const auto& shape = probabilities.shape;
        if (probabilities.rank != 4 || shape[0] != 1 || shape[1] != 1 || shape[2] < 1 ||
            shape[2] > 2048 || shape[3] < 1 || shape[3] > 2048) {
            throw std::runtime_error("Unsupported PaddleOCR detector output");
        }
        detectorWidth = static_cast<int>(shape[3]);
        detectorHeight = static_cast<int>(shape[2]);
        boxes = regions(probabilities.data, detectorWidth, detectorHeight);
    }
    std::vector<Line> lines;
    for(auto box:boxes) {
        float sx=float(width)/detectorWidth,sy=float(height)/detectorHeight;
        int x=int(box.x*sx),y=int(box.y*sy);box={x,y,std::min(width-x,int(std::ceil(box.width*sx))),std::min(height-y,int(std::ceil(box.height*sy))),box.score};
        if(box.height<2||box.width<2)continue;
        int contentWidth=std::clamp(int(std::ceil(48.f*box.width/box.height)),1,1600),rw=std::max(320,contentWidth);
        auto* crop = impl->inputImage.prepare(pixels, width, height, box, rw, 48, contentWidth, false);
        const auto scores = impl->infer(impl->rec, crop, rw, 48);
        const auto& shape = scores.shape;
        if (scores.rank != 3 || shape[0] != 1 || shape[2] != impl->classes) {
            throw std::runtime_error("PaddleOCR recognition model and dictionary do not match");
        }
        auto decoded = ctc(scores.data, static_cast<int>(shape[1]), impl->classes);
        if(!decoded.tokens.empty()&&decoded.confidence>=.5f)lines.push_back({box,std::move(decoded)});
    }
    return lines;
}
}
