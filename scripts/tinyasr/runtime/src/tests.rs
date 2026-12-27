use super::*;
use std::path::Path;

fn word(part: &str, join: bool) -> Word {
    Word {
        text: part.into(),
        join,
        start: 0.,
        end: 0.1,
    }
}

fn draft(text: &str) -> Event {
    Event::Partial {
        open: vec![],
        tail: vec![word(text, false)],
    }
}

#[test]
fn commit_replaces_only_the_current_draft() {
    let mut output = Output::default();
    output
        .append(vec![draft("first"), draft("updated")], 1600)
        .unwrap();
    assert_eq!(output.pending.len(), 1);
    output
        .append(
            vec![
                Event::Commit(vec![word("你", false), word("好", true)]),
                Event::Partial {
                    open: vec![word("hello", false)],
                    tail: vec![word("there", false)],
                },
            ],
            3200,
        )
        .unwrap();
    assert_eq!(output.pending[0].text, c"你好".to_owned());
    assert!(output.pending[0].is_final);
    assert_eq!(output.pending[1].text, c"hello there".to_owned());
    assert!(!output.pending[1].is_final);
    output
        .finish(
            vec![Event::Commit(vec![word("final!", false)]), draft("")],
            5000,
        )
        .unwrap();
    assert_eq!(output.pending.len(), 2);
    assert_eq!(output.pending[1].text, c"final!".to_owned());
    assert!(output.pending[1].is_final);
    assert_eq!(output.pending[1].samples, 5000);
}

#[test]
fn finish_clears_a_withdrawn_draft_without_inventing_speech() {
    let mut output = Output::default();
    output.finish(vec![draft("")], 1600).unwrap();
    assert!(output.pending.is_empty());
    output.draft_visible = true;
    output.finish(vec![draft("")], 3200).unwrap();
    assert_eq!(output.pending.len(), 1);
    assert!(output.pending[0].is_final && output.pending[0].text.is_empty());
}

#[test]
fn output_errors_are_explicit_and_bounded() {
    let mut output = Output::default();
    for _ in 0..64 {
        output
            .append(vec![Event::Commit(vec![word("one", false)])], 10)
            .unwrap();
    }
    assert!(output.append(vec![draft("overflow")], 10).is_err());
    assert!(
        Output::default()
            .append(vec![draft("bad\0data")], 10)
            .is_err()
    );
    assert!(
        Output::default()
            .append(vec![draft(&"x".repeat(32769))], 10)
            .is_err()
    );
    assert!(
        Output::default()
            .append(vec![Event::Replace(vec![])], 10)
            .is_err()
    );
}

#[test]
fn ffi_identity_and_invalid_inputs() {
    unsafe {
        let api = &*hearth_speech_backend_v1();
        assert_eq!(api.abi_version, 2);
        assert_eq!(CStr::from_ptr(api.id), c"tinyasr");
        if cfg!(target_pointer_width = "64") {
            assert_eq!(api.size, 88);
            assert_eq!(size_of::<Config>(), 96);
            assert_eq!(size_of::<Transcript>(), 40);
        }
        let mut handle = ptr::dangling_mut();
        assert_ne!((api.create)(ptr::null(), &mut handle), 0);
        assert!(handle.is_null());
        assert!(!CStr::from_ptr((api.last_error)()).is_empty());
        assert_ne!((api.finish)(handle), 0);
        (api.destroy)(handle);
    }
}

// Run with cargo test --release -- --include-ignored after downloading the
// pinned models. Only the repository's English FLEURS fixture is decoded.
#[test]
#[ignore = "requires build/tinyasr/models/{en-es-it-pt.tzf.gz,silero_vad.onnx.gz}"]
fn pinned_models_stream_real_speech_and_reset() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..");
    let pack = |name: &str| {
        CString::new(
            root.join("build/tinyasr/models")
                .join(name)
                .to_str()
                .unwrap(),
        )
        .unwrap()
    };
    let asr = pack("en-es-it-pt.tzf.gz");
    let vad = pack("silero_vad.onnx.gz");
    let wav = std::fs::read(root.join("app/src/main/assets/benchmark/audio/en/1994.wav")).unwrap();
    let pcm: Vec<f32> = wav[44..]
        .as_chunks::<2>()
        .0
        .iter()
        .map(|b| i16::from_le_bytes(*b) as f32 / 32768.)
        .collect();
    let config = Config {
        size: size_of::<Config>() as u32,
        model: asr.as_ptr(),
        conv_frontend: vad.as_ptr(),
        language: c"en".as_ptr(),
        num_threads: 2,
        acceleration: c"cpu".as_ptr(),
        ..unsafe { std::mem::zeroed() }
    };
    let mut handle = ptr::null_mut();
    unsafe {
        let api = &*hearth_speech_backend_v1();
        let check = |status| assert_eq!(status, 0, "{:?}", CStr::from_ptr((api.last_error)()));
        check((api.create)(&config, &mut handle));
        assert!(!handle.is_null());
        assert!(!CStr::from_ptr((api.execution_info)(handle)).is_empty());
        assert_ne!((api.push)(handle, [f32::NAN].as_ptr(), 1), 0);
        for _ in 0..2 {
            check((api.reset)(handle));
            let mut total = 0;
            let mut previous = 0;
            let mut partial = false;
            let mut finals = Vec::new();
            for chunk in pcm.chunks(1600).chain([&[][..]]) {
                if chunk.is_empty() {
                    check((api.finish)(handle));
                } else {
                    check((api.push)(handle, chunk.as_ptr(), chunk.len()));
                    total += chunk.len() as i64;
                }
                loop {
                    let mut result = Transcript {
                        size: size_of::<Transcript>() as u32,
                        ..std::mem::zeroed()
                    };
                    let mut available = 0;
                    check((api.next)(handle, &mut result, &mut available));
                    if available == 0 {
                        break;
                    }
                    assert!((previous..=total).contains(&result.audio_end_samples));
                    previous = result.audio_end_samples;
                    assert_eq!(CStr::from_ptr(result.language), c"en");
                    let text = CStr::from_ptr(result.text).to_str().unwrap();
                    if result.is_final == 1 {
                        finals.push(text.to_owned());
                    } else {
                        partial |= !text.is_empty();
                    }
                }
            }
            assert!(partial);
            let text = finals.join(" ").to_lowercase();
            assert_eq!(text.matches("portuguese").count(), 1, "{text}");
            assert_ne!((api.finish)(handle), 0);
            assert_ne!((api.push)(handle, pcm.as_ptr(), 1), 0);
        }
        (api.destroy)(handle);
    }
}
