//! HearthSpeechBackend ABI v2. See common-jni/src/main/cpp/speech/backend_abi.h.
//!
//! Each handle is private to the native session. The caller serializes access,
//! owns all input buffers and copies result strings before the next read.
mod engine;
#[cfg(test)]
mod tests;

use engine::{Command, Worker};
use std::cell::RefCell;
use std::collections::VecDeque;
use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::{ptr, slice};
use tinyasr::{Event, Word};

#[repr(C)]
struct Config {
    size: u32,
    model: *const c_char,
    conv_frontend: *const c_char,
    encoder: *const c_char,
    decoder: *const c_char,
    tokenizer: *const c_char,
    language: *const c_char,
    num_threads: i32,
    right_context: i32,
    max_utterance_ms: i32,
    silence_ms: i32,
    silence_threshold_db: f32,
    acceleration: *const c_char,
    gpu_cache_directory: *const c_char,
}

#[repr(C)]
struct Transcript {
    size: u32,
    text: *const c_char,
    language: *const c_char,
    is_final: i32,
    audio_end_samples: i64,
}

#[repr(C)]
pub struct Backend {
    abi_version: u32,
    size: u32,
    id: *const c_char,
    revision: *const c_char,
    create: unsafe extern "C" fn(*const Config, *mut *mut c_void) -> c_int,
    destroy: unsafe extern "C" fn(*mut c_void),
    push: unsafe extern "C" fn(*mut c_void, *const f32, usize) -> c_int,
    next: unsafe extern "C" fn(*mut c_void, *mut Transcript, *mut c_int) -> c_int,
    finish: unsafe extern "C" fn(*mut c_void) -> c_int,
    reset: unsafe extern "C" fn(*mut c_void) -> c_int,
    last_error: extern "C" fn() -> *const c_char,
    execution_info: unsafe extern "C" fn(*mut c_void) -> *const c_char,
}

// All pointers in the immutable table refer to static C strings and functions.
unsafe impl Sync for Backend {}

#[unsafe(no_mangle)]
pub extern "C" fn hearth_speech_backend_v1() -> *const Backend {
    static API: Backend = Backend {
        abi_version: 2,
        size: size_of::<Backend>() as u32,
        id: c"tinyasr".as_ptr(),
        revision: c"39021c5372df3d311c9968583c60331e03ab097b".as_ptr(),
        create,
        destroy,
        push,
        next,
        finish,
        reset,
        last_error,
        execution_info,
    };
    &API
}

thread_local! {
    static ERROR: RefCell<CString> = RefCell::new(CString::default());
}

extern "C" fn last_error() -> *const c_char {
    ERROR.with(|error| error.borrow().as_ptr())
}

fn call(operation: impl FnOnce() -> Result<(), String>) -> c_int {
    let failure = match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(Ok(())) => return 0,
        Ok(Err(message)) => message,
        Err(_) => "TinyASR runtime panic".into(),
    };
    ERROR.with(|error| {
        *error.borrow_mut() =
            CString::new(failure).unwrap_or_else(|_| c"TinyASR runtime error".to_owned())
    });
    1
}

struct Caption {
    text: CString,
    is_final: bool,
    samples: i64,
}

#[derive(Default)]
struct Output {
    pending: VecDeque<Caption>,
    current: Option<Caption>,
    draft_visible: bool,
}

impl Output {
    fn append(&mut self, events: Vec<Event>, samples: i64) -> Result<(), String> {
        for event in events {
            let (words, is_final) = match event {
                Event::Commit(words) => (words, true),
                Event::Partial { mut open, tail } => {
                    open.extend(tail);
                    (open, false)
                }
                Event::Eou { .. } => continue,
                // We never install tinypar. Replacing committed words isn't
                // representable in this ABI, so don't append them a second time.
                Event::Replace(_) => return Err("TinyASR unexpectedly replaced final words".into()),
            };
            // A later update or commit supersedes only the undelivered draft.
            if self.pending.back().is_some_and(|item| !item.is_final) {
                self.pending.pop_back();
            }
            let mut text = String::new();
            for Word {
                text: part, join, ..
            } in words
            {
                if !text.is_empty() && !join {
                    text.push(' ');
                }
                text.push_str(&part);
                if text.len() > 32768 {
                    return Err("TinyASR transcript exceeds Hearth's limit".into());
                }
            }
            if text.is_empty() && (is_final || !self.draft_visible || !self.pending.is_empty()) {
                continue;
            }
            if self.pending.len() >= 64 {
                return Err("Drain TinyASR results before sending more audio".into());
            }
            self.pending.push_back(Caption {
                text: CString::new(text).map_err(|_| "TinyASR transcript contains NUL")?,
                is_final,
                samples,
            });
        }
        Ok(())
    }

    fn finish(&mut self, events: Vec<Event>, samples: i64) -> Result<(), String> {
        self.append(events, samples)?;
        if self.pending.back().is_some_and(|item| !item.is_final) {
            self.pending.pop_back();
        }
        // A draft can be withdrawn by the final VAD pass. Clear only a draft
        // that the caller actually saw, never promote a guess to final speech.
        if self.draft_visible && self.pending.is_empty() {
            self.pending.push_back(Caption {
                text: CString::default(),
                is_final: true,
                samples,
            });
        }
        Ok(())
    }
}

struct Handle {
    worker: Worker,
    language: CString,
    info: CString,
    output: Output,
    samples: i64,
    finished: bool,
}

// SAFETY: the C caller supplies NUL-terminated UTF-8 strings valid for
// this call. Copy before returning or transferring to the decoding thread.
unsafe fn required(value: *const c_char, name: &str) -> Result<String, String> {
    if !value.is_null() {
        let bytes = unsafe { CStr::from_ptr(value) };
        if let Ok(text) = bytes.to_str()
            && !text.is_empty()
            && text.len() <= 4096
        {
            return Ok(text.to_owned());
        }
    }
    Err(format!("Missing or invalid TinyASR {name}"))
}

unsafe extern "C" fn create(config: *const Config, out: *mut *mut c_void) -> c_int {
    call(|| {
        if out.is_null() {
            return Err("Missing TinyASR output".into());
        }
        unsafe { out.write(ptr::null_mut()) };
        if config.is_null() || unsafe { (*config).size } != size_of::<Config>() as u32 {
            return Err("Invalid TinyASR configuration size".into());
        }
        let config = unsafe { &*config };
        if unsafe { required(config.acceleration, "acceleration") }? != "cpu" {
            return Err("TinyASR supports CPU execution only".into());
        }
        if !(1..=32).contains(&config.num_threads) {
            return Err("TinyASR requires 1 to 32 CPU threads".into());
        }
        let language = unsafe { required(config.language, "source language") }?;
        if language.len() > 32
            || language.eq_ignore_ascii_case("auto")
            || language.contains(char::is_whitespace)
        {
            return Err("Select one spoken language for TinyASR".into());
        }
        let worker = Worker::open(
            unsafe { required(config.model, "model path") }?,
            unsafe { required(config.conv_frontend, "VAD path") }?,
            language.clone(),
            config.num_threads as usize,
        )?;
        let handle = Box::new(Handle {
            worker,
            language: CString::new(language).map_err(|_| "Invalid TinyASR language")?,
            info: CString::new(format!(
                "CPU · TinyASR INT4 · {} threads · Silero VAD",
                config.num_threads
            ))
            .map_err(|_| "Invalid TinyASR execution info")?,
            output: Output::default(),
            samples: 0,
            finished: false,
        });
        unsafe { out.write(Box::into_raw(handle).cast()) };
        Ok(())
    })
}

unsafe extern "C" fn destroy(handle: *mut c_void) {
    if !handle.is_null() {
        // Every successful create transfers ownership of exactly one Handle.
        let _ = call(|| {
            drop(unsafe { Box::from_raw(handle.cast::<Handle>()) });
            Ok(())
        });
    }
}

unsafe extern "C" fn execution_info(handle: *mut c_void) -> *const c_char {
    unsafe { handle.cast::<Handle>().as_ref() }
        .map_or(ptr::null(), |instance| instance.info.as_ptr())
}

// The owning session serializes calls, including destruction. Never expose a
// Rust reference to a handle outside the duration of an ABI operation.
unsafe fn with_handle(
    handle: *mut c_void,
    operation: impl FnOnce(&mut Handle) -> Result<(), String>,
) -> c_int {
    call(|| {
        operation(unsafe { handle.cast::<Handle>().as_mut() }.ok_or("Missing TinyASR session")?)
    })
}

unsafe extern "C" fn push(handle: *mut c_void, pcm: *const f32, n: usize) -> c_int {
    unsafe {
        with_handle(handle, |state| {
            if state.finished {
                return Err("TinyASR requires reset after finish".into());
            }
            if pcm.is_null() || !(1..=16000).contains(&n) {
                return Err("TinyASR requires 1 to 16000 mono samples".into());
            }
            let samples = slice::from_raw_parts(pcm, n);
            if !samples.iter().all(|s| (-1.0..=1.0).contains(s)) {
                return Err("TinyASR requires normalized finite PCM".into());
            }
            let end = state
                .samples
                .checked_add(n as i64)
                .ok_or("TinyASR sample count overflow")?;
            let events = state.worker.request(Command::Push(samples.to_vec()))?;
            state.samples = end;
            state.output.append(events, end)
        })
    }
}

unsafe extern "C" fn finish(handle: *mut c_void) -> c_int {
    unsafe {
        with_handle(handle, |state| {
            if state.finished {
                return Err("TinyASR input already finished".into());
            }
            state.finished = true;
            let events = state.worker.request(Command::Finish)?;
            state.output.finish(events, state.samples)
        })
    }
}

unsafe extern "C" fn reset(handle: *mut c_void) -> c_int {
    unsafe {
        with_handle(handle, |state| {
            state.worker.request(Command::Reset)?;
            state.output = Output::default();
            state.samples = 0;
            state.finished = false;
            Ok(())
        })
    }
}

unsafe extern "C" fn next(
    handle: *mut c_void,
    result: *mut Transcript,
    available: *mut c_int,
) -> c_int {
    unsafe {
        with_handle(handle, |state| {
            if available.is_null()
                || result.is_null()
                || (*result).size != size_of::<Transcript>() as u32
            {
                return Err("Invalid TinyASR result buffer".into());
            }
            state.output.current = state.output.pending.pop_front();
            *available = i32::from(state.output.current.is_some());
            if let Some(item) = &state.output.current {
                state.output.draft_visible = !item.is_final;
                *result = Transcript {
                    size: size_of::<Transcript>() as u32,
                    text: item.text.as_ptr(),
                    language: state.language.as_ptr(),
                    is_final: i32::from(item.is_final),
                    audio_end_samples: item.samples,
                };
            }
            Ok(())
        })
    }
}
