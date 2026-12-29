# Hearth Quest 0.7.0 · build 9

On Quest 3 and 3S you can now choose **Nemotron 3.5 ASR 0.6B Q8** for
English drafts as you speak. **Cohere Nano Q8** gives captions after each
phrase. Both try faster CPU instructions automatically when supported.
The live panel reports the CPU path in use. Local speech and translation
work without an API key. Vosk and SMaLL-100 are still bundled.

- [Quest +](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-connected-debug.apk) supports downloads and optional cloud services.
- [Offline](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/hearth-quest-0.7.0-offline-debug.apk) has no internet permission. Import your model from a file.
- [Checksums](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/SHA256SUMS) · [Bundled model notices](https://github.com/Sal7one/Hearth/releases/download/quest-v0.7.0/MODEL-NOTICES.txt)

Upgrade from 0.6.0 with the same edition. Open **Listen → Presets → On headset
→ Choose speech**. Download or import the verified model, then choose
**Use model → Apply preset**. For English speech with Spanish subtitles,
choose **Español** and **Start live**. [Setup and USB instructions](https://github.com/Sal7one/Hearth/blob/quest-v0.7.0/quest/README.md#live-presets).

These are debug-signed prerelease APKs. Both contain the CPU libraries tested
on a Galaxy S22 Ultra. Model startup took longer there, and Nemotron made
one additional word error. [Phone results](https://github.com/Sal7one/Hearth/blob/quest-v0.7.0/docs/benchmarks/2026-12-29-production-i8mm/README.md)
do not establish headset speed. Live headset testing is still pending.
