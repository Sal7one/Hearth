import com.sal7one.common_jni.speech.TranslationDirection;
import com.sal7one.common_jni.translation.Ct2Catalog;
import com.sal7one.common_jni.translation.Ct2TranslationSession;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

class Ct2WarmReplay {
    private static String translate(Ct2TranslationSession session, String text, TranslationDirection direction) throws Exception {
        return BuildersKt.<String>runBlocking(EmptyCoroutineContext.INSTANCE,
            (scope, continuation) -> session.translate(text, direction, continuation));
    }

    private static Ct2TranslationSession open(String dir, String id) {
        final long start = System.nanoTime();
        final var session = Ct2TranslationSession.Companion.open(new File(dir), Ct2Catalog.INSTANCE.find(id), "ar");
        System.err.printf(Locale.ROOT, "%s\t%.4f ms model open including SHA-256%n", session.getId(), (System.nanoTime() - start) / 1e6);
        return session;
    }

    public static void main(String[] args) throws Exception {
        final var pairId = args.length == 4 ? "en-ar" : args[4];
        if (!pairId.equals("en-ar") && !pairId.equals("ar-en")) throw new IllegalArgumentException("Unsupported pair");
        final var direction = new TranslationDirection(pairId.substring(0, 2), pairId.substring(3));
        final var cases = Files.readAllLines(Path.of(args[2]));
        if (cases.size() < 12) throw new IllegalArgumentException("Need at least 12 article, UI and spoken samples");
        final int passes = Integer.parseInt(args[3]);
        final var random = new Random(921);
        final var order = new ArrayList<>(cases);
        try (final var quick = open(args[0], "ct2-quickmt-" + pairId);
             final var jisr = open(args[1], "ct2-jisr-50m-" + pairId + "-int8")) {
            for (int pass = -1; pass < passes; pass++) {
                Collections.shuffle(order, random);
                for (int i = 0; i < order.size(); ++i) {
                    final var sample = order.get(i).split("\t", 2);
                    final var pair = ((i + pass) & 1) == 0 ? List.of(quick, jisr) : List.of(jisr, quick);
                    for (final var model : pair) {
                        final long start = System.nanoTime();
                        try {
                            final String translation = translate(model, sample[1], direction);
                            if (pass >= 0) System.out.printf(Locale.ROOT, "%s\t%d\t%s\t%.4f\tok\t%s%n",
                                model.getId(), pass, sample[0], (System.nanoTime() - start) / 1e6,
                                translation.replace('\t', ' ').replace('\n', ' '));
                        } catch (Exception error) {
                            if (pass >= 0) System.out.printf(Locale.ROOT, "%s\t%d\t%s\t%.4f\tfail\t%s%n",
                                model.getId(), pass, sample[0], (System.nanoTime() - start) / 1e6,
                                error.toString().replace('\t', ' ').replace('\n', ' '));
                        }
                    }
                }
            }
        }
    }
}
