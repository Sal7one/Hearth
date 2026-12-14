import com.sal7one.common_jni.speech.LiveSpeechProcessor
import com.sal7one.common_jni.speech.SpeechOptions
import com.sal7one.common_jni.speech.SpeechProcessorState
import com.sal7one.common_jni.speech.SpeechRuntime
import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2TranslationSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** Feed a public eight-speaker mix at capture rate. Emit only aggregate timings and counts. */
fun main(args: Array<String>) = runBlocking {
    require(args.size == 3 || args.size == 5) { "Use speech-package, mono 16k PCM16, CT2 model directory and optionally window-ms silence-ms" }
    val samples = ByteBuffer.wrap(File(args[1]).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val model = File(args[2])
    val spec = requireNotNull(Ct2Catalog.find(model.name))
    val options = SpeechOptions(sourceLanguage = "en", maxUtteranceMs = args.getOrNull(3)?.toInt() ?: 4000,
        silenceMs = args.getOrNull(4)?.toInt() ?: 600)
    val emitted = ConcurrentHashMap<Long, Long>()
    val translated = ConcurrentHashMap<Long, Long>()
    val inference = ConcurrentLinkedQueue<Long>()
    val errors = ConcurrentLinkedQueue<String>()
    val unsupportedScript = AtomicInteger()
    val labels = sortedSetOf<Int>()
    val asr = mutableListOf<Long>()
    fun now() = System.nanoTime() / 1_000_000
    fun report(label: String, values: Collection<Long>) {
        val sorted = values.sorted()
        if (sorted.isEmpty()) return
        val middle = (sorted[sorted.size / 2] + sorted[(sorted.size-1) / 2]) / 2.0
        val p95 = sorted[(sorted.size * 95 - 1) / 100]
        println("delay " + label + " medianMs=" + middle + " p95Ms=" + p95 + " maxMs=" + sorted.last())
    }
    val loading = now()
    val bridge = CaptionTranslationBridge(
        this, "ar", { Ct2TranslationSession.open(model, spec) },
        { id, text, stages ->
            if (text.isBlank() || translated.putIfAbsent(id, now() - emitted.getValue(id)) != null) errors.add("invalid result")
            inference.add(stages.inferenceMs)
        },
        { message ->
            if (message != null) {
                if (message.contains("This line uses another script.")) unsupportedScript.incrementAndGet()
                else errors.add(message)
            }
        },
        reuseLocalTranslations = true,
    )
    try {
        val processor = LiveSpeechProcessor(SpeechRuntime().open(File(args[0]), options), maxQueuedSamples = 48000)
        try {
            val start = now()
            println("loadMs=" + (start - loading))
            var peak = 0
            val capture = launch(Dispatchers.Default) {
                val block = ShortArray(800)
                while (samples.hasRemaining()) {
                    val count = minOf(samples.remaining(), block.size)
                    samples.get(block, 0, count)
                    delay((start + samples.position() / 16L - now()).coerceAtLeast(0L))
                    check(processor.tryAccept(block, count)) { "Speech queue refused a frame at ms=" + samples.position()/16 }
                }
                processor.finish()
            }
            var revision = -1L
            while (isActive) {
                withTimeoutOrNull(500) { processor.awaitChange(revision) }
                val snapshot = processor.snapshot()
                peak = maxOf(peak, snapshot.pendingSamples)
                revision = snapshot.revision
                for (line in snapshot.finals) {
                    if (line.text.isBlank()) continue
                    labels += checkNotNull(line.speaker)
                    val id = emitted.size + 1L
                    val at = now()
                    asr += at - start - line.audioEndSamples / 16
                    emitted[id] = at
                    check(bridge.offer(id, line.text.trim(), "en"))
                }
                when (val state = snapshot.state) {
                    is SpeechProcessorState.Failed -> throw state.error
                    SpeechProcessorState.Running -> continue
                    SpeechProcessorState.Finished -> {
                        println("frames audioMs=" + snapshot.processedSamples/16 + " rtf=" + snapshot.realTimeFactor +
                            " sampledPeakQueueMs=" + peak/16)
                        break
                    }
                    SpeechProcessorState.Closed -> error("Speech processor closed early")
                }
            }
            capture.join()
            withTimeout(25_000) { while (bridge.hasPendingWork) delay(5) }
            println("finals=" + emitted.size + " speakers=" + labels.size + " translated=" + translated.size +
                " unsupportedScript=" + unsupportedScript.get() + " errors=" + errors.size)
            report("boundaryToFinal", asr)
            report("finalToTranslation", translated.values)
            report("translationCompute", inference)
            check(errors.isEmpty() && translated.isNotEmpty() &&
                emitted.size == translated.size + unsupportedScript.get() && labels == (1..8).toSet())
        } finally {
            processor.close()
        }
    } finally {
        bridge.close()
        bridge.awaitClosed()
    }
}
