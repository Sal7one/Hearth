package com.sal7one.transiber.downloads

import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.models.SpeechComponents
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

/** The fixed 1.9 MB voice detector is the only reusable TinyASR component. */
internal object TinyAsrVadReuse {
    private val vad get() = TinyAsrCatalog.vad

    fun matchesPin(id: String): Boolean {
        if (!id.startsWith("tinyasr-") || !id.endsWith("-frontend")) return false
        val part = SpeechComponents.part(id) ?: return false
        return part.role == "frontend" && part.url == vad.url && part.bytes == vad.bytes && part.sha256 == vad.sha256
    }

    /** Copy only a bounded, authenticated snapshot. A stale or deleted original is a cache miss. */
    fun read(open: () -> InputStream?): ByteArray? {
        return try {
            val input = open() ?: return null
            DataInputStream(input).use { source ->
                val bytes = ByteArray(vad.bytes.toInt())
                source.readFully(bytes)
                if (source.read() != -1) return null
                val pin = DownloadIntegrity.Fingerprint(vad.bytes, vad.sha256)
                bytes.takeIf { DownloadIntegrity.fingerprint(it.inputStream(), vad.bytes) == pin }
            }
        } catch (_: IOException) { null }
        catch (_: SecurityException) { null }
    }
}
