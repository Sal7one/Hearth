package com.sal7one.hearth.bench

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Model files in the app's external folder, so a computer can also copy them in over USB. */
class ModelStore(private val folder: File, privateRoot: File) {
    private val expanded = BenchArchives(privateRoot)
    fun paths(model: BenchModel): Map<String, File> = if (model.archive != null || model.stagedDirectory) expanded.paths(model)
        else model.files.associate { it.role to file(it) }
    suspend fun prepare(model: BenchModel) {
        model.files.forEach { verify(it) }
        when {
            model.archive != null -> expanded.prepare(model, file(checkNotNull(model.archive)))
            model.stagedDirectory -> expanded.prepareFiles(model, model.files.associateWith(::file))
        }
    }
    fun file(part: ModelFile) = File(folder, part.name)
    private fun verified(part: ModelFile) = File(folder, "${part.name}.sha256")
    fun present(model: BenchModel) = model.files.all { file(it).length() == it.bytes }

    /** Hashes a file once; the marker is only trusted while the file keeps its size and date. */
    suspend fun verify(part: ModelFile) = withContext(Dispatchers.IO) {
        val file = file(part)
        check(file.length() == part.bytes) { "${part.name} is missing or incomplete" }
        val stamp = "${part.sha256} ${file.lastModified()}"
        if (verified(part).takeIf(File::exists)?.readText() == stamp) return@withContext
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer); if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != part.sha256) { file.delete(); throw IOException("${part.name} did not match its published checksum and was deleted") }
        verified(part).writeText(stamp)
    }

    suspend fun download(model: BenchModel, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        folder.mkdirs()
        val missing = model.files.filter { file(it).length() != it.bytes }
        val needed = missing.sumOf { it.bytes - partial(it).length() }
        if (folder.usableSpace < needed + SPARE) throw IOException("Not enough free space: ${size(needed + SPARE)} needed, ${size(folder.usableSpace)} free")
        var done = model.bytes - missing.sumOf { it.bytes }
        for (part in missing) {
            fetch(part) { progress(done + it) }
            verify(part)
            done += part.bytes
        }
    }
    private fun partial(part: ModelFile) = File(folder, "${part.name}.part")

    private suspend fun fetch(part: ModelFile, progress: (Long) -> Unit) {
        val target = partial(part)
        val connection = URL(part.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000; connection.readTimeout = 60_000
            val start = target.length().takeIf { it in 1 until part.bytes } ?: 0
            if (start > 0) connection.setRequestProperty("Range", "bytes=$start-")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) throw IOException("${part.name}: the server answered $code")
            var written = if (code == HttpURLConnection.HTTP_PARTIAL) start else 0
            FileOutputStream(target, written > 0).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(1 shl 18)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer); if (count < 0) break
                        written += count
                        if (written > part.bytes) throw IOException("${part.name} is larger than published")
                        output.write(buffer, 0, count); progress(written)
                    }
                }
            }
            if (written != part.bytes) throw IOException("${part.name} stopped at ${size(written)} of ${size(part.bytes)}. Download again to continue.")
        } finally { connection.disconnect() }
        if (!target.renameTo(file(part))) throw IOException("Cannot store ${part.name}")
    }

    companion object {
        private const val SPARE = 500_000_000L
        fun size(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)
    }
}
