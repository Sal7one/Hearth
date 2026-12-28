import com.sal7one.hearth.desktop.runtime.DesktopBackendSpeechEngine;
import com.sal7one.common_jni.desktop.DesktopBackendSpeechNative;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.List;

/** Run one Hearth Desktop engine in one JVM. All file I/O and PCM conversion precede timing. */
public final class HearthBatch {
    private record Clip(String id, float[] samples) {}

    private static Clip read(Path wav) throws Exception {
        byte[] bytes = Files.readAllBytes(wav);
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        // Same canonical 44-byte mono WAV as Hex's Android native benchmark.
        if (bytes.length <= 44 || bytes.length > 44 + 30 * 32000 || (bytes.length & 1) != 0 ||
            b.getInt(0) != 0x46464952 || b.getInt(4) != bytes.length - 8 ||
            b.getInt(8) != 0x45564157 || b.getInt(12) != 0x20746d66 || b.getInt(16) != 16 ||
            b.getShort(20) != 1 || b.getShort(22) != 1 || b.getInt(24) != 16000 ||
            b.getShort(34) != 16 || b.getInt(36) != 0x61746164 || b.getInt(40) != bytes.length - 44) {
            throw new IllegalArgumentException("Expected canonical 16 kHz mono PCM16 WAV up to 30 s: " + wav);
        }
        float[] pcm = new float[(bytes.length - 44) / 2];
        b.position(44);
        for (int i = 0; i < pcm.length; i++) pcm[i] = b.getShort() / 32768f;
        String name = wav.getFileName().toString();
        return new Clip(name.substring(0, name.length() - 4), pcm);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("Hearth speech JNI protocol " + DesktopBackendSpeechNative.INSTANCE.protocolVersion());
            return;
        }
        Path output = Path.of(args[0]);
        String library = args[1], backend = args[2], symbol = args[3], device = args[4], language = args[5];
        int threads = Integer.parseInt(args[6]), rounds = Integer.parseInt(args[7]);
        Path model = Path.of(args[8]);
        Path encoder = null, decoder = null, frontend = null;
        if (backend.equals("phonon")) {
            encoder = model.resolve("encoder.int8.onnx");
            decoder = model.resolve("decoder.int8.onnx");
            frontend = model.resolve("joiner.int8.onnx");
            model = model.resolve("tokens.txt");
        } else if (backend.equals("tinyasr")) {
            frontend = model.resolveSibling("silero_vad.onnx.gz");
        }
        List<Clip> clips = new java.util.ArrayList<>();
        for (int i = 9; i < args.length; i++) clips.add(read(Path.of(args[i])));
        if (clips.isEmpty()) throw new IllegalArgumentException("No WAVs");
        long opening = System.nanoTime();
        try (DesktopBackendSpeechEngine engine = DesktopBackendSpeechEngine.Companion.open(
                library, backend, model, language, threads, symbol,
                encoder, decoder, null, frontend, 3, backend.equals("phonon") ? 15000 : 30000, 600, -45f, device)) {
            double loadMs = (System.nanoTime() - opening) / 1e6;
            try (var out = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
                out.write(engine.getExecutionInfo().replace('\n', ' ').replace('\r', ' ') + "\n");
                for (int round = 0; round <= rounds; round++) {
                    for (Clip clip : clips) {
                        long start = System.nanoTime();
                        String text = engine.transcribe(clip.samples);
                        double ms = (System.nanoTime() - start) / 1e6;
                        out.write(String.format(Locale.ROOT, "%d\t%s\t%.6f\t%.6f\t%s%n",
                                round, clip.id, ms, loadMs, text.replaceAll("[\\r\\n\\t]", " ")));
                        out.flush();
                        if (round == 0) break;
                    }
                }
            }
        }
    }
}
