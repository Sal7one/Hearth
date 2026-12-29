#pragma once

// Included only in the isolated ARM64 I8MM build of the pinned Cohere v2 loader.
#include "ggml-cpu.h"
#include <sys/mman.h>
#include <unistd.h>

// Private ggml/src/ggml-cpu/repack.h symbol in this static ggml build.
ggml_backend_buffer_type_t ggml_backend_cpu_repack_buffer_type();

namespace transcribe::cohere_v2 {

// The original model is a read-only file mapping. Let Android reclaim the
// interior pages of a projection once its packed copy is ready. Leave partial
// pages (possibly containing other weights) alone, including on 16 KiB phones.
static void release_projection(const ggml_tensor * src, long page) {
    if (page <= 0) return;
    const uintptr_t mask = static_cast<uintptr_t>(page) - 1;
    const uintptr_t addr = reinterpret_cast<uintptr_t>(src->data);
    const uintptr_t start = (addr + mask) & ~mask;
    const uintptr_t end = (addr + ggml_nbytes(src)) & ~mask;
    if (end > start) (void) madvise(reinterpret_cast<void *>(start), end - start, MADV_DONTNEED);
}

static transcribe_status hearth_repack_encoder(CohereV2Model & m) {
    // This specialization is for Nano Q8 only. Decline copies or changed
    // layouts instead of retaining a second full set of anonymous weights.
    constexpr size_t layers = 24;
    constexpr size_t expected_bytes = 376012800;
    if (!ggml_cpu_has_neon() || !ggml_cpu_has_matmul_int8() ||
        m.plan.primary_kind != BackendKind::Cpu || m.weights.blocks.size() != layers)
        return TRANSCRIBE_ERR_BACKEND;

    // pack_weights already aliased adjacent q/k/v and gate/up where possible.
    // Use exactly the active slots consumed by encoder.cpp's ggml_mul_mat.
    std::vector<ggml_tensor **> slots;
    for (auto & b : m.weights.blocks) {
        if (b.attn_qkv_w) slots.push_back(&b.attn_qkv_w);
        else slots.insert(slots.end(), {&b.attn_q_w, &b.attn_k_w, &b.attn_v_w});
        if (b.ff1_gu_w) slots.push_back(&b.ff1_gu_w);
        else slots.insert(slots.end(), {&b.ff1_gate_w, &b.ff1_up_w});
        if (b.ff2_gu_w) slots.push_back(&b.ff2_gu_w);
        else slots.insert(slots.end(), {&b.ff2_gate_w, &b.ff2_up_w});
        slots.insert(slots.end(), {&b.ff1_down_w, &b.ff2_down_w, &b.attn_out_w, &b.conv_pw1_w, &b.conv_pw2_w});
    }
    size_t total = 0;
    for (auto slot : slots) {
        const auto * t = *slot;
        if (!t || !m.weight_storage.is_mapped(t) || !t->data || t->type != GGML_TYPE_Q8_0 ||
            !ggml_is_contiguous(t) || ggml_n_dims(t) != 2 || t->ne[0] % 32 || t->ne[1] % 4 ||
            ggml_nbytes(t) > expected_bytes - total)
            return TRANSCRIBE_ERR_UNSUPPORTED_VARIANT;
        total += ggml_nbytes(t);
    }
    if (total != expected_bytes) return TRANSCRIBE_ERR_UNSUPPORTED_VARIANT;

    // The model owns the new context and buffer even on incomplete loads.
    ggml_init_params ip{};
    ip.no_alloc = true;
    ip.mem_size = (slots.size() + 1) * ggml_tensor_overhead();
    m.i8mm_ctx = ggml_init(ip);
    if (!m.i8mm_ctx) return TRANSCRIBE_ERR_OOM;
    std::vector<ggml_tensor *> packed;
    for (auto slot : slots) {
        auto * dst = ggml_dup_tensor(m.i8mm_ctx, *slot);
        if (!dst) return TRANSCRIBE_ERR_OOM;
        ggml_set_name(dst, ggml_get_name(*slot));
        packed.push_back(dst);
    }
    const auto buft = ggml_backend_cpu_repack_buffer_type();
    if (!buft) return TRANSCRIBE_ERR_BACKEND;
    m.i8mm_buffer = ggml_backend_alloc_ctx_tensors_from_buft(m.i8mm_ctx, buft);
    if (!m.i8mm_buffer) return TRANSCRIBE_ERR_OOM;
    ggml_backend_buffer_set_usage(m.i8mm_buffer, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);

    const long page = sysconf(_SC_PAGESIZE);
    for (size_t i = 0; i < slots.size(); ++i) {
        // A null extra means ggml found no kernel. Its setter requires a
        // complete write, and assumes the kernel pointer is valid.
        if (!packed[i]->extra) return TRANSCRIBE_ERR_BACKEND;
        const auto * src = *slots[i];
        ggml_backend_tensor_set(packed[i], src->data, 0, ggml_nbytes(src));
        release_projection(src, page);
    }
    for (size_t i = 0; i < slots.size(); ++i) *slots[i] = packed[i];
    return TRANSCRIBE_OK;
}

} // namespace transcribe::cohere_v2
