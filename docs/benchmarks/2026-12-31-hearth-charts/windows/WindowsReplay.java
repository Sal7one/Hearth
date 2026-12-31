import com.sal7one.common_jni.desktop.DesktopWhisperNative;
import com.sal7one.hearth.desktop.runtime.DesktopBackendSpeechEngine;
import com.sal7one.hearth.desktop.runtime.DesktopQwenSpeechEngine;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Replay already verified English FLEURS fixtures using the packaged Windows file decoders. */
public final class WindowsReplay {
    record Decoder(Function<float[], String> transcribe, Supplier<String> info, Runnable release) {}
    record Clip(String name, float[] data) {}

    static Decoder open(String kind, Path model, int threads) {
        if (kind.equals("whisper")) {
            var whisper = DesktopWhisperNative.INSTANCE;
            if (whisper.protocolVersion() != 4) throw new IllegalStateException("Whisper protocol");
            long handle = whisper.create(model.toString().getBytes(UTF_8), "en".getBytes(UTF_8), threads, false);
            return new Decoder(data -> new String(whisper.transcribe(handle, data), UTF_8).trim(),
                    () -> new String(whisper.executionInfo(handle), UTF_8), () -> whisper.destroy(handle));
        }
        if (kind.equals("qwen")) {
            var q = DesktopQwenSpeechEngine.Companion.open(model, "en", threads);
            return new Decoder(q::transcribe, q::getExecutionInfo, q::close);
        }
        final String sherpa = "hearth_desktop_qwen3_asr";
        var f = DesktopBackendSpeechEngine.Companion;
        var engine = switch (kind) {
            case "vosk", "transcribepsy" -> f.open("hearth_"+kind, kind, model, "en", threads, "hearth_speech_backend_v1",
                    null, null, null, null, 3, 15000, 600, -45f, "cpu");
            case "moonshine" -> f.open(sherpa, "moonshine", model.resolve("tokens.txt"), "en", threads,
                    "hearth_moonshine_backend_v1", model.resolve("encoder_model.ort"), model.resolve("decoder_model_merged.ort"),
                    null, null, 3, 15000, 600, -45f, "cpu");
            case "omnilingual" -> f.open(sherpa, "omnilingual_ctc", model.resolve("model.int8.onnx"), "en", threads,
                    "hearth_omnilingual_backend_v1", null, null, model.resolve("tokens.txt"), null, 3, 15000, 600, -45f, "cpu");
            case "phonon" -> f.open(sherpa, "phonon", model.resolve("tokens.txt"), "en", threads,
                    "hearth_phonon_backend_v1", model.resolve("encoder.int8.onnx"), model.resolve("decoder.int8.onnx"),
                    null, model.resolve("joiner.int8.onnx"), 3, 15000, 600, -45f, "cpu");
            default -> throw new IllegalArgumentException(kind);
        };
        return new Decoder(engine::transcribe, engine::getExecutionInfo, engine::close);
    }

    public static void main(String[] args) throws Exception {
        var clips = new ArrayList<Clip>();
        int passes = Integer.parseInt(args[4]);
        for (int i=5; i<args.length; i++) {
            var file = Path.of(args[i]);
            var wave = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
            if (wave.getInt(24)!=16000 || wave.getShort(22)!=1 || wave.getShort(34)!=16 ||
                    wave.getInt(36)!=0x61746164 || wave.getInt(40)!=wave.limit()-44)
                throw new IllegalArgumentException("Expected canonical WAV for "+file);
            wave.position(44);
            var data = new float[wave.remaining()/2];
            for (int j=0;j<data.length;j++) data[j]=wave.getShort()/32768f;
            clips.add(new Clip(file.getFileName().toString().replace(".wav",""), data));
        }
        long start = System.nanoTime();
        var model = open(args[1], Path.of(args[2]), Integer.parseInt(args[3]));
        long load = System.nanoTime()-start;
        try (var out = Files.newBufferedWriter(Path.of(args[0]), UTF_8)) {
            out.write(load+"\n");
            for (int pass=0;pass<=passes;pass++) {
                for (var clip: clips) {
                    long before=System.nanoTime();
                    String text=model.transcribe.apply(clip.data);
                    long elapsed=System.nanoTime()-before;
                    out.write(pass+"\t"+clip.name+"\t"+elapsed+"\t"+text.replaceAll("[\\r\\n\\t]", " ")+"\n");
                    out.flush();
                    if (pass==0) break;
                }
            }
            out.write(model.info.get().replaceAll("[\\r\\n\\t]", " ")+"\n");
        } finally { model.release.run(); }
    }
}
