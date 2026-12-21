# Privacy

The app includes no advertising or first-party analytics. Local speech recognition and local
translation process audio on the device. Local models are imported into app storage.
The offline (`foss`) build has no Internet or network-state permission and cannot
start system downloads. Models can still be imported through Android's file picker.

Cloud mode sends captured PCM audio and related transcription configuration to the
provider endpoint you choose, using your API key. Provider retention, pricing and
account policies apply. Optional cloud read-aloud sends caption text to that provider.
Use local mode if you do not want audio sent to a service. Error messages may contain
provider response details; redact these before posting public bug reports.

API keys are encrypted using Android Keystore when available. If Keystore fails,
speech keys can use a weaker app-private file-backed encryption key;
the OpenAI settings UI reports its storage mode. Each key records its own mode.
Batch speech keys are scoped to the selected provider and HTTPS API root.
OpenAI live speech uses the official OpenAI destination. An earlier shared key
with no verified destination is kept locally until you remove it. Enter the
key again for the server you intend to use. The public OpenRouter speech
recognition catalog is queried without a key.
Removing one provider key preserves the encryption material required by other keys. Keys and model files are excluded from
Android backup and device transfer. Clearing app data removes saved credentials.
No credentials are included in this repository. Download requests do not receive
speech provider API keys.

New downloads use an app foreground download service. The app stores the requested
URL (including query parameters in signed links), progress and file metadata locally.
Requests may use mobile data. On Android 10+, new originals are saved under
`Downloads/Hearth/models` or `files`; a folder picker can select another location.
Android 9 requires a chosen folder. Public files remain after uninstalling; installed
models are verified copies in app-private storage. Earlier downloads retain their
original locations and may use Android DownloadManager. Any sharing/export destination
follows its own privacy policy. HTTPS is required for direct download URLs.

Overlay captions and their bounded history are held in memory during the session.
The optional Android speaker-name setting starts off. It uses words in the
transcript to suggest a name for a numbered speaker. The setting persists,
but clearing captions, stopping the session or disabling suggestions clears
the names. Hearth excludes inferred labels from translation, read-aloud,
copied text and saved history. Names spoken aloud remain part of the transcript.

Conversation mode saves original and translated text in a local database excluded from backup;
saving can be disabled, and saved conversations can be deleted or explicitly shared.
No conversation audio is saved. System read-aloud in both captions and conversation
selects installed offline voices only; it does not silently select a different language.
Conversation and Face to face can separately send finalized text to Google Cloud
Translation, Microsoft Azure Translator, DeepL, or a chosen LibreTranslate server.
Choosing local speech does not make a selected cloud text translator local. Setup
labels this explicitly; language discovery contacts the selected server on request.
These new translation keys use a separate Android Keystore AES-GCM key with no
plaintext/file-key fallback. Provider text handling, account limits and charges
apply. No cloud text translator is available in the foss build.
Local benchmarks save results and transcripts locally, with explicit JSON export and Clear history.
Imported benchmark audio is held only in memory and is not copied into the app. Copying text uses Android's
clipboard. The capture notification stays visible and offers Stop. Playback capture
uses MediaProjection consent and microphone permission; microphone capture uses
microphone permission. Camera permission is requested only when you open the camera. No contact or broad media-library permissions are requested.

Caption text and provider response bodies are not written to routine caption logs.
Local troubleshooting stores the most recent speech startup stage, timestamp and
available RAM. The Copy report action includes device/build and Android process-exit
metadata. Optional trace export saves an Android-provided crash/ANR trace, which may
contain process and file-path details, to the destination you choose. No report or
trace is uploaded automatically.

The play build includes the optional Google ML Kit translation SDK. Caption text
is translated on-device. Explicit language-pack downloads contact Google on Wi-Fi;
ML Kit manages its own app-private model files and can collect SDK/device usage
and diagnostic data under Google’s terms. This is distinct from the app’s direct
file downloads. The foss build excludes ML Kit and its native library.
See [ML Kit data disclosure](https://developers.google.com/ml-kit/terms).
Soniox and ElevenLabs are optional cloud providers subject to their own policies;
Soniox integrated translation sends audio through the selected cloud connection.

### Optional providers on phone, Quest and desktop

Selecting Scribe on the phone or in Hearth Quest + streams microphone or
selected phone capture audio to ElevenLabs, including silence and bystanders.
Desktop recognition sends audio clips from the selected input or file. Ask
everyone nearby before starting. Provider charges and retention policies apply.
Translation is a separate choice. ElevenLabs read-aloud sends the text to
synthesize, the selected model, voice and applicable language settings.

Quest + starts with local speech and translation. Its optional **Head aim**
setting uses headset direction to operate Start and Stop. Enabling the setting
does not start a recording. Face follow processes camera frames locally and
discards them. It estimates placement without identifying people. Quest +
keeps provider credentials in memory separately and clears them when you
remove the headset. OpenAI and OpenRouter recognition send short audio
clips. Choosing a text service sends English text to Google, Azure, DeepL
or your LibreTranslate server. Live sends completed lines only when that
service is selected. OpenAI, OpenRouter and ElevenLabs reading voices
receive the text to speak, including new tutor replies if Auto voice is on.
Desktop OpenRouter recognition, translation and reading voice each have a
separate connection. They send audio, translation input or text to speak,
respectively. OpenRouter may route requests to a model provider. The offline
Quest build has no Internet permission. See the [Quest guide](quest/README.md)
and [desktop setup](desktopApp/README.md#elevenlabs-speech-and-voices).

### Android camera translation

Camera translate processes preview frames and imported photos on-device with PaddleOCR.
Camera images and recognized text are held in memory, without an app-created photo
archive or automatic upload. Original imported files remain in the chosen provider.
Leaving the page/app stops analysis and releases models; the camera follows the
page lifecycle. The file picker can import a photo without camera permission.
Optional cloud camera translation sends only recognized text and language settings
to the selected text provider using the same protected connections as Conversation.
Camera defaults to local translation and keeps its provider selection separate.
Copy actions use Android's clipboard. OCR model downloads contact Hugging Face;
those requests contain no saved speech or translation API key.

Typed translation holds its draft in saved activity state and translated output in
memory. Automatic mode sends text after a short typing pause only when a cloud text
translator is selected; the page labels this. Clear removes the draft/result.
Shared Android voices are restricted to installed offline voices. Supertonic
synthesizes locally; its explicit model downloads contact Hugging Face without API
keys. Read-aloud PCM is held in memory and not automatically saved.
Self-hosted voices send selected text, language and voice ID to your configured
HTTPS endpoint. Server operators control retention and model execution. The voice
key uses separate Android Keystore AES-GCM storage, without a weaker fallback;
backup and transfer remain excluded. Reference cloning audio/transcripts are set
on your server, not uploaded by this Android feature. The foss build has no
self-hosted voice connection or download/network delegation.
