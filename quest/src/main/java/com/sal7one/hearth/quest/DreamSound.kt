package com.sal7one.hearth.quest

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.Scene
import com.meta.spatial.runtime.SceneAudioAsset
import com.meta.spatial.runtime.SceneAudioPlayer
import java.io.IOException
import kotlin.math.abs

/** Music and wind around the wearer, fire and whale placed in the world. All bundled, all optional. */
internal class DreamSound(private val context: Context, private val scene: Scene) : AutoCloseable {
    private class Bed(val player: MediaPlayer, val loudness: Float) {
        var level = 0f
        var set = -1f
        var playing = false
    }

    private val beds = listOf(bed("dream/music.ogg", .42f), bed("dream/wind.ogg", .16f))
    private val clips = mutableMapOf<String, SceneAudioAsset>()
    private var fire: SceneAudioPlayer? = null
    private var fireLevel = 0f

    private fun bed(path: String, loudness: Float): Bed {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            context.assets.openFd(path).use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            player.isLooping = true
            player.prepare()
            Bed(player, loudness)
        } catch (error: IOException) {
            player.release()
            throw error
        }
    }

    private fun clip(name: String) = clips.getOrPut(name) { SceneAudioAsset.loadLocalFile("dream/$name.ogg") }

    /** [level] is the wanted loudness, 0 to 1. Silence is immediate because a microphone may be opening. */
    fun mix(level: Float, seconds: Float, hearth: Vector3) {
        for (bed in beds) {
            val goal = level * bed.loudness
            bed.level = if (level == 0f) 0f else bed.level + (goal - bed.level) * (seconds * 1.6f).coerceAtMost(1f)
            if (bed.level <= .001f) {
                if (bed.playing) bed.player.pause()
                bed.playing = false
            } else {
                // Every player call crosses a process boundary, so only make the ones that change something.
                if (abs(bed.level - bed.set) > .002f) {
                    bed.player.setVolume(bed.level, bed.level)
                    bed.set = bed.level
                }
                if (!bed.playing) bed.player.start()
                bed.playing = true
            }
        }
        if (level == 0f) {
            fire?.stop()
            fire = null
            fireLevel = 0f
        } else {
            fireLevel += (level * .75f - fireLevel) * (seconds * 1.6f).coerceAtMost(1f)
            val player = fire ?: SceneAudioPlayer(scene, clip("fire")).also {
                fire = it
                it.play(hearth, fireLevel, true)
            }
            player.setPosition(hearth)
            player.setVolume(fireLevel)
        }
    }

    fun once(name: String, at: Vector3, volume: Float) = scene.playSound(clip(name), at, volume)
    fun once(name: String, from: Entity, volume: Float) = scene.playSound(clip(name), from, volume)

    override fun close() {
        beds.forEach { it.player.release() }
        fire?.stop()
        fire = null
        clips.values.forEach { it.destroy() }
        clips.clear()
    }
}
