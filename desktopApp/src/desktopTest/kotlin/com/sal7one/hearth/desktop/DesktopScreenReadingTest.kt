package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.*
import com.sal7one.hearth.core.vision.*
import com.sal7one.hearth.desktop.platform.downsampleScreenImage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.awt.image.BufferedImage
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class DesktopScreenReadingTest {
    @Test fun liveSourcePublishesStableBoxWhileDiscardingChangedNeighbour() = runBlocking {
        val calls = AtomicInteger()
        val closed = AtomicInteger()
        val left = PageText(OcrRegion(OcrRect(5, 5, 35, 20), 1f), "steady")
        val right = PageText(OcrRegion(OcrRect(55, 5, 35, 20), 1f), "moved")
        val reading = DesktopReadingController(noPipeline(), MutableStateFlow(PipelineConfig()), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> =
                    listOf(left, right).also(progress::recognized)
                override fun cancel() = Unit
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Local capture used for OBS") })
        try {
            service.startSource("Capture", Path.of("models"), false, "paddle-latin", "en", {
                frame(0).apply {
                    val changed = calls.incrementAndGet() % 2 == 0
                    createGraphics().run {
                        color = if (changed) java.awt.Color(110, 110, 110) else java.awt.Color(55, 55, 55)
                        fillRect(0, 0, 50, 100)
                        color = java.awt.Color.WHITE
                        // A white glyph pattern remains in place while its own background changes.
                        for (x in listOf(8, 15, 22, 29)) fillRect(x, 9, 3, 12)
                        if (changed) fillRect(50, 0, 50, 100)
                        dispose()
                    }
                }
            }, { closed.incrementAndGet() })
            val published = withTimeout(5_000) { service.state.first { it.completedFrames > 0 } }
            assertEquals(mapOf(left.region.bounds to "steady"), published.presented?.translations)
            assertEquals("Capture", published.sourceName)
            service.pause()
            assertNull(service.state.value.presented)
        } finally {
            service.close()
            reading.close()
        }
        assertEquals(1, closed.get())
    }

    @Test fun stableTranslationStaysVisibleWhileItsReplacementIsPending() = runBlocking {
        val left = OcrRegion(OcrRect(5, 5, 30, 20), 1f)
        val right = OcrRegion(OcrRect(55, 5, 30, 20), 1f)
        val passes = AtomicInteger()
        val secondFrame = java.util.concurrent.atomic.AtomicBoolean()
        val pendingStarted = CompletableDeferred<Unit>()
        val pendingResult = MutableStateFlow(PipelineSnapshot("pending", PipelineStatus.RUNNING))
        val pipeline = object : PipelineService {
            override fun capabilities() = emptyList<EngineDescriptor>()
            override fun start(request: PipelineRequest): PipelineSession {
                val text = (request.input as PipelineInput.Text).text
                val result = if (text == "new second") pendingResult.also { pendingStarted.complete(Unit) }
                    else MutableStateFlow(PipelineSnapshot("complete", PipelineStatus.COMPLETED,
                        segments = listOf(CaptionSegment("1", text, "translated $text"))))
                return object : PipelineSession {
                    override val id = result.value.id
                    override val state = result.asStateFlow()
                    override val events = MutableSharedFlow<PipelineEvent>().asSharedFlow()
                    override suspend fun cancel() = Unit
                }
            }
        }
        val reading = DesktopReadingController(pipeline,
            MutableStateFlow(PipelineConfig(translation = EngineSelection("translator"))), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> {
                    val changed = passes.incrementAndGet() > 1
                    return listOf(PageText(left, if (changed) "new first" else "first"),
                        PageText(right, if (changed) "new second" else "second")).also(progress::recognized)
                }
                override fun cancel() = Unit
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Wrong capture source") })
        try {
            service.startSource("Capture", Path.of("models"), true, "paddle-latin", "en", {
                frame(0).apply {
                    if (secondFrame.get()) createGraphics().run {
                        color = java.awt.Color.WHITE
                        fillRect(0, 0, 50, 100)
                        dispose()
                    }
                }
            }, {})
            withTimeout(5_000) { service.state.first { it.completedFrames == 1 } }
            secondFrame.set(true)
            withTimeout(5_000) { pendingStarted.await() }
            val partial = withTimeout(5_000) {
                service.state.first { it.presented?.translations?.get(left.bounds) == "translated new first" }
            }
            assertEquals("translated second", partial.presented?.translations?.get(right.bounds))
            pendingResult.value = PipelineSnapshot("pending", PipelineStatus.COMPLETED,
                segments = listOf(CaptionSegment("2", "new second", "translated new second")))
            withTimeout(5_000) { service.state.first { it.presented?.translations?.get(right.bounds) == "translated new second" } }
            Unit
        } finally {
            service.close()
            reading.close()
        }
    }

    @Test fun aMissedRegionCannotFollowItsBackgroundDuringAGradualFade() = runBlocking {
        val stable = PageText(OcrRegion(OcrRect(5, 5, 35, 20), 1f), "stable")
        val fading = PageText(OcrRegion(OcrRect(55, 5, 35, 20), 1f), "fading")
        val fade = AtomicInteger()
        val reading = DesktopReadingController(noPipeline(), MutableStateFlow(PipelineConfig()), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> {
                    val visible = if ((pixels[60 * width] and 0xffffff) == 0) listOf(stable, fading) else listOf(stable)
                    progress.recognized(visible)
                    return visible
                }
                override fun cancel() = Unit
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Wrong capture source") })
        try {
            service.startSource("Capture", Path.of("models"), false, "paddle-latin", "en", {
                val step = fade.get()
                frame(0).apply {
                    createGraphics().run {
                        val gray = 20 * step
                        color = java.awt.Color(gray, gray, gray)
                        fillRect(50, 0, 50, 50)
                        val marker = 80 * step
                        color = java.awt.Color(marker, marker, marker)
                        fillRect(0, 50, 30, 30)
                        dispose()
                    }
                }
            }, {})
            val initial = withTimeout(5_000) { service.state.first { it.completedFrames == 1 } }
            assertEquals(2, initial.presented?.text?.size)
            fade.set(1)
            val firstStep = withTimeout(5_000) { service.state.first { it.completedFrames == 2 } }
            assertEquals(2, firstStep.presented?.text?.size, "One modest change may be compression or lighting")
            fade.set(2)
            val secondStep = withTimeout(5_000) { service.state.first { it.completedFrames == 3 } }
            assertEquals(listOf(stable), secondStep.presented?.text, "The faded text must still be compared with its original OCR frame")
        } finally {
            service.close()
            reading.close()
        }
    }

    @Test fun changedPageDuringInferenceIsDiscardedAndTheNextFrameUsesTheResidentReader() = runBlocking {
        val captures=AtomicInteger();val passes=AtomicInteger();val opened=AtomicInteger()
        val reader=reader {passes.incrementAndGet()}
        val reading=DesktopReadingController(noPipeline(),MutableStateFlow(PipelineConfig()),this) {opened.incrementAndGet();reader}
        val service=DesktopScreenReadingController(reading,this,capture={
            // The first page scrolls just as its OCR completes. All subsequent frames are stable.
            frame(if(captures.incrementAndGet()<=2)0 else 0xffffff)
        },pollMs=10,settleMs=0)
        val shown=mutableListOf<Int>()
        val observer=launch {service.state.collect {if(it.overlayReady)shown+=reading.state.value.image!!.getRGB(0,0) and 0xffffff}}
        try {
            service.start(DesktopScreenRegion(-1200,50,100,100),Path.of("models"),false,"manga-page")
            withTimeout(5_000) {service.state.first {it.completedFrames==1}}
            yield()
            assertEquals(2,passes.get(),"The moved first page must be retried instead of painted")
            assertEquals(1,opened.get(),"Stable successful frames reuse the resident native reader")
            assertTrue(shown.all {it==0xffffff},"Old screen text must never be painted over a newer page")
            service.pause();assertTrue(service.state.value.paused);assertFalse(service.state.value.overlayReady)
            service.pause()
            withTimeout(5_000) {service.state.first {it.completedFrames==2}}
            Unit
        } finally {observer.cancelAndJoin();service.close();reading.close()}
    }

    @Test fun captureFailuresStopTheServiceAndPreserveTheActualFailure() = runBlocking {
        val reading=DesktopReadingController(noPipeline(),MutableStateFlow(PipelineConfig()),this) {reader {}}
        val service=DesktopScreenReadingController(reading,this,capture={error("Screen Recording permission denied")},pollMs=10,settleMs=0)
        try {
            service.start(DesktopScreenRegion(0,0,100,100),Path.of("models"),false,"manga-page").join()
            assertFalse(service.state.value.active);assertFalse(service.state.value.overlayReady)
            assertEquals("Screen Recording permission denied",service.state.value.error)
        } finally {service.close();reading.close()}
    }

    @Test fun stopWaitsForAnOwnedNativeCallAndLateResultsCannotReopenTheOverlay() = runBlocking {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        var closed=false
        val reader=object:PageOcrReader {
            override fun recognize(pixels:IntArray,width:Int,height:Int,progress:PageOcrProgress):List<PageText> {
                entered.countDown();check(release.await(10,TimeUnit.SECONDS))
                progress.recognized(listOf(PageText(OcrRegion(OcrRect(1,1,10,10),1f),"old")))
                return emptyList()
            }
            override fun cancel() {}
            override fun close() {closed=true}
        }
        val reading=DesktopReadingController(noPipeline(),MutableStateFlow(PipelineConfig()),this) {reader}
        val service=DesktopScreenReadingController(reading,this,{frame(0)},pollMs=10,settleMs=0)
        try {
            val run=service.start(DesktopScreenRegion(0,0,100,100),Path.of("models"),false,"manga-page")
            withContext(Dispatchers.IO) {assertTrue(entered.await(5,TimeUnit.SECONDS))}
            service.stop()
            assertFalse(service.state.value.active);assertFalse(service.state.value.overlayReady)
            assertNull(withTimeoutOrNull(100) {run.join();true},"Stopping must retain native ownership until its call returns")
            release.countDown();run.join()
            assertTrue(closed);assertTrue(reading.state.value.text.isEmpty())
            assertFalse(service.state.value.overlayReady)
        } finally {release.countDown();service.close();reading.close()}
    }

    @Test fun thumbnailComparisonIgnoresTinyCursorNoiseAndDetectsNewPageContent() {
        val original=frame(0);val cursor=frame(0).also {it.setRGB(2,2,0xffffff)}
        assertFalse(readingFrameChanged(readingFrameSignature(original),readingFrameSignature(cursor)))
        assertTrue(readingFrameChanged(readingFrameSignature(original),readingFrameSignature(frame(0xffffff))))
        val hiDpi=downsampleScreenImage(BufferedImage(4096,2160,BufferedImage.TYPE_INT_RGB))
        assertEquals(2048,hiDpi.width);assertEquals(1080,hiDpi.height)
        assertEquals(java.awt.Rectangle(-1920,-1080,1280,720),DesktopScreenRegion(-1920,-1080,1280,720).rectangle())
    }

    private fun frame(color:Int)=BufferedImage(100,100,BufferedImage.TYPE_INT_RGB).apply {
        val g=createGraphics();try {g.color=java.awt.Color(color);g.fillRect(0,0,width,height)}finally {g.dispose()}
    }
    private fun reader(action:()->Unit)=object:PageOcrReader {
        override fun recognize(pixels:IntArray,width:Int,height:Int,progress:PageOcrProgress):List<PageText> {
            action()
            val item=PageText(OcrRegion(OcrRect(1,1,10,10),1f),"日本語")
            progress.detected(listOf(item.region));progress.recognized(listOf(item));return listOf(item)
        }
        override fun cancel() {}
        override fun close() {}
    }
    private fun noPipeline()=object:PipelineService {
        override fun capabilities()=emptyList<EngineDescriptor>()
        override fun start(request:PipelineRequest):PipelineSession=error("OCR-only invoked translation")
    }
}
