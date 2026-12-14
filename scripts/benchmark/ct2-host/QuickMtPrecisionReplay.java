import com.sal7one.common_jni.translation.Ct2Catalog;
import com.sal7one.common_jni.translation.Ct2Native;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Locale;
import java.util.Random;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Run both compute modes against the same verified QuickMT files and native library. */
class QuickMtPrecisionReplay {
    public static void main(String[] args) throws Exception {
        var model = new File(args[0]);
        var pair = args[4];
        if (!pair.equals("en-ar") && !pair.equals("ar-en")) throw new IllegalArgumentException(pair);
        var id = "ct2-quickmt-" + pair;
        Ct2Catalog.INSTANCE.find(id).verify(model);
        var cases = Files.readAllLines(Path.of(args[2]));
        var passes = Integer.parseInt(args[3]);
        var target = pair.substring(3).getBytes(UTF_8);
        var random = new Random(921);
        var nativeApi = Ct2Native.INSTANCE;
        var handles = new long[2];
        try {
            for (int index = 0; index < 2; ++index) {
                handles[index] = nativeApi.create(model.getAbsolutePath().getBytes(UTF_8), index == 0 ? 0 : 6);
                if (handles[index] == 0) throw new IllegalStateException("Could not open model");
            }
            for (int pass = -1; pass < passes; ++pass) {
                Collections.shuffle(cases, random);
                int order = pass;
                for (var line : cases) {
                    var sample = line.split("\t", 2);
                    var input = sample[1].getBytes(UTF_8);
                    for (int n = 0; n < 2; ++n) {
                        int index = (order + n) & 1;
                        long start = System.nanoTime();
                        var result = new String(nativeApi.translate(handles[index], input, target), UTF_8);
                        double elapsed = (System.nanoTime() - start) / 1e6;
                        if (result.isBlank()) throw new IllegalStateException("Empty translation");
                        if (pass >= 0) System.out.printf(Locale.ROOT, "%s\t%d\t%s\t%.4f\tok\t%s%n",
                            id + (index == 0 ? "-fp32" : "-int8"), pass, sample[0], elapsed,
                            result.replace('\t', ' ').replace('\n', ' '));
                    }
                    order++;
                }
            }
        } finally {
            for (long handle : handles) if (handle != 0) nativeApi.destroy(handle);
        }
    }
}
