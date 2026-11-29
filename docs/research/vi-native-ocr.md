# VI Translator native code and Hearth OCR

Source inspected on November 29, 2026. VI core is at `9b27c3a`, desktop at `4e0c696`, and Android at `9312843`.

| Path | VI Translator | Hearth and the change here |
| --- | --- | --- |
| Desktop capture | Windows Graphics Capture admits frames before mapping and copying. macOS pulls window images through xcap. | Desktop reads selected screen pixels through AWT or a local OBS screenshot. A native capture port needs a capture-latency comparison on the matching OS. [Windows capture](https://github.com/vi-translator/vi-translator-desktop/blob/4e0c696/src-tauri/src/capture_windows.rs#L257-L290) · [macOS capture](https://github.com/vi-translator/vi-translator-desktop/blob/4e0c696/src-tauri/src/capture_xcap.rs#L82-L115) |
| Android capture | The console and capture-card reader reserves one slot before copying the frame for OCR. | Hearth's live projection already checks change and crops before allocating the ARGB input. The same admission idea could reduce conversion work in Hearth's separate CameraX analyzer. [VI reader](https://github.com/vi-translator/vi-translator-android/blob/9312843/app/src/main/kotlin/app/vitranslator/phone/read/Reader.kt#L67-L99) |
| Recognition | Rust prepares two grayscale views and sometimes a third. It calls WinRT OCR, Apple Vision, Tesseract, or the phone's ML Kit OCR. | Hearth shares the Paddle detector and CTC reader across Android and desktop. It now reuses input scratch space and decodes in place while ONNX Runtime owns the output tensor. Apple Silicon with eight or more logical CPUs uses four inference threads. [VI preprocessing](https://github.com/vi-translator/vi-translator-client-core/blob/9b27c3a/src/ocr.rs#L82-L211) · [VI platform adapter](https://github.com/vi-translator/vi-translator-desktop/blob/4e0c696/src-tauri/src/ocr_engine.rs#L1-L18) |
| Translation | The offline CPU decoder submits the full token prefix on every step. The live core checks memory and skips queued subtitle requests that have expired. | Hearth already has cached token decoding in Marian and CTranslate2. Desktop now publishes exact cache hits ahead of queued inference and rechecks a live region before starting its translation. [VI decoder](https://github.com/vi-translator/vi-translator-client-core/blob/9b27c3a/src/translate.rs#L153-L198) · [VI queue](https://github.com/vi-translator/vi-translator-client-core/blob/9b27c3a/src/engine.rs#L2195-L2231) |

## Measured on an Apple M4 Pro

The native driver uses the pinned Paddle v5 detector and Latin or Arabic recognizer with ONNX Runtime 1.20.1 CPU. The table shows milliseconds for warm native OCR on rendered frames. Each of eight fixtures had 18 measured reads per configuration, in interleaved order. Capture, JNI transfer, translation and painting are outside these timings.

| Representative frame | Previous p50 / p95 | Updated p50 / p95 |
| --- | ---: | ---: |
| English two-line subtitle, 1280 × 136 | 51.4 / 53.0 | 41.3 / 41.7 |
| Arabic two-line subtitle, 1280 × 136 | 34.6 / 34.8 | 29.1 / 29.2 |
| English page, 8 lines | 300.5 / 301.6 | 230.7 / 234.5 |
| Arabic page, 16 lines | 336.7 / 341.8 | 272.9 / 273.8 |

All eight frames returned the same token sequences, pixel bounds and JNI confidence integers. The maximum raw confidence difference with four threads was 1.2 × 10⁻⁷. At two threads the buffer changes matched raw results and had little effect on timing. The Android CPU path uses two threads. Desktop tests confirm that a cached line appears while another line waits and that expired lines generate zero translation calls, even during the first OCR. Cold live translation takes a screenshot when the latest sample is absent or more than one polling interval old.

## Repeat the native check

Compile [benchmark-paddle-native.cpp](../../scripts/ocr/benchmark-paddle-native.cpp) with `common-jni/src/main/cpp/ocr/paddle_ocr.cpp`, include the OCR source directory and link the matching ONNX Runtime 1.20.1 library. A prior revision of `paddle_ocr.cpp` can use the same driver. It accepts binary RGB PPM frames and prints latency, boxes, model token IDs and confidences.

```sh
./paddle-bench detector.onnx recognizer.onnx 838 20 640 subtitle.ppm
```

Latin uses 838 classes and Arabic uses 749. For steady-state comparison, discard the first three reads and alternate which executable goes first. Compare their output rows before interpreting the latency.
