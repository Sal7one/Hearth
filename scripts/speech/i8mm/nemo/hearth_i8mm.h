#pragma once

#include "ggml-cpu.h"
#include <stdexcept>
#include <string>

// Private ggml CPU API at the pinned NeMo submodule revision.
ggml_backend_buffer_type_t ggml_backend_cpu_repack_buffer_type();

static ggml_backend_buffer_type_t hearth_weight_storage(
    ggml_backend_buffer_type_t base, const std::string &name, const ggml_tensor *t) {
    if (name.rfind("encoder.layers.", 0) != 0) return base;
    const auto dot = name.find('.', sizeof("encoder.layers.") - 1);
    if (dot == std::string::npos) return base;
    const auto suffix = name.substr(dot);
    if (suffix != ".feed_forward1.linear1.weight" && suffix != ".feed_forward1.linear2.weight" &&
        suffix != ".feed_forward2.linear1.weight" && suffix != ".feed_forward2.linear2.weight" &&
        suffix != ".conv.pointwise_conv1.weight" && suffix != ".conv.pointwise_conv2.weight" &&
        suffix != ".self_attn.linear_qkv.weight" && suffix != ".self_attn.linear_out.weight" &&
        suffix != ".self_attn.linear_pos.weight") return base;

    if (base != ggml_backend_cpu_buffer_type() || t->type != GGML_TYPE_Q8_0 ||
        ggml_n_dims(t) != 2 || t->ne[0] % 32 != 0 || t->ne[1] % 4 != 0 ||
        !ggml_cpu_has_neon() || !ggml_cpu_has_matmul_int8())
        throw std::runtime_error("Nemotron I8MM needs CPU Q8_0 projections");
    return ggml_backend_cpu_repack_buffer_type();
}

static void hearth_check_packed_context(ggml_context *ctx) {
    size_t count = 0;
    for (auto *t = ggml_get_first_tensor(ctx); t; t = ggml_get_next_tensor(ctx, t)) {
        if (!t->extra) throw std::runtime_error("Missing Nemotron I8MM tensor kernel");
        ++count;
    }
    if (count != 24 * 9) throw std::runtime_error("Unexpected Nemotron I8MM projection count");
}
