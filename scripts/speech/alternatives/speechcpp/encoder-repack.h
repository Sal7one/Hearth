#pragma once

#include "ggml-backend.h"
#include "ggml-cpu.h"
#include <cstdio>
#include <stdexcept>
#include <string>

// Private API from the pinned ggml/src/ggml-cpu/repack.h, linked statically.
ggml_backend_buffer_type_t ggml_backend_cpu_repack_buffer_type();

// Only pack the encoder projections used directly by ggml_mul_mat. Embeddings,
// convolutions with spatial kernels, attention caches and decoder weights keep
// the normal CPU layout. The packed setter must receive a complete tensor.
static ggml_backend_buffer_type_t encoder_storage(ggml_backend_t backend, const std::string& arch,
                                                   const ggml_tensor* tensor, size_t maxWrite) {
    const std::string name = ggml_get_name(tensor);
    const bool encoder = (arch == "cohere-transcribe" && name.rfind("enc.blk.", 0) == 0) ||
                         (arch == "fastconformer" && name.rfind("blk.", 0) == 0);
    const bool projection = name.find(".ff") != std::string::npos ||
                            name.find(".attn_") != std::string::npos ||
                            name.find(".conv_pw") != std::string::npos;
    if (encoder && projection && tensor->type == GGML_TYPE_Q8_0 && ggml_n_dims(tensor) == 2 &&
        tensor->ne[1] % 4 == 0 && ggml_nbytes(tensor) <= maxWrite &&
        ggml_backend_dev_type(ggml_backend_get_device(backend)) == GGML_BACKEND_DEVICE_TYPE_CPU)
        return ggml_backend_cpu_repack_buffer_type();
    return ggml_backend_get_default_buffer_type(backend);
}

static void verify_repack(ggml_context* context) {
    if (!ggml_cpu_has_neon() || !ggml_cpu_has_matmul_int8())
        throw std::runtime_error("ggml did not enable I8MM");
    size_t count = 0, bytes = 0;
    for (auto* t = ggml_get_first_tensor(context); t; t = ggml_get_next_tensor(context, t)) {
        if (!t->extra) throw std::runtime_error("Missing packed Q8 kernel");
        ++count;
        bytes += ggml_nbytes(t);
    }
    std::fprintf(stderr, "cpu=I8MM repacked_tensors=%zu repacked_bytes=%zu\n", count, bytes);
}
