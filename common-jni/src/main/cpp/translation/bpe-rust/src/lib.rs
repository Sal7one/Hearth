//! Narrow, fallible C bridge to Hugging Face's real ByteLevel/BPE tokenizer.
//! Buffers are Rust-owned until hearth_bpe_free_buffer / hearth_bpe_free_ids.
//! The C++ owner serializes lifecycle transitions and retires the tokenizer
//! only after all inference leases finish.
use std::{
    collections::HashSet,
    panic::{catch_unwind, AssertUnwindSafe},
    ptr, slice, str,
};
use tokenizers::Tokenizer;

/// Bounded allowance for loading tokenizer.json model files (e.g. VoxNexus 15.7 MiB).
const MAX_MODEL_JSON_BYTES: usize = 32 * 1024 * 1024;
/// Bounded allowance for ordinary user text inputs (12 KiB).
const MAX_TEXT_INPUT_BYTES: usize = 12 * 1024;
/// Bounded allowance for legacy JSON token-piece arrays in hearth_bpe_decode.
const MAX_DECODE_JSON_BYTES: usize = 64 * 1024;
/// Bounded allowance for single-token vocabulary lookups in hearth_bpe_token_to_id.
const MAX_TOKEN_LOOKUP_BYTES: usize = 256;
/// Maximum number of tokens/IDs accepted by decode functions.
const MAX_DECODE_TOKENS: usize = 1024;

#[repr(C)]
pub struct Buffer {
    pub data: *mut u8,
    pub len: usize,
}

#[repr(C)]
pub struct IdBuffer {
    pub data: *mut u32,
    pub len: usize,
}

pub struct HearthTokenizer {
    tokenizer: Tokenizer,
    special_token_ids: HashSet<u32>,
    literal_special_tokens: bool,
}

unsafe fn write_buffer(out: *mut Buffer, bytes: Vec<u8>) {
    if bytes.is_empty() {
        (*out).data = ptr::null_mut();
        (*out).len = 0;
        return;
    }
    let boxed = bytes.into_boxed_slice();
    (*out).len = boxed.len();
    (*out).data = Box::into_raw(boxed) as *mut u8;
}

unsafe fn write_id_buffer(out: *mut IdBuffer, ids: Vec<u32>) {
    if ids.is_empty() {
        (*out).data = ptr::null_mut();
        (*out).len = 0;
        return;
    }
    let boxed = ids.into_boxed_slice();
    (*out).len = boxed.len();
    (*out).data = Box::into_raw(boxed) as *mut u32;
}

unsafe fn input_bounded<'a>(
    data: *const u8,
    len: usize,
    max_bytes: usize,
    label: &str,
) -> Result<&'a str, String> {
    if data.is_null() || len > max_bytes {
        return Err(format!("Invalid {} buffer (limit {} bytes)", label, max_bytes));
    }
    str::from_utf8(slice::from_raw_parts(data, len))
        .map_err(|_| format!("{} must be valid UTF-8", label))
}

unsafe fn guarded<T>(error: *mut Buffer, run: impl FnOnce() -> Result<T, String>) -> Option<T> {
    if error.is_null() {
        return None;
    }
    *error = Buffer {
        data: ptr::null_mut(),
        len: 0,
    };
    match catch_unwind(AssertUnwindSafe(run)) {
        Ok(Ok(value)) => Some(value),
        Ok(Err(message)) => {
            write_buffer(error, message.into_bytes());
            None
        }
        Err(_) => {
            write_buffer(error, b"Tokenizer operation panicked".to_vec());
            None
        }
    }
}

unsafe fn create_internal(
    data: *const u8,
    len: usize,
    literal_special_tokens: bool,
    error: *mut Buffer,
) -> *mut HearthTokenizer {
    guarded(error, || {
        if len == 0 {
            return Err("Tokenizer model JSON is empty".into());
        }
        let json = input_bounded(data, len, MAX_MODEL_JSON_BYTES, "tokenizer model JSON")?;
        let mut tokenizer = Tokenizer::from_bytes(json.as_bytes()).map_err(|e| e.to_string())?;
        // Publisher JSON may serialize truncation/padding. Long input must be rejected
        // by the session's explicit token limit, never silently truncated.
        tokenizer.with_truncation(None).map_err(|e| e.to_string())?;
        tokenizer.with_padding(None);
        if literal_special_tokens {
            // Treat special-token strings inside user text (e.g. "<eos>", "<src=eng_Latn>",
            // "<tgt=spa_Latn>", "<start_of_turn>") as ordinary literal text rather than
            // emitting control token IDs.
            tokenizer.set_encode_special_tokens(true);
        }
        let special_token_ids: HashSet<u32> = tokenizer
            .get_added_tokens_decoder()
            .into_iter()
            .filter_map(|(id, tok)| if tok.special { Some(id) } else { None })
            .collect();
        Ok(Box::into_raw(Box::new(HearthTokenizer {
            tokenizer,
            special_token_ids,
            literal_special_tokens,
        })))
    })
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_create(
    data: *const u8,
    len: usize,
    error: *mut Buffer,
) -> *mut HearthTokenizer {
    create_internal(data, len, false, error)
}

/// Creates a tokenizer where special-token text in user inputs is split literally
/// instead of emitting control token IDs. Use with hearth_bpe_token_to_id +
/// hearth_bpe_encode_ids + hearth_bpe_decode_ids for structural control-token assembly.
#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_create_literal(
    data: *const u8,
    len: usize,
    error: *mut Buffer,
) -> *mut HearthTokenizer {
    create_internal(data, len, true, error)
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_encode(
    handle: *const HearthTokenizer,
    data: *const u8,
    len: usize,
    output: *mut Buffer,
    error: *mut Buffer,
) -> i32 {
    if output.is_null() {
        return 0;
    }
    *output = Buffer {
        data: ptr::null_mut(),
        len: 0,
    };
    guarded(error, || {
        let holder = handle.as_ref().ok_or("Tokenizer is closed")?;
        let text = input_bounded(data, len, MAX_TEXT_INPUT_BYTES, "tokenizer text input")?;
        let encoded = holder
            .tokenizer
            .encode(text, false)
            .map_err(|e| e.to_string())?;
        let json = serde_json::json!({"ids": encoded.get_ids(), "tokens": encoded.get_tokens()});
        write_buffer(output, serde_json::to_vec(&json).map_err(|e| e.to_string())?);
        Ok(1)
    })
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_decode(
    handle: *const HearthTokenizer,
    data: *const u8,
    len: usize,
    output: *mut Buffer,
    error: *mut Buffer,
) -> i32 {
    if output.is_null() {
        return 0;
    }
    *output = Buffer {
        data: ptr::null_mut(),
        len: 0,
    };
    guarded(error, || {
        let holder = handle.as_ref().ok_or("Tokenizer is closed")?;
        let payload = input_bounded(data, len, MAX_DECODE_JSON_BYTES, "tokenizer decode JSON")?;
        let tokens: Vec<String> = serde_json::from_str(payload).map_err(|e| e.to_string())?;
        if tokens.len() > MAX_DECODE_TOKENS {
            return Err("Tokenizer output exceeds token limit".into());
        }
        let ids: Vec<u32> = tokens
            .iter()
            .map(|t| {
                holder
                    .tokenizer
                    .token_to_id(t)
                    .ok_or_else(|| "Model returned a token outside its vocabulary".to_string())
            })
            .collect::<Result<_, _>>()?;
        let text = holder
            .tokenizer
            .decode(&ids, true)
            .map_err(|e| e.to_string())?;
        write_buffer(output, text.into_bytes());
        Ok(1)
    })
    .unwrap_or(0)
}

/// Looks up a single vocabulary or special token ID by exact token string.
/// Returns 1 and writes *out_id on success; returns 0 with error if missing.
#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_token_to_id(
    handle: *const HearthTokenizer,
    data: *const u8,
    len: usize,
    out_id: *mut u32,
    error: *mut Buffer,
) -> i32 {
    if out_id.is_null() {
        return 0;
    }
    guarded(error, || {
        let holder = handle.as_ref().ok_or("Tokenizer is closed")?;
        if len == 0 {
            return Err("Token lookup string is empty".into());
        }
        let token = input_bounded(data, len, MAX_TOKEN_LOOKUP_BYTES, "token lookup")?;
        let id = holder
            .tokenizer
            .token_to_id(token)
            .ok_or_else(|| format!("Token not found in tokenizer vocabulary: {}", token))?;
        *out_id = id;
        Ok(1)
    })
    .unwrap_or(0)
}

/// Encodes bounded UTF-8 user text directly into u32 token IDs without JSON overhead.
/// Guarantees no special control token ID is injected by user text.
#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_encode_ids(
    handle: *const HearthTokenizer,
    data: *const u8,
    len: usize,
    output: *mut IdBuffer,
    error: *mut Buffer,
) -> i32 {
    if output.is_null() {
        return 0;
    }
    *output = IdBuffer {
        data: ptr::null_mut(),
        len: 0,
    };
    guarded(error, || {
        let holder = handle.as_ref().ok_or("Tokenizer is closed")?;
        let text = input_bounded(data, len, MAX_TEXT_INPUT_BYTES, "tokenizer text input")?;
        let encoded = holder
            .tokenizer
            .encode(text, false)
            .map_err(|e| e.to_string())?;
        let ids = encoded.get_ids();
        // Defense in depth: even beyond set_encode_special_tokens(true), refuse to
        // emit any special control token ID from ordinary user text.
        if let Some(injected) = ids.iter().find(|id| holder.special_token_ids.contains(id)) {
            let mode_hint = if holder.literal_special_tokens {
                "BPE model emitted a special token ID"
            } else {
                "tokenizer was not created with literal special-token mode"
            };
            return Err(format!(
                "Special token injection blocked (id={}; {})",
                injected, mode_hint
            ));
        }
        write_id_buffer(output, ids.to_vec());
        Ok(1)
    })
    .unwrap_or(0)
}

/// Decodes a slice of u32 token IDs directly to UTF-8 text without JSON overhead.
#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_decode_ids(
    handle: *const HearthTokenizer,
    ids: *const u32,
    len: usize,
    skip_special_tokens: i32,
    output: *mut Buffer,
    error: *mut Buffer,
) -> i32 {
    if output.is_null() {
        return 0;
    }
    *output = Buffer {
        data: ptr::null_mut(),
        len: 0,
    };
    guarded(error, || {
        let holder = handle.as_ref().ok_or("Tokenizer is closed")?;
        if len > MAX_DECODE_TOKENS {
            return Err("Tokenizer output exceeds token limit".into());
        }
        if len == 0 {
            return Ok(1);
        }
        if ids.is_null() {
            return Err("Invalid token ID buffer".into());
        }
        let id_slice = slice::from_raw_parts(ids, len);
        for &id in id_slice {
            if holder.tokenizer.id_to_token(id).is_none() {
                return Err(format!(
                    "Model returned a token ID outside its vocabulary: {}",
                    id
                ));
            }
        }
        let text = holder
            .tokenizer
            .decode(id_slice, skip_special_tokens != 0)
            .map_err(|e| e.to_string())?;
        write_buffer(output, text.into_bytes());
        Ok(1)
    })
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_destroy(handle: *mut HearthTokenizer) {
    if !handle.is_null() {
        drop(Box::from_raw(handle));
    }
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_free_buffer(buffer: Buffer) {
    if !buffer.data.is_null() {
        drop(Box::from_raw(ptr::slice_from_raw_parts_mut(
            buffer.data,
            buffer.len,
        )));
    }
}

#[no_mangle]
pub unsafe extern "C" fn hearth_bpe_free_ids(buffer: IdBuffer) {
    if !buffer.data.is_null() {
        drop(Box::from_raw(ptr::slice_from_raw_parts_mut(
            buffer.data,
            buffer.len,
        )));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn empty() -> Buffer {
        Buffer {
            data: ptr::null_mut(),
            len: 0,
        }
    }

    fn empty_ids() -> IdBuffer {
        IdBuffer {
            data: ptr::null_mut(),
            len: 0,
        }
    }

    unsafe fn text(buffer: &Buffer) -> String {
        if buffer.data.is_null() {
            String::new()
        } else {
            str::from_utf8(slice::from_raw_parts(buffer.data, buffer.len))
                .unwrap()
                .to_owned()
        }
    }

    unsafe fn id_vec(buffer: &IdBuffer) -> Vec<u32> {
        if buffer.data.is_null() {
            Vec::new()
        } else {
            slice::from_raw_parts(buffer.data, buffer.len).to_vec()
        }
    }

    fn fixture() -> Vec<u8> {
        let mut chars: Vec<char> =
            tokenizers::pre_tokenizers::byte_level::ByteLevel::alphabet()
                .into_iter()
                .collect();
        chars.sort();
        let vocab: serde_json::Map<String, serde_json::Value> = chars
            .iter()
            .enumerate()
            .map(|(i, c)| (c.to_string(), serde_json::json!(i)))
            .collect();
        serde_json::to_vec(&serde_json::json!({
            "version": "1.0",
            "added_tokens": [
                {"id": 256, "content": "<eos>", "single_word": false, "lstrip": false, "rstrip": false, "normalized": false, "special": true},
                {"id": 257, "content": "<bos>", "single_word": false, "lstrip": false, "rstrip": false, "normalized": false, "special": true},
                {"id": 258, "content": "<src=eng_Latn>", "single_word": false, "lstrip": false, "rstrip": false, "normalized": false, "special": true},
                {"id": 259, "content": "<tgt=spa_Latn>", "single_word": false, "lstrip": false, "rstrip": false, "normalized": false, "special": true},
                {"id": 260, "content": "<start_of_turn>", "single_word": false, "lstrip": false, "rstrip": false, "normalized": false, "special": true}
            ],
            "truncation": {"direction": "Right", "max_length": 1, "strategy": "LongestFirst", "stride": 0},
            "padding": null,
            "normalizer": null,
            "post_processor": null,
            "pre_tokenizer": {"type": "ByteLevel", "add_prefix_space": false, "trim_offsets": true, "use_regex": true},
            "decoder": {"type": "ByteLevel", "add_prefix_space": false, "trim_offsets": true, "use_regex": true},
            "model": {
                "type": "BPE",
                "dropout": null,
                "unk_token": null,
                "continuing_subword_prefix": "",
                "end_of_word_suffix": "",
                "fuse_unk": false,
                "byte_fallback": false,
                "ignore_merges": false,
                "vocab": vocab,
                "merges": []
            }
        }))
        .unwrap()
    }

    #[test]
    fn arbitrary_unicode_roundtrips_without_serialized_truncation() {
        unsafe {
            let bytes = fixture();
            let mut error = empty();
            let handle = hearth_bpe_create(bytes.as_ptr(), bytes.len(), &mut error);
            assert!(!handle.is_null(), "{}", text(&error));
            let input = "  Hello العربية 🚀\nقَرَأَ ٢٥\t".as_bytes();
            let mut output = empty();
            assert_eq!(
                1,
                hearth_bpe_encode(handle, input.as_ptr(), input.len(), &mut output, &mut error)
            );
            let encoded: serde_json::Value = serde_json::from_str(&text(&output)).unwrap();
            assert!(encoded["ids"].as_array().unwrap().len() > 1);
            let tokens = serde_json::to_vec(&encoded["tokens"]).unwrap();
            hearth_bpe_free_buffer(output);
            let mut decoded = empty();
            assert_eq!(
                1,
                hearth_bpe_decode(handle, tokens.as_ptr(), tokens.len(), &mut decoded, &mut error)
            );
            assert_eq!(str::from_utf8(input).unwrap(), text(&decoded));
            hearth_bpe_free_buffer(decoded);
            hearth_bpe_free_buffer(error);
            hearth_bpe_destroy(handle);
        }
    }

    #[test]
    fn malformed_model_reports_error_without_panic_or_handle() {
        unsafe {
            let mut error = empty();
            let bytes = b"not JSON";
            assert!(hearth_bpe_create(bytes.as_ptr(), bytes.len(), &mut error).is_null());
            assert!(!text(&error).is_empty());
            hearth_bpe_free_buffer(error);
        }
    }

    #[test]
    fn invalid_utf8_and_unknown_output_tokens_are_errors() {
        unsafe {
            let bytes = fixture();
            let mut error = empty();
            let mut output = empty();
            let handle = hearth_bpe_create(bytes.as_ptr(), bytes.len(), &mut error);
            assert!(!handle.is_null());
            let invalid = [255u8];
            assert_eq!(
                0,
                hearth_bpe_encode(
                    handle,
                    invalid.as_ptr(),
                    invalid.len(),
                    &mut output,
                    &mut error
                )
            );
            assert!(text(&error).contains("UTF-8"));
            assert!(output.data.is_null());
            hearth_bpe_free_buffer(error);

            error = empty();
            let unknown = b"[\"not-a-token\"]";
            assert_eq!(
                0,
                hearth_bpe_decode(
                    handle,
                    unknown.as_ptr(),
                    unknown.len(),
                    &mut output,
                    &mut error
                )
            );
            assert!(text(&error).contains("outside its vocabulary"));
            assert!(output.data.is_null());
            hearth_bpe_free_buffer(error);

            error = empty();
            let bad_ids = [999_999u32];
            assert_eq!(
                0,
                hearth_bpe_decode_ids(
                    handle,
                    bad_ids.as_ptr(),
                    bad_ids.len(),
                    1,
                    &mut output,
                    &mut error
                )
            );
            assert!(text(&error).contains("outside its vocabulary"));
            hearth_bpe_free_buffer(error);

            hearth_bpe_destroy(handle);
        }
    }

    #[test]
    fn size_limits_separate_model_load_from_user_text() {
        unsafe {
            let bytes = fixture();
            let mut error = empty();
            let handle = hearth_bpe_create_literal(bytes.as_ptr(), bytes.len(), &mut error);
            assert!(!handle.is_null(), "{}", text(&error));

            let ok_text = vec![b'a'; MAX_TEXT_INPUT_BYTES];
            let mut ids = empty_ids();
            assert_eq!(
                1,
                hearth_bpe_encode_ids(
                    handle,
                    ok_text.as_ptr(),
                    ok_text.len(),
                    &mut ids,
                    &mut error
                ),
                "{}",
                text(&error)
            );
            assert_eq!(ids.len, MAX_TEXT_INPUT_BYTES);
            hearth_bpe_free_ids(ids);
            hearth_bpe_free_buffer(error);

            let too_big_text = vec![b'a'; MAX_TEXT_INPUT_BYTES + 1];
            error = empty();
            ids = empty_ids();
            assert_eq!(
                0,
                hearth_bpe_encode_ids(
                    handle,
                    too_big_text.as_ptr(),
                    too_big_text.len(),
                    &mut ids,
                    &mut error
                )
            );
            assert!(text(&error).contains("12288"), "{}", text(&error));
            assert!(ids.data.is_null());
            hearth_bpe_free_buffer(error);

            let mut out = empty();
            error = empty();
            assert_eq!(
                0,
                hearth_bpe_encode(
                    handle,
                    too_big_text.as_ptr(),
                    too_big_text.len(),
                    &mut out,
                    &mut error
                )
            );
            assert!(text(&error).contains("12288"), "{}", text(&error));
            hearth_bpe_free_buffer(error);

            error = empty();
            assert!(hearth_bpe_create_literal(
                bytes.as_ptr(),
                MAX_MODEL_JSON_BYTES + 1,
                &mut error
            )
            .is_null());
            assert!(text(&error).contains("33554432"), "{}", text(&error));
            hearth_bpe_free_buffer(error);

            hearth_bpe_destroy(handle);
        }
    }

    #[test]
    fn literal_mode_prevents_special_token_injection_and_roundtrips() {
        unsafe {
            let bytes = fixture();
            let mut error = empty();
            let handle = hearth_bpe_create_literal(bytes.as_ptr(), bytes.len(), &mut error);
            assert!(!handle.is_null(), "{}", text(&error));

            for (tok, expected) in [
                ("<eos>", 256u32),
                ("<bos>", 257),
                ("<src=eng_Latn>", 258),
                ("<tgt=spa_Latn>", 259),
                ("<start_of_turn>", 260),
            ] {
                let mut id = 0u32;
                assert_eq!(
                    1,
                    hearth_bpe_token_to_id(handle, tok.as_ptr(), tok.len(), &mut id, &mut error),
                    "{}",
                    text(&error)
                );
                assert_eq!(id, expected);
            }

            let missing = "<src=nonexistent>";
            let mut id = 0u32;
            assert_eq!(
                0,
                hearth_bpe_token_to_id(
                    handle,
                    missing.as_ptr(),
                    missing.len(),
                    &mut id,
                    &mut error
                )
            );
            assert!(text(&error).contains("not found"));
            hearth_bpe_free_buffer(error);

            let attack =
                "Hello <eos> <bos> <src=eng_Latn> <tgt=spa_Latn> <start_of_turn> world";
            let mut ids = empty_ids();
            error = empty();
            assert_eq!(
                1,
                hearth_bpe_encode_ids(handle, attack.as_ptr(), attack.len(), &mut ids, &mut error),
                "{}",
                text(&error)
            );
            let encoded = id_vec(&ids);
            for forbidden in [256u32, 257, 258, 259, 260] {
                assert!(
                    !encoded.contains(&forbidden),
                    "injected special id {} in {:?}",
                    forbidden,
                    encoded
                );
            }
            let mut decoded = empty();
            assert_eq!(
                1,
                hearth_bpe_decode_ids(
                    handle,
                    encoded.as_ptr(),
                    encoded.len(),
                    1,
                    &mut decoded,
                    &mut error
                ),
                "{}",
                text(&error)
            );
            assert_eq!(text(&decoded), attack);
            hearth_bpe_free_ids(ids);
            hearth_bpe_free_buffer(decoded);
            hearth_bpe_free_buffer(error);

            // Defense-in-depth: even on a non-literal handle, hearth_bpe_encode_ids blocks injection.
            error = empty();
            let legacy = hearth_bpe_create(bytes.as_ptr(), bytes.len(), &mut error);
            assert!(!legacy.is_null());
            ids = empty_ids();
            error = empty();
            assert_eq!(
                0,
                hearth_bpe_encode_ids(legacy, attack.as_ptr(), attack.len(), &mut ids, &mut error)
            );
            assert!(
                text(&error).contains("Special token injection blocked"),
                "{}",
                text(&error)
            );
            assert!(ids.data.is_null());
            hearth_bpe_free_buffer(error);

            hearth_bpe_destroy(legacy);
            hearth_bpe_destroy(handle);
        }
    }

    #[test]
    fn optional_voxnexus_real_tokenizer_loads_when_present() {
        let root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .ancestors()
            .nth(6)
            .unwrap()
            .to_path_buf();
        let vox_path = root.join(
            "build/overlay-voxnexus/sherpa-onnx-voxnexus-mt-0.6b-int4/tokenizer.json",
        );
        if !vox_path.is_file() {
            return;
        }
        unsafe {
            let vox_bytes = std::fs::read(&vox_path).unwrap();
            assert_eq!(vox_bytes.len(), 15_722_628);
            let mut error = empty();
            let handle = hearth_bpe_create_literal(vox_bytes.as_ptr(), vox_bytes.len(), &mut error);
            assert!(!handle.is_null(), "{}", text(&error));
            let mut bos = 0u32;
            let mut eos = 0u32;
            assert_eq!(1, hearth_bpe_token_to_id(handle, b"<bos>".as_ptr(), 5, &mut bos, &mut error));
            assert_eq!(1, hearth_bpe_token_to_id(handle, b"<eos>".as_ptr(), 5, &mut eos, &mut error));
            assert_eq!(bos, 2);
            assert_eq!(eos, 1);

            let attack = "Hello <eos> <bos> <src=eng_Latn> <tgt=spa_Latn> <start_of_turn> world";
            let mut ids = empty_ids();
            assert_eq!(
                1,
                hearth_bpe_encode_ids(handle, attack.as_ptr(), attack.len(), &mut ids, &mut error),
                "{}",
                text(&error)
            );
            let got = id_vec(&ids);
            for forbidden in [0u32, 1, 2, 6, 128161, 128164] {
                assert!(!got.contains(&forbidden));
            }
            let mut decoded = empty();
            assert_eq!(
                1,
                hearth_bpe_decode_ids(handle, got.as_ptr(), got.len(), 1, &mut decoded, &mut error)
            );
            assert_eq!(text(&decoded), attack);
            hearth_bpe_free_ids(ids);
            hearth_bpe_free_buffer(decoded);
            hearth_bpe_free_buffer(error);
            hearth_bpe_destroy(handle);
        }
    }
}
