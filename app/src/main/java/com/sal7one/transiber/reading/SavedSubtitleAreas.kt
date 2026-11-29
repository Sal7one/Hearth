package com.sal7one.transiber.reading

import com.sal7one.hearth.core.vision.RelativeReadingArea
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

internal data class SavedSubtitleArea(
    val name: String,
    val area: RelativeReadingArea,
    val frameWidth: Int,
    val frameHeight: Int,
) {
    fun fits(width: Int, height: Int): Boolean {
        if (width !in 8..16_384 || height !in 8..16_384 || (width > height) != (frameWidth > frameHeight)) return false
        val expected = frameWidth.toLong() * height
        val actual = width.toLong() * frameHeight
        // Allow capture downsampling and integer rounding while keeping a different app/window shape distinct.
        return abs(actual - expected) * 100 <= expected * 2 &&
            area.pixels(width, height)?.let { it.height <= height / 2 } == true
    }

    fun valid(): Boolean = name.isNotBlank() && name.length <= SavedSubtitleAreas.MAX_NAME &&
        name.none { it.isISOControl() } && fits(frameWidth, frameHeight)
}

internal data class SavedSubtitleAreas(
    val entries: List<SavedSubtitleArea> = emptyList(),
    val selected: String? = null,
) {
    val active get() = entries.firstOrNull { it.name == selected }

    fun adding(entry: SavedSubtitleArea): SavedSubtitleAreas? {
        if (!entry.valid() || entries.size >= MAX_AREAS || entries.any { it.name.equals(entry.name, ignoreCase = true) }) return null
        return SavedSubtitleAreas(entries + entry, entry.name)
    }

    fun removing(name: String) =
        SavedSubtitleAreas(entries.filterNot { it.name == name }, selected.takeUnless { it == name })

    fun encode(): String {
        val rows = JSONArray()
        entries.forEach { (name, area, width, height) ->
            rows.put(JSONObject().put("name", name).put("width", width).put("height", height)
                .put("left", area.left).put("top", area.top).put("right", area.right).put("bottom", area.bottom))
        }
        return JSONObject().put("version", 1).put("areas", rows).apply {
            selected?.let { put("selected", it) }
        }.toString()
    }

    companion object {
        const val MAX_AREAS = 12
        const val MAX_NAME = 48
        private const val MAX_JSON = 6144

        fun decode(raw: String?): SavedSubtitleAreas {
            if (raw.isNullOrBlank() || raw.length > MAX_JSON) return SavedSubtitleAreas()
            return runCatching {
                val json = JSONObject(raw)
                if (json.optInt("version") != 1) return SavedSubtitleAreas()
                val rows = json.optJSONArray("areas") ?: return SavedSubtitleAreas()
                var saved = SavedSubtitleAreas()
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    val area = RelativeReadingArea.fromFractions(row.optDouble("left").toFloat(), row.optDouble("top").toFloat(),
                        row.optDouble("right").toFloat(), row.optDouble("bottom").toFloat()) ?: continue
                    val entry = SavedSubtitleArea(row.optString("name").trim(), area, row.optInt("width"), row.optInt("height"))
                    saved = saved.adding(entry) ?: saved
                    if (saved.entries.size == MAX_AREAS) break
                }
                val selected = json.optString("selected")
                saved.copy(selected = selected.takeIf { key -> saved.entries.any { it.name == key } })
            }.getOrDefault(SavedSubtitleAreas())
        }
    }
}
