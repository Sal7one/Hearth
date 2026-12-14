package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.*
import com.sal7one.hearth.core.vision.*
import com.sal7one.hearth.desktop.platform.downsampleScreenImage
import com.sal7one.hearth.desktop.ui.screens.overlay.OverlayBounds
import com.sal7one.hearth.desktop.ui.screens.reading.readingWindowPlacement
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.awt.image.BufferedImage
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class DesktopScreenReadingTest {
    @Test fun savedObsCropScalesDuringWatchAndPublishedLinesUseFullFrameCoordinates() = runBlocking {
        val source = MutableStateFlow(BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB))
        val observedCrops = java.util.concurrent.ConcurrentLinkedQueue<Pair<Int, Int>>()
        val line = PageText(OcrRegion(OcrRect(3, 4, 10, 8), 1f), "cropped text")
        val crop = assertNotNull(RelativeReadingArea.fromPixels(OcrRect(25, 65, 50, 20), 100, 100))
        val reading = DesktopReadingController(noPipeline(), MutableStateFlow(PipelineConfig()), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> {
                    observedCrops += width to height
                    return listOf(line).also(progress::recognized)
                }
                override fun cancel() = Unit
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Local capture used for OBS") })
        try {
            service.startSource("Game", Path.of("models"), false, "paddle-latin", "en", { source.value }, {}, crop)
            val original = withTimeout(5_000) { service.state.first { it.completedFrames > 0 } }
            assertEquals(mapOf(OcrRect(28, 69, 10, 8) to "cropped text"), original.presented?.translations)

            source.value = BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB)
            val resized = withTimeout(5_000) { service.state.first { it.presented?.image?.width == 200 } }
            assertEquals(mapOf(OcrRect(53, 134, 10, 8) to "cropped text"), resized.presented?.translations)
            assertEquals(listOf(50 to 20, 100 to 40), observedCrops.toList())
            assertEquals(OcrRect(50, 130, 100, 40), frameReadingArea(source.value, crop))
        } finally {
            service.close()
            reading.close()
        }
    }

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
                    // Partial and final publications may both sample the live source.
                    // Keep the neighbour changed after the first OCR frame.
                    val changed = calls.incrementAndGet() > 1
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

    @Test fun cachedLineBypassesColdWorkAndAnObsoleteQueuedLineNeverStarts() = runBlocking {
        val initial = OcrRegion(OcrRect(5, 72, 22, 17), 1f)
        val cold = OcrRegion(OcrRect(5, 8, 20, 16), 1f)
        val replaced = OcrRegion(OcrRect(35, 31, 24, 18), 1f)
        val repeated = OcrRegion(OcrRect(70, 63, 22, 16), 1f)
        val phase = AtomicInteger()
        val latestCaptures = AtomicInteger()
        val starts = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val coldStarted = CompletableDeferred<Unit>()
        val latestSeen = CompletableDeferred<Unit>()
        val coldResult = MutableStateFlow(PipelineSnapshot("cold", PipelineStatus.RUNNING))
        fun complete(input: String) = PipelineSnapshot(input, PipelineStatus.COMPLETED,
            segments = listOf(CaptionSegment("1", input, "translated $input")))
        val pipeline = object : PipelineService {
            override fun capabilities() = emptyList<EngineDescriptor>()
            override fun start(request: PipelineRequest): PipelineSession {
                val input = (request.input as PipelineInput.Text).text
                starts += input
                val result = if (input == "cold") coldResult.also { coldStarted.complete(Unit) }
                    else MutableStateFlow(complete(input))
                return object : PipelineSession {
                    override val id = input
                    override val state = result.asStateFlow()
                    override val events = MutableSharedFlow<PipelineEvent>().asSharedFlow()
                    override suspend fun cancel() = Unit
                }
            }
        }
        val reading = DesktopReadingController(pipeline,
            MutableStateFlow(PipelineConfig(translation = EngineSelection("translator"))), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> =
                    when (pixels[0] and 255) {
                        0 -> listOf(PageText(initial, "repeated"))
                        85 -> listOf(PageText(cold, "cold"), PageText(replaced, "gone"), PageText(repeated, "repeated"))
                        else -> listOf(PageText(cold, "cold"), PageText(replaced, "replacement"), PageText(repeated, "repeated"))
                    }.also(progress::recognized)
                override fun cancel() = Unit
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Wrong capture source") })
        try {
            service.startSource("Capture", Path.of("models"), true, "paddle-latin", "en", {
                val now = phase.get()
                frame(if (now == 0) 0 else 0x555555).apply {
                    if (now == 2) {
                        setRGB(0, 0, 0xaaaaaa)
                        createGraphics().run {
                            color = java.awt.Color.WHITE
                            fillRect(replaced.bounds.x, replaced.bounds.y, replaced.bounds.width, replaced.bounds.height)
                            dispose()
                        }
                        if (latestCaptures.incrementAndGet() == 2) latestSeen.complete(Unit)
                    }
                }
            }, {})
            withTimeout(5_000) { service.state.first { it.completedFrames == 1 } }
            phase.set(1)
            withTimeout(5_000) { coldStarted.await() }
            withTimeout(5_000) { service.state.first { it.presented?.translations?.get(repeated.bounds) == "translated repeated" } }
            assertEquals(listOf("repeated", "cold"), starts.toList())

            phase.set(2)
            withTimeout(5_000) { latestSeen.await() }
            coldResult.value = complete("cold")
            withTimeout(5_000) { service.state.first { it.presented?.translations?.get(replaced.bounds) == "translated replacement" } }
            assertEquals(listOf("repeated", "cold", "replacement"), starts.toList())
        } finally {
            service.close()
            reading.close()
        }
    }

    @Test fun firstColdTranslationWaitsForFreshPixelsIfInitialOcrOutlivesItsFrame() = runBlocking {
        val bounds = OcrRegion(OcrRect(10, 25, 50, 18), 1f)
        val source = MutableStateFlow(frame(0))
        val readingStarted = CompletableDeferred<Unit>()
        val finishFirst = CountDownLatch(1)
        val starts = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val pipeline = object : PipelineService {
            override fun capabilities() = emptyList<EngineDescriptor>()
            override fun start(request: PipelineRequest): PipelineSession {
                val input = (request.input as PipelineInput.Text).text
                starts += input
                return object : PipelineSession {
                    override val id = input
                    override val state = MutableStateFlow(PipelineSnapshot(input, PipelineStatus.COMPLETED,
                        segments = listOf(CaptionSegment("1", input, "translated $input"))))
                    override val events = MutableSharedFlow<PipelineEvent>().asSharedFlow()
                    override suspend fun cancel() = Unit
                }
            }
        }
        val reading = DesktopReadingController(pipeline,
            MutableStateFlow(PipelineConfig(translation = EngineSelection("translator"))), this) {
            object : PageOcrReader {
                override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> {
                    val text = if ((pixels[0] and 255) == 0) {
                        readingStarted.complete(Unit)
                        check(finishFirst.await(5, TimeUnit.SECONDS))
                        "obsolete"
                    } else "current"
                    return listOf(PageText(bounds, text)).also(progress::recognized)
                }
                override fun cancel() { finishFirst.countDown() }
                override fun close() = Unit
            }
        }
        val service = DesktopScreenReadingController(reading, this, { error("Wrong capture source") })
        try {
            service.startSource("Capture", Path.of("models"), true, "paddle-latin", "en", { source.value }, {})
            withTimeout(5_000) { readingStarted.await() }
            source.value = frame(0xffffff)
            finishFirst.countDown()
            withTimeout(5_000) { service.state.first { it.presented?.translations?.get(bounds.bounds) == "translated current" } }
            assertEquals(listOf("current"), starts.toList())
        } finally {
            finishFirst.countDown()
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

    @Test fun liveCaptionsAndControlsStayOutsideTheCropWhenSpaceAllows() {
        val display = OverlayBounds(-1440, 24, 1440, 876)
        val bottom = OverlayBounds(-1320, 780, 1200, 100)
        val top = bottom.copy(y = 32)
        val above = readingWindowPlacement(bottom, display, live = true)
        assertTrue(above.captions.y + above.captions.height < bottom.y)
        assertTrue(above.controls.y + above.controls.height < above.captions.y)
        assertEquals(bottom.x, above.captions.x)
        val below = readingWindowPlacement(top, display, live = true)
        assertTrue(below.captions.y > top.y + top.height)
        assertTrue(below.controls.y > below.captions.y + below.captions.height)
        assertEquals(bottom, readingWindowPlacement(bottom, display, live = false).captions)
        assertEquals(display, readingWindowPlacement(display, display, live = true).captions)
    }

    @Test fun movingBackgroundDoesNotDemandFullOcrUntilNewLetteringOrThePeriodicRescan() {
        val first = readingFrameSignature(frame(0x454545))
        val second = frame(0x808080)
        val motion = readingFrameSignature(second)
        assertFalse(shouldReadLiveFrame(first, motion, visible = true, elapsedMs = 120))
        assertTrue(shouldReadLiveFrame(first, motion, visible = false, elapsedMs = 120))
        assertTrue(shouldReadLiveFrame(first, motion, visible = true, elapsedMs = 500))
        assertFalse(shouldReadLiveFrame(first, first, visible = true, elapsedMs = 500))
        second.createGraphics().run {
            color = java.awt.Color.WHITE
            for (x in 15..65 step 7) fillRect(x, 70, 3, 12)
            dispose()
        }
        assertTrue(shouldReadLiveFrame(first, readingFrameSignature(second), visible = true, elapsedMs = 120))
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
