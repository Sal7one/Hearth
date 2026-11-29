package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.PageText
import com.sal7one.hearth.core.vision.SubtitlePixels
import java.awt.image.BufferedImage

/** One sampled reference per visible line, taken from the frame that produced its OCR. */
internal class LiveTextRegions {
    private data class Line(val page: PageText, val output: String, val sample: SubtitlePixels) {
        val bounds: OcrRect get() = page.region.bounds
    }

    data class Admission(val displayChanged: Boolean, val allRecognizedRegionsAccepted: Boolean)

    private var visible = emptyList<Line>()
    private var dimensions: Pair<Int, Int>? = null

    fun isEmpty() = visible.isEmpty()

    fun clear() {
        visible = emptyList()
        dimensions = null
    }

    fun prune(frame: BufferedImage): Boolean {
        val size = frame.width to frame.height
        val previousSize = visible.size
        visible = if (dimensions == size) visible.filter { it.sample.matches(frame::getRGB) } else emptyList()
        dimensions = size
        return visible.size != previousSize
    }

    fun admit(reading: DesktopReadingState, frame: BufferedImage, translate: Boolean): Admission {
        val source = reading.image ?: return Admission(false, false)
        if (source.width != frame.width || source.height != frame.height) return Admission(false, false)
        val incoming = reading.text.asSequence().mapNotNull { page ->
            val bounds = page.region.bounds
            val output = if (translate) reading.translations[bounds] ?: return@mapNotNull null else page.text
            if (bounds.x < 0 || bounds.y < 0 || bounds.width <= 0 || bounds.height <= 0 ||
                bounds.right > frame.width || bounds.bottom > frame.height) return@mapNotNull null
            val sample = SubtitlePixels(bounds, source::getRGB)
            if (sample.matches(frame::getRGB)) Line(page, output, sample) else null
        }.distinctBy(Line::bounds).take(MAX_LINES).toList()
        val retained = visible.filter { old -> incoming.none { overlapsText(old.bounds, it.bounds) } }
            .take(MAX_LINES - incoming.size)
        val next = incoming + retained
        val changed = visible.size != next.size || visible.indices.any {
            visible[it].page != next[it].page || visible[it].output != next[it].output
        }
        visible = next
        return Admission(changed, incoming.size == reading.text.size)
    }

    fun view(frame: BufferedImage): DesktopReadingState? {
        if (isEmpty()) return null
        return DesktopReadingState(
            image = frame, text = visible.map(Line::page), regions = visible.map { it.page.region },
            translations = visible.associate { it.bounds to it.output },
        )
    }

    private companion object {
        const val MAX_LINES = 64

        fun overlapsText(a: OcrRect, b: OcrRect): Boolean {
            val width = (minOf(a.right, b.right) - maxOf(a.x, b.x)).coerceAtLeast(0)
            val height = (minOf(a.bottom, b.bottom) - maxOf(a.y, b.y)).coerceAtLeast(0)
            return width * height * 2 >= minOf(a.area, b.area)
        }
    }
}
