package com.sal7one.transiber.reading

import com.sal7one.common_jni.ocr.OcrLine
import com.sal7one.hearth.core.vision.OcrRect
import com.sal7one.hearth.core.vision.SubtitlePixels
import com.sal7one.transiber.ocr.OcrExcludedAreas
import com.sal7one.transiber.ocr.PixelCrop
import com.sal7one.transiber.ocr.TranslatedOcrBox
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay

/** The retained MediaProjection image stays with the service. Only admitted crop pixels are copied. */
internal class ReadingLiveText {
    class Capture(val area: PixelCrop, val width: Int, val height: Int, val argb: IntArray, val beganAt: Long) {
        private val samples = mutableMapOf<OcrRect, SubtitlePixels>()

        fun evidence(line: OcrLine): SubtitlePixels? {
            if (line.width <= 0 || line.height <= 0 || line.x < 0 || line.y < 0 ||
                line.x.toLong() + line.width > area.width || line.y.toLong() + line.height > area.height) return null
            val bounds = OcrRect(line.x + area.left, line.y + area.top, line.width, line.height)
            return samples.getOrPut(bounds) {
                SubtitlePixels(bounds) { x, y -> argb[(y - area.top) * area.width + x - area.left] }
            }
        }
    }

    private data class Line(val box: TranslatedOcrBox, val evidence: SubtitlePixels)
    private var displayed = emptyList<Line>()
    private var lastReadAt: Long? = null
    private var lastInput: Int? = null
    val hasText get() = displayed.isNotEmpty()
    val original get() = displayed.joinToString("\n") { it.box.line.text }
    val text get() = displayed.joinToString("\n") { it.box.translation }

    fun reset() {
        displayed = emptyList()
        lastReadAt = null
        lastInput = null
    }

    fun needsRead(signature: Int, now: Long, lostText: Boolean): Boolean {
        if (signature == lastInput && !lostText) return lastReadAt?.let { now - it >= 2_500 } == true
        // A moving background is a weak reason to reread when the current letters
        // still match, but look for additional lines periodically.
        return lostText || !hasText || lastReadAt?.let { now - it >= 700 } != false
    }

    fun accepted(signature: Int, now: Long) { lastInput = signature; lastReadAt = now }

    fun prune(read: (Int, Int) -> Int): Boolean {
        val current = displayed.filter { it.evidence.matches(read) }
        if (current.size == displayed.size) return false
        displayed = current
        // Let a static replacement frame through if it invalidated the text.
        lastInput = null
        return true
    }

    fun publish(capture: Capture, boxes: List<TranslatedOcrBox>, read: (Int, Int) -> Int) {
        val incoming = boxes.mapNotNull { box ->
            capture.evidence(box.line)?.takeIf { it.matches(read) }?.let { Line(box, it) }
        }
        val replacements = incoming.map { it.box.line.let { line -> PixelCrop(line.x, line.y, line.x + line.width, line.y + line.height) } }
        displayed = (incoming + displayed.filter { line ->
            val box = line.box.line
            !OcrExcludedAreas.containsText(box.x, box.y, box.width, box.height, replacements)
        }).sortedWith(compareBy({ it.box.line.y }, { it.box.line.x })).distinctBy { it.box.line }.take(8)
    }

    companion object {
        fun signature(area: PixelCrop, read: (Int, Int) -> Int): Int? {
            var high = 0
            var hash = 1
            repeat(16) { row ->
                val y = area.top + (row * 2 + 1) * area.height / 32
                repeat(48) { column ->
                    val x = area.left + (column * 2 + 1) * area.width / 96
                    val pixel = read(x, y)
                    val brightness = ((pixel shr 16 and 255) * 3 + (pixel shr 8 and 255) * 6 + (pixel and 255)) / 10
                    high = maxOf(high, brightness)
                    hash = 31 * hash + brightness / 8
                }
            }
            // A protected black projection never goes to the reader as a successful frame.
            return hash.takeIf { high > 8 }
        }
    }
}

/** Screen frames wake the reader immediately. The owner keeps only the most recent image. */
internal suspend fun paceLiveFrames(
    signals: ReceiveChannel<Unit>,
    now: () -> Long,
    interval: () -> Long,
    eligible: () -> Boolean,
    sample: () -> Unit,
) {
    var lastScan: Long? = null
    for (signal in signals) {
        if (!eligible()) continue
        val wait = lastScan?.let { it + interval() - now() } ?: 0
        if (wait > 0) delay(wait)
        if (!eligible()) continue
        lastScan = now()
        sample()
    }
}

/** Keep the caption outside the input rectangle so the next capture cannot read its own translation. */
internal fun liveSubtitlePlacement(area: PixelCrop, width: Int, height: Int, inset: Int, maxHeight: Int): PixelCrop? {
    val topSpace = area.top - inset * 2
    val bottomSpace = height - area.bottom - inset * 2
    val preferAbove = topSpace >= maxHeight || topSpace >= bottomSpace
    val captionHeight = minOf(maxHeight, if (preferAbove) topSpace else bottomSpace)
    if (captionHeight < inset * 3 || width <= inset * 2) return null
    val top = if (preferAbove) area.top - inset - captionHeight else area.bottom + inset
    val side = maxOf(inset, width / 12)
    return PixelCrop(side, top, width - side, top + captionHeight)
}
