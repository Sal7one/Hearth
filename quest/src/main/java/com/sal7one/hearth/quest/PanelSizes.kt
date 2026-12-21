package com.sal7one.hearth.quest

import android.content.SharedPreferences
import com.meta.spatial.core.Vector3
import com.meta.spatial.toolkit.Scale

/** Registered metres at 1,000 dp/m. The native entities scale around their centres. */
internal enum class PanelKind(val title: String, val width: Float, val height: Float) {
    Desk("Main panel", 1.024f, .592f),
    Word("Room label", .44f, .24f),
    Face("Face subtitle", .56f, .17f),
}

internal enum class PanelSize(val percent: Int) {
    Small(80), Regular(100), Large(125);

    val factor get() = percent / 100f

    // Uniform scene scaling keeps the Compose layout and touch targets in the same proportions.
    fun component() = Scale(Vector3(factor, factor, factor))
}

internal data class PanelSizes(
    val desk: PanelSize = PanelSize.Regular,
    val word: PanelSize = PanelSize.Regular,
    val face: PanelSize = PanelSize.Regular,
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit()
            .putInt("size.desk", desk.percent)
            .putInt("size.word", word.percent)
            .putInt("size.face", face.percent)
            .apply()
    }

    companion object {
        fun read(prefs: SharedPreferences): PanelSizes {
            fun size(key: String): PanelSize {
                val percent = prefs.getInt(key, PanelSize.Regular.percent)
                return PanelSize.entries.firstOrNull { it.percent == percent } ?: PanelSize.Regular
            }
            return PanelSizes(size("size.desk"), size("size.word"), size("size.face"))
        }
    }
}
