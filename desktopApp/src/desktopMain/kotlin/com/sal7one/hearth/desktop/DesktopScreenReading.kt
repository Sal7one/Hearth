package com.sal7one.hearth.desktop

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.RelativeReadingArea
import com.sal7one.hearth.core.vision.SubtitlePixels
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** Coordinates are AWT logical screen pixels; image pixels may be downsampled on HiDPI displays. */
internal data class DesktopScreenRegion(val x: Int, val y: Int, val width: Int, val height: Int) {
    init { require(width in 32..8192 && height in 32..8192 && width.toLong()*height<=33_554_432) { "Choose a screen area between 32 pixels and 32 megapixels" } }
    fun rectangle() = Rectangle(x,y,width,height)
}
internal data class DesktopScreenReadingState(
    val active: Boolean = false,
    val paused: Boolean = false,
    val region: DesktopScreenRegion? = null,
    val overlayReady: Boolean = false,
    val completedFrames: Int = 0,
    val phase: String = "Choose a screen area to read pages in another app",
    val error: String? = null,
    val sourceName: String? = null,
    val presented: DesktopReadingState? = null,
    val lastUpdateMs: Long? = null,
)

/** One resident reader, one frame in flight, no accumulated screenshot backlog. */
internal class DesktopScreenReadingController(
    private val reading: DesktopReadingController,
    parent: CoroutineScope,
    private val capture: suspend (DesktopScreenRegion) -> BufferedImage,
    private val pollMs: Long = 1_000,
    private val settleMs: Long = 350,
) {
    private val owner=SupervisorJob(parent.coroutineContext[Job])
    private val scope=CoroutineScope(parent.coroutineContext+owner)
    private val mutable=MutableStateFlow(DesktopScreenReadingState())
    val state=mutable.asStateFlow()
    private var work: Job?=null
    private val generation=AtomicLong()
    private val refresh=AtomicLong()
    init {require(pollMs>=10 && settleMs>=0)}

    fun start(
        region: DesktopScreenRegion, directory: Path, translate: Boolean, profileId: String,
        sourceLanguage: String = "ja", live: Boolean = false,
    ): Job = startReading(region, null, directory, translate, profileId, sourceLanguage, live, null, { capture(region) }, {})

    fun startSource(
        name: String, directory: Path, translate: Boolean, profileId: String, sourceLanguage: String,
        captureFrame: suspend () -> BufferedImage, closeSource: () -> Unit, crop: RelativeReadingArea? = null,
    ): Job = startReading(null, name, directory, translate, profileId, sourceLanguage, true, crop, captureFrame, closeSource)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startReading(
        region: DesktopScreenRegion?, sourceName: String?, directory: Path, translate: Boolean,
        profileId: String, sourceLanguage: String, live: Boolean, crop: RelativeReadingArea?, captureFrame: suspend () -> BufferedImage,
        closeSource: () -> Unit,
    ): Job {
        val token=generation.incrementAndGet()
        val previous=work
        previous?.cancel()
        reading.cancel()
        mutable.value = DesktopScreenReadingState(
            active = true, region = region, sourceName = sourceName,
            phase = if (live) "Watching live text…" else "Waiting for the page to settle…",
        )
        return scope.launch(start=CoroutineStart.ATOMIC) {
            try {
                // The cancelled predecessor may still own native handles. Join its cleanup
                // chain before allowing the replacement screen service to submit a frame.
                withContext(NonCancellable) {previous?.join()}
                ensureActive()
                if (live) {
                    watchLive(directory, translate, profileId, sourceLanguage, crop, captureFrame)
                    return@launch
                }
                var last: IntArray?=null
                var revision=refresh.get()
                while(isActive) {
                    if(revision!=refresh.get()) {last=null;revision=refresh.get()}
                    if(mutable.value.paused) {last=null;delay(pollMs);continue}
                    val frame=captureFrame()
                    val signature=readingFrameSignature(frame)
                    if(last==null || readingFrameChanged(last,signature)) {
                        mutable.update {it.copy(overlayReady=false,phase="Page changed · waiting for a steady frame…")}
                        delay(settleMs)
                        val stable=captureFrame()
                        val stableSignature=readingFrameSignature(stable)
                        if(readingFrameChanged(signature,stableSignature)) {delay(pollMs);continue}
                        mutable.update {it.copy(phase="Reading the selected screen area…")}
                        reading.readFrame(stable,directory,translate,profileId,sourceLanguage)?.join()
                        ensureActive()
                        reading.state.value.error?.let {error(it)}
                        val current=readingFrameSignature(captureFrame())
                        // Never paste a completed old page onto a browser that scrolled
                        // while OCR or translation was running.
                        if (revision == refresh.get() && !readingFrameChanged(stableSignature,current)) {
                            last=stableSignature
                            mutable.update {it.copy(overlayReady=!it.paused,completedFrames=it.completedFrames+1,phase="Watching for page changes · clicks pass through")}
                        } else mutable.update {it.copy(overlayReady=false,phase="Page moved while reading · refreshing…")}
                    }
                    delay(pollMs)
                }
            } catch(cancelled: CancellationException) {throw cancelled}
            catch(failure: Exception) {
                reading.cancel()
                if(generation.get()==token) mutable.update {
                    it.copy(error = failure.message ?: failure.toString(), phase = "Screen reading stopped",
                        overlayReady = false, presented = null)
                }
            } finally {
                // Stop may return immediately to the UI; native ownership still remains
                // serialized by DesktopReadingController's cancellation join chain.
                try {
                    closeSource()
                } finally {
                    if(!isActive) reading.cancel()
                    withContext(NonCancellable) {reading.releaseWhenIdle()}
                    if(generation.get()==token) mutable.update {it.copy(active=false,overlayReady=false,presented=null)}
                }
            }
        }.also {work=it}
    }
    /** Reading has one native call in flight. Validate each returned box against newer pixels. */
    private suspend fun watchLive(
        directory: Path, translate: Boolean, profileId: String, sourceLanguage: String,
        crop: RelativeReadingArea?, captureFrame: suspend () -> BufferedImage,
    ) {
        val regions = LiveTextRegions()
        var last: IntArray? = null
        var lastFrameSize: Pair<Int, Int>? = null
        var lastReadAt = 0L
        var revision = refresh.get()
        while (currentCoroutineContext().isActive) {
            if (revision != refresh.get()) {
                last = null
                regions.clear()
                revision = refresh.get()
            }
            if (state.value.paused) { delay(LIVE_POLL_MS); continue }
            val started = System.nanoTime()
            val captured = captureFrame()
            val size = captured.width to captured.height
            val area = frameReadingArea(captured, crop)
            val signature = readingFrameSignature(captured, area)
            if (revision != refresh.get()) continue
            val removed = regions.prune(captured)
            if (removed) showLive(regions.view(captured))
            val previous = last?.takeIf { lastFrameSize == size }
            if (removed || previous == null || shouldReadLiveFrame(previous, signature, !regions.isEmpty(),
                    (started - lastReadAt) / 1_000_000)) {
                mutable.update { it.copy(phase = "Reading live text…") }
                var latestFrame: BufferedImage? = null
                var sampledAt = 0L
                val captureLock = Mutex()
                val frameRevision = revision
                suspend fun sampleFrame(reuse: Boolean = false): BufferedImage = captureLock.withLock {
                    if (reuse && System.nanoTime() - sampledAt < LIVE_POLL_MS * 1_000_000L) {
                        latestFrame?.let { return@withLock it }
                    }
                    captureFrame().also {
                        latestFrame = it
                        sampledAt = System.nanoTime()
                    }
                }
                val liveRegion: (suspend (OcrRect) -> Boolean)? = if (translate) {
                    visible@{ bounds ->
                        if (frameRevision != refresh.get()) return@visible false
                        // OCR can outlive its first subtitle. Sample once for cold work even if no text is displayed yet.
                        val current = sampleFrame(reuse = true)
                        frameRevision == refresh.get() && current.width == captured.width && current.height == captured.height &&
                            (current === captured || (bounds.x >= 0 && bounds.y >= 0 && bounds.width > 0 && bounds.height > 0 &&
                                bounds.right <= captured.width && bounds.bottom <= captured.height &&
                                SubtitlePixels(bounds, captured::getRGB).matches(current::getRGB)))
                    }
                } else null
                var seen = reading.state.value
                val read = checkNotNull(reading.readFrame(
                    captured, directory, translate, profileId, sourceLanguage, area, regionStillVisible = liveRegion,
                )) {
                    "The screen reader is closed"
                }
                while (revision == refresh.get() && !read.isCompleted) {
                    // Publish finished lines immediately, even when another line is still
                    // translating. The timeout only rechecks visibility against fresh pixels.
                    val update = withTimeoutOrNull(LIVE_POLL_MS) {
                        reading.state.first { next ->
                            !next.busy || (next.image === captured && if (translate) {
                                next.translations.isNotEmpty() && next.translations != seen.translations
                            } else next.text.isNotEmpty() && next.text != seen.text)
                        }
                    }
                    if (update?.busy == false || read.isCompleted || revision != refresh.get()) break
                    seen = update ?: reading.state.value
                    val observed = seen.takeIf { it.image === captured }
                    val partial = observed?.takeIf {
                        if (translate) it.translations.isNotEmpty() else it.text.isNotEmpty()
                    }
                    val hasQueuedLines = translate && (observed?.text?.size ?: 0) > 1
                    if (partial == null && regions.isEmpty() && !hasQueuedLines) continue
                    val current = sampleFrame()
                    if (revision == refresh.get()) {
                        val pruned = regions.prune(current)
                        val updated = partial?.let { regions.admit(it, current, translate) }
                        if (pruned || updated?.displayChanged == true) showLive(regions.view(current))
                    }
                }
                read.join()
                currentCoroutineContext().ensureActive()
                val result = reading.state.value
                result.error?.let { error(it) }
                if (revision != refresh.get()) continue
                val latest = sampleFrame()
                if (revision != refresh.get()) continue
                regions.prune(latest)
                val updated = regions.admit(result, latest, translate)
                // A failed region match must not make the next, unchanged frame ineligible for OCR.
                last = signature.takeIf { updated.allRecognizedRegionsAccepted }
                lastFrameSize = size
                lastReadAt = started
                showLive(regions.view(latest), (System.nanoTime() - started) / 1_000_000)
            }
            val elapsed = (System.nanoTime() - started) / 1_000_000
            delay((LIVE_POLL_MS - elapsed).coerceAtLeast(40))
        }
    }

    private fun showLive(result: DesktopReadingState?, elapsedMs: Long? = null) = mutable.update {
        it.copy(
            presented = result,
            overlayReady = !it.paused && result?.translations?.isNotEmpty() == true,
            completedFrames = it.completedFrames + if (elapsedMs != null) 1 else 0,
            phase = if (result == null) "Waiting for readable text…" else "Watching live text…",
            lastUpdateMs = elapsedMs ?: it.lastUpdateMs,
        )
    }

    fun refresh() {
        refresh.incrementAndGet()
        mutable.update { it.copy(overlayReady = false, presented = null) }
    }

    fun pause() {
        refresh()
        mutable.update { it.copy(paused = !it.paused, phase = if (it.paused) "Watching for text…" else "Paused · overlay hidden") }
    }

    fun stop() {
        generation.incrementAndGet()
        work?.cancel();reading.cancel()
        mutable.update {it.copy(active=false,paused=false,overlayReady=false,presented=null,phase="Screen reading stopped")}
    }
    suspend fun close() {stop();owner.cancelAndJoin()}

    private companion object { const val LIVE_POLL_MS = 120L }
}

internal fun frameReadingArea(image: BufferedImage, crop: RelativeReadingArea?): OcrRect {
    if (crop == null) return OcrRect(0, 0, image.width, image.height)
    return requireNotNull(crop.pixels(image.width, image.height)) {
        "The saved area is too small for this OBS input. Preview it and draw a larger area."
    }
}

/** Probe for new strokes between full OCR reads while the existing subtitles still match. */
internal fun shouldReadLiveFrame(before: IntArray, after: IntArray, visible: Boolean, elapsedMs: Long): Boolean {
    if (!readingFrameChanged(before, after)) return elapsedMs >= 2_000
    if (!visible || elapsedMs >= 500) return true
    fun contrast(pixels: IntArray, index: Int): Int {
        val a = pixels[index]
        val b = pixels[index - 1]
        fun luma(rgb: Int) = (rgb shr 16 and 255) * 3 + (rgb shr 8 and 255) * 6 + (rgb and 255)
        return abs(luma(a) - luma(b))
    }
    var strokes = 0
    for (i in 1 until after.size) {
        if (i % 96 != 0 && contrast(after, i) >= 800 && contrast(before, i) < 800 && ++strokes >= 6) return true
    }
    return false
}

/** A 96×96 RGB thumbnail ignores tiny cursor/blink noise while detecting scrolling and new lettering. */
internal fun readingFrameSignature(image: BufferedImage, area: OcrRect = OcrRect(0, 0, image.width, image.height)): IntArray {
    require(image.width in 1..2048 && image.height in 1..2048)
    return IntArray(96*96) { index ->
        image.getRGB(area.x + index % 96 * area.width / 96, area.y + index / 96 * area.height / 96) and 0xffffff
    }
}
internal fun readingFrameChanged(before: IntArray, after: IntArray): Boolean {
    require(before.size==96*96 && after.size==before.size)
    var changed=0
    for(index in before.indices) {
        val a=before[index];val b=after[index]
        val difference=abs((a shr 16 and 255)-(b shr 16 and 255))+abs((a shr 8 and 255)-(b shr 8 and 255))+abs((a and 255)-(b and 255))
        if(difference>60 && ++changed>=12)return true
    }
    return false
}
