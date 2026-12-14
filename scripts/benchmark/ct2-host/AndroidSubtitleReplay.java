import com.sal7one.common_jni.ocr.OcrLine;
import com.sal7one.common_jni.ocr.PaddleRecognizer;
import com.sal7one.common_jni.speech.TranslationDirection;
import com.sal7one.common_jni.translation.Ct2Catalog;
import com.sal7one.common_jni.translation.Ct2TranslationSession;
import com.sal7one.hearth.core.vision.OcrText;
import com.sal7one.transiber.ocr.ArabicSubtitleTime;
import com.sal7one.transiber.ocr.LiveSubtitleOcr;
import com.sal7one.transiber.ocr.OcrAsset;
import com.sal7one.transiber.ocr.OcrCatalog;
import com.sal7one.transiber.ocr.OcrProfile;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import org.json.JSONArray;

/** Headless CPU replay through the Android reader, subtitle policy and translation adapter. */
class AndroidSubtitleReplay {
    private static final int WIDTH = 1280, HEIGHT = 320;
    private static final String[][] LINES = {
        {"Wait for the signal.", "انتظر الإشارة"},
        {"Do not open the door.", "لا تفتح الباب"},
        {"Tickets are available at 9:30.", "التذاكر متاحة الساعة 9:30"},
        {"Where is the station?", "أين المحطة؟"},
        {"Turn left at the next light.", "انعطف يسارا عند الإشارة التالية"},
        {"The train leaves at nine.", "يغادر القطار الساعة التاسعة"},
    };

    private static int[] frame(String text, int size, int shade) {
        var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setPaint(new GradientPaint(0, 0, new Color(28 + shade, 52, 73), WIDTH, HEIGHT, new Color(113, 96, 82)));
            g.fillRect(0, 0, WIDTH, HEIGHT);
            g.setFont(new Font("SansSerif", Font.BOLD, size));
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int x = (WIDTH - g.getFontMetrics().stringWidth(text)) / 2;
            g.setColor(Color.BLACK);
            g.drawString(text, x + 2, HEIGHT - 52);
            g.setColor(Color.WHITE);
            g.drawString(text, x, HEIGHT - 54);
        } finally {
            g.dispose();
        }
        return image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
    }

    private static File verified(Path models, OcrAsset asset) throws Exception {
        var file = models.resolve(asset.getInstalledFilename());
        if (Files.size(file) != asset.getBytes()) throw new IllegalArgumentException(asset.getId());
        var digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        if (!HexFormat.of().formatHex(digest).equals(asset.getSha256())) throw new IllegalArgumentException(asset.getId());
        return file.toFile();
    }

    private static PaddleRecognizer open(Path models, Path assets, OcrProfile profile) throws Exception {
        var dictionary = new JSONArray(Files.readString(assets.resolve(profile.getDictionaryId() + ".json")));
        var words = new ArrayList<String>();
        for (int i = 0; i < dictionary.length(); i++) words.add(dictionary.getString(i));
        return new PaddleRecognizer(verified(models, profile.getPaddleDetector()), verified(models, profile.getAsset()), words);
    }

    private static Ct2TranslationSession translator(Path models, String id) {
        return Ct2TranslationSession.Companion.open(models.resolve(id).toFile(), Ct2Catalog.INSTANCE.find(id), "ar");
    }

    private record Setup(String name, PaddleRecognizer reader, Ct2TranslationSession translator) {}

    private static void measure(Setup setup, TranslationDirection direction, int[] pixels, int index, int pass) throws Exception {
        long start = System.nanoTime();
        var caps = new ArrayList<Integer>();
        List<OcrLine> lines;
        if (setup.name.equals("original")) {
            lines = setup.reader.recognize(pixels, WIDTH, HEIGHT, 960);
        } else {
            var policy = LiveSubtitleOcr.INSTANCE;
            lines = policy.rows(policy.read(pixels, WIDTH, HEIGHT, () -> true, side -> {
                caps.add(side);
                return setup.reader.recognize(pixels, WIDTH, HEIGHT, side);
            }));
        }
        boolean arabic = direction.getSource().equals("ar");
        var texts = lines.stream().limit(8).map(line -> {
            var read = arabic && !setup.name.equals("original")
                ? ArabicSubtitleTime.INSTANCE.recover(line, pixels, WIDTH, () -> true,
                    (crop, width, height) -> setup.reader.recognize(crop, width, height, 960))
                : line;
            return OcrText.INSTANCE.logical(read.getText(), arabic);
        }).toList();
        long recognized = System.nanoTime();
        var outputs = new ArrayList<String>();
        for (String text : texts) {
            outputs.add(BuildersKt.<String>runBlocking(EmptyCoroutineContext.INSTANCE,
                (scope, continuation) -> setup.translator.translate(text, direction, continuation)));
        }
        long end = System.nanoTime();
        if (pass < 0) return;
        System.out.printf(Locale.ROOT, "%s\t%s\t%d\t%d\t%.3f\t%.3f\t%s\t%s\t%s%n", direction.getSource(),
            setup.name, index, pass, (recognized - start) / 1e6, (end - recognized) / 1e6, caps,
            String.join("|", texts), String.join("|", outputs).replace('\n', ' ').replace('\t', ' '));
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("OCR JNI library, model root, dictionary directory, passes");
        int passes = Integer.parseInt(args[3]);
        if (passes < 1 || passes > 20) throw new IllegalArgumentException("Use 1 to 20 measured passes");
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        var models = Path.of(args[1]);
        var assets = Path.of(args[2]);
        var catalog = OcrCatalog.INSTANCE;
        var random = new Random(374);
        for (int source = 0; source <= 1; source++) {
            var direction = source == 0 ? new TranslationDirection("en", "ar") : new TranslationDirection("ar", "en");
            var pair = direction.getSource() + "-" + direction.getTarget();
            try (var baseline = open(models, assets, catalog.profile(source == 0 ? "latin" : "arabic"));
                 var live = open(models, assets, catalog.profile(source == 0 ? "v6-tiny" : "arabic-live"));
                 var quick = translator(models, "ct2-quickmt-" + pair);
                 var jisr = translator(models, "ct2-jisr-50m-" + pair + "-int8")) {
                var choices = new ArrayList<>(List.of(new Setup("original", baseline, quick),
                    new Setup("balanced", live, quick), new Setup("fast", live, jisr)));
                for (int pass = -1; pass < passes; pass++) {
                    for (int i = 0; i < LINES.length; i++) {
                        int[] pixels = frame(LINES[i][source], 28 + (i % 3) * 10, pass + 1);
                        Collections.shuffle(choices, random);
                        for (var choice : choices) measure(choice, direction, pixels, i, pass);
                    }
                }
            }
        }
    }
}
