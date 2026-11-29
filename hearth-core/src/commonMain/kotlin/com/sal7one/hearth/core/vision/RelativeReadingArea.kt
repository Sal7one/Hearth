package com.sal7one.hearth.core.vision

import kotlin.math.roundToInt

/** The edges of a reading crop relative to the entire source frame. */
data class RelativeReadingArea private constructor(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(validEdges(left, top, right, bottom))
    }

    fun pixels(frameWidth: Int, frameHeight: Int): OcrRect? {
        if (frameWidth < MIN_SIDE || frameHeight < MIN_SIDE) return null
        val x = (left * frameWidth).roundToInt()
        val y = (top * frameHeight).roundToInt()
        val width = (right * frameWidth).roundToInt() - x
        val height = (bottom * frameHeight).roundToInt() - y
        return OcrRect(x, y, width, height).takeIf { width >= MIN_SIDE && height >= MIN_SIDE }
    }

    companion object {
        private const val MIN_SIDE = 8

        fun fromFractions(left: Float, top: Float, right: Float, bottom: Float): RelativeReadingArea? =
            if (validEdges(left, top, right, bottom)) RelativeReadingArea(left, top, right, bottom) else null

        fun fromPixels(rect: OcrRect, frameWidth: Int, frameHeight: Int): RelativeReadingArea? {
            if (rect.x < 0 || rect.y < 0 || rect.width < MIN_SIDE || rect.height < MIN_SIDE ||
                rect.right > frameWidth || rect.bottom > frameHeight) return null
            return fromFractions(rect.x.toFloat() / frameWidth, rect.y.toFloat() / frameHeight,
                rect.right.toFloat() / frameWidth, rect.bottom.toFloat() / frameHeight)
        }

        private fun validEdges(left: Float, top: Float, right: Float, bottom: Float) =
            left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f &&
                right > left && bottom > top
    }
}
