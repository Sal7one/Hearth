import com.sal7one.common_jni.translation.CaptionTranslationBridge
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2TranslationSession
import java.io.File
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private data class Replay(val outputs: List<String>, val fresh: List<Long>, val repeated: List<Long>)

private suspend fun replay(model: File, reuse: Boolean): Replay = coroutineScope {
    val spec = requireNotNull(Ct2Catalog.find("ct2-quickmt-en-ar"))
    val events = Channel<Pair<Long, String>>(1)
    val bridge = CaptionTranslationBridge(
        this, "ar", { Ct2TranslationSession.open(model, spec) },
        { id, text, _ -> events.trySend(id to text).getOrThrow() },
        { error -> if (error != null) events.trySend(-1L to error).getOrThrow() },
        reuseLocalTranslations = reuse,
    )
    val outputs = mutableListOf<String>()
    val fresh = mutableListOf<Long>()
    val repeated = mutableListOf<Long>()
    val lines = listOf(
        "The train is arriving at platform three.", "Good morning, everyone.",
        "Please turn on the lights.", "We are ready to start.",
        "Which bus goes to the airport?", "That sounds good.",
        "The meeting starts in five minutes.", "Thank you for your help.",
        "Can you hear me clearly?", "Please say that again.",
        "I will see you tomorrow.", "Welcome back.",
    )
    var next = 0L
    suspend fun submit(text: String): Long {
        val id = ++next
        val start = System.nanoTime()
        check(bridge.offer(id, text, "en"))
        val (received, result) = withTimeout(60_000) { events.receive() }
        val nanos = System.nanoTime() - start
        check(id == received && result.isNotBlank()) { "Caption replay failed at line $id" }
        outputs += result
        return nanos
    }
    try {
        repeat(3) { submit("Warm up number $it.") }
        for (text in lines) fresh += submit(text)
        repeat(3) { for (text in lines) repeated += submit(text) }
        Replay(outputs, fresh, repeated)
    } finally {
        bridge.close()
        bridge.awaitClosed()
    }
}

fun main(args: Array<String>) = runBlocking {
    require(args.size == 1) { "Expected a pinned QuickMT English to Arabic model directory" }
    val model = File(args.single())
    val baseline = replay(model, false)
    val optimized = replay(model, true)
    check(baseline.outputs == optimized.outputs) { "Translations changed" }
    fun median(times: List<Long>): Double {
        val sorted = times.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2e6
    }
    println("All ${baseline.outputs.size} outputs match")
    for ((name, run) in listOf("uncached" to baseline, "local reuse" to optimized)) {
        println("$name, median ms from offer to result, fresh ${median(run.fresh)}, exact repeat ${median(run.repeated)}")
    }
}
