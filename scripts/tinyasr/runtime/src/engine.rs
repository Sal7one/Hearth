use flate2::bufread::GzDecoder;
use std::fs::File;
use std::io::{BufRead, BufReader, Read};
use std::sync::mpsc::{self, Receiver, SyncSender};
use std::thread::{self, JoinHandle};
use tinyasr::{Event, Files, Models, Session};

const MIB: u64 = 1024 * 1024;

// The publisher ships a single gzip member per artifact. A GZIP header's
// declared size is not a bound. Limit the actual stream, check the trailer
// through EOF and reject a second member or trailing data.
fn decompress(reader: impl BufRead, limit: u64) -> Result<Vec<u8>, String> {
    let mut decoder = GzDecoder::new(reader);
    let mut bytes = Vec::new();
    decoder
        .by_ref()
        .take(limit + 1)
        .read_to_end(&mut bytes)
        .map_err(|e| e.to_string())?;
    if bytes.is_empty() || bytes.len() as u64 > limit {
        return Err("invalid expanded size".into());
    }
    if !decoder
        .into_inner()
        .fill_buf()
        .map_err(|e| e.to_string())?
        .is_empty()
    {
        return Err("unexpected data after gzip member".into());
    }
    Ok(bytes)
}

fn read_pack(path: &str, label: &str, limit: u64) -> Result<Vec<u8>, String> {
    let file = File::open(path).map_err(|e| format!("Cannot open TinyASR {label}: {e}"))?;
    let size = file.metadata().map_err(|e| e.to_string())?.len();
    if size == 0 || size > limit {
        return Err(format!("Invalid TinyASR {label} size"));
    }
    decompress(BufReader::new(file.take(limit + 1)), limit)
        .map_err(|e| format!("Invalid TinyASR {label}: {e}"))
}

// Session::new otherwise accepts an ambiguous base language and selects
// the first dialect. Match only explicit catalog tags, including scripts.
fn select_language<'a>(codes: &[&'a str], source: &str) -> Result<&'a str, String> {
    let source = source.to_ascii_lowercase();
    let code = match source.as_str() {
        "sr-latn" => "sr_latn",
        "no-bokmal" => "no-Bokmål",
        exact => exact,
    };
    codes
        .iter()
        .copied()
        .find(|lang| lang.eq_ignore_ascii_case(code))
        .ok_or_else(|| {
            format!(
                "Choose a language from this TinyASR pack: {}",
                codes.join(", ")
            )
        })
}

pub enum Command {
    Push(Vec<f32>),
    Finish,
    Reset,
}

type Reply = Result<Vec<Event>, String>;

// Session borrows Models and isn't Send. Keep both together on a single
// worker stack even if JNI calls move between host threads. A rendezvous
// channel and synchronous replies allow only one audio block in flight.
pub struct Worker {
    requests: Option<SyncSender<Command>>,
    responses: Receiver<Reply>,
    thread: Option<JoinHandle<()>>,
}

fn recognize(
    model: &str,
    vad: &str,
    language: &str,
    threads: usize,
    requests: Receiver<Command>,
    responses: &SyncSender<Reply>,
) -> Result<(), String> {
    let mut models = {
        let asr = read_pack(model, "INT4 model", 64 * MIB)?;
        let vad = read_pack(vad, "VAD model", 4 * MIB)?;
        Models::load(Files {
            asr: &asr,
            vad: &vad,
        })
        .map_err(|e| format!("TinyASR model load failed: {e}"))?
    };
    models.set_threads(threads);
    let language = select_language(&models.langs(), language)?;
    let fresh = || Session::new(&models, language, Default::default());
    let mut session = fresh()?;
    // A successful create guarantees an initialized recognizer.
    if responses.send(Ok(Vec::new())).is_err() {
        return Ok(());
    }
    for request in requests {
        let events = match request {
            Command::Push(samples) => session.push(&samples),
            Command::Finish => session.finish(),
            Command::Reset => {
                session = fresh()?;
                Vec::new()
            }
        };
        if responses.send(Ok(events)).is_err() {
            break;
        }
    }
    Ok(())
}

impl Worker {
    pub fn open(
        model: String,
        vad: String,
        language: String,
        threads: usize,
    ) -> Result<Self, String> {
        let (requests, inbox) = mpsc::sync_channel(0);
        let (outbox, responses) = mpsc::sync_channel(1);
        let thread = thread::Builder::new()
            .name("Hearth TinyASR".into())
            .spawn(move || {
                if let Err(error) = recognize(&model, &vad, &language, threads, inbox, &outbox) {
                    let _ = outbox.send(Err(error));
                }
            })
            .map_err(|e| format!("Cannot start TinyASR worker: {e}"))?;
        let worker = Self {
            requests: Some(requests),
            responses,
            thread: Some(thread),
        };
        worker.response()?;
        Ok(worker)
    }

    fn response(&self) -> Reply {
        self.responses
            .recv()
            .map_err(|_| "TinyASR worker terminated unexpectedly")?
    }

    pub fn request(&self, command: Command) -> Reply {
        self.requests
            .as_ref()
            .ok_or("TinyASR worker closed")?
            .send(command)
            .map_err(|_| "TinyASR worker terminated unexpectedly")?;
        self.response()
    }
}

impl Drop for Worker {
    fn drop(&mut self) {
        // Disconnect before joining. No worker may outlive a loaded plugin.
        self.requests.take();
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::{Compression, write::GzEncoder};
    use std::io::Write;

    #[test]
    fn decode_exactly_one_bounded_gzip_member() {
        let mut compressor = GzEncoder::new(Vec::new(), Compression::fast());
        compressor.write_all(b"model").unwrap();
        let bytes = compressor.finish().unwrap();
        assert_eq!(decompress(bytes.as_slice(), 5).unwrap(), b"model");
        assert!(decompress(bytes.as_slice(), 4).is_err());
        assert!(decompress(&bytes[..bytes.len() - 1], 5).is_err());
        assert!(decompress([bytes.clone(), bytes].concat().as_slice(), 10).is_err());
    }

    #[test]
    fn explicit_language_and_script_must_belong_to_pack() {
        let codes = [
            "sr",
            "sr_latn",
            "ku-Sorani",
            "no-Bokmål",
            "ar-Levantine",
            "zh-Hans",
            "uz-Latin-Russian",
        ];
        for (source, expected) in [
            ("sr-latn", "sr_latn"),
            ("no-bokmal", "no-Bokmål"),
            ("AR-LEVANTINE", "ar-Levantine"),
            ("zh-hans", "zh-Hans"),
            ("uz-latin-russian", "uz-Latin-Russian"),
        ] {
            assert_eq!(select_language(&codes, source).unwrap(), expected);
        }
        for invalid in ["", "auto", "ku", "no", "zh", "nl", "sr,zh"] {
            assert!(select_language(&codes, invalid).is_err());
        }
    }
}
