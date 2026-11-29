package com.sal7one.hearth.desktop.runtime

import com.sal7one.common_jni.ocr.ComicNative
import com.sal7one.common_jni.ocr.JapaneseNative
import com.sal7one.common_jni.ocr.PaddleNative
import com.sal7one.common_jni.ocr.PaddleRecognizer
import com.sal7one.hearth.core.vision.*
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Real CPU ORT adapters using the same model pins, geometry and page processing as Android. */
class DesktopMangaOcr(directory: Path,profileId: String?=null) : AutoCloseable, PageOcrReader {
    private val closed=AtomicBoolean(false)
    private val page: PageOcrReader = PaddleArtifacts.desktopProfile(profileId)?.let { profile ->
        verifyArtifacts(directory, listOf(PaddleArtifacts.detector, profile.recognizer), VisionArtifact::installedFilename)
        DesktopNativeLibraries.load("hearth_desktop_ocr")
        DesktopPaddlePageReader(directory, profile)
    } ?: if (profileId == MangaArtifacts.lineProfileId) {
        verifyArtifacts(directory, MangaArtifacts.lineFiles, VisionArtifact::filename)
        DesktopNativeLibraries.load("hearth_desktop_ocr")
        MangaLinePageReader(directory.resolve(MangaArtifacts.lineDetector.filename),
            directory.resolve(MangaArtifacts.lineRecognizer.filename), directory.resolve(MangaArtifacts.lineVocabulary.filename),
            Runtime.getRuntime().availableProcessors().coerceIn(1, 6))
    } else openBubbleReader(directory, profileId)

    private fun openBubbleReader(directory: Path, profileId: String?): MangaPageOcr {
        require(profileId==null || profileId in setOf("manga-page","manga-koharu-page","manga-koharu-clean-page")) {"Unknown manga pipeline profile: $profileId"}
        val koharu=if(profileId==null)Files.exists(directory.resolve("${MangaArtifacts.koharuDetector.id}.onnx")) else profileId!="manga-page"
        val cleanup=if(profileId==null)koharu && Files.exists(directory.resolve("${MangaArtifacts.inpainter.id}.onnx")) else profileId=="manga-koharu-clean-page"
        val artifacts=if(cleanup)MangaArtifacts.filesForKoharuCleanup else if(koharu)MangaArtifacts.filesForKoharu else MangaArtifacts.files
        verifyArtifacts(directory, artifacts, VisionArtifact::installedFilename)
        val detector=DesktopComicRegionDetector(directory.resolve("${if(koharu)MangaArtifacts.koharuDetector.id else MangaArtifacts.detector.id}.onnx"),koharu)
        var preview: DesktopComicRegionDetector?=null
        var inpainter: DesktopMangaInpainter?=null
        return try {
            if(koharu)preview=DesktopComicRegionDetector(directory.resolve("${MangaArtifacts.detector.id}.onnx"),false)
            if(cleanup)inpainter=DesktopMangaInpainter(directory.resolve("${MangaArtifacts.inpainter.id}.onnx"))
            MangaPageOcr(detector,DesktopMangaRegionReader(directory),preview,if(koharu)180_000 else 45_000,inpainter)
        } catch(error: Throwable) {try{detector.close()}finally{try{preview?.close()}finally{inpainter?.close()}};throw error}
    }
    override fun recognize(pixels: IntArray,width: Int,height: Int,progress: PageOcrProgress): List<PageText> {
        check(!closed.get()) { "Manga OCR is closed" }
        return page.recognize(pixels,width,height,progress)
    }
    override fun cancel() {if(!closed.get())page.cancel()}
    override fun close() {if(closed.compareAndSet(false,true))page.close()}
    companion object {
        fun runtimeIssue(): String? = DesktopNativeLibraries.readiness("hearth_desktop_ocr")
        /** Package check without opening a model, image, device or remote connection. */
        fun verifyRuntimeContract() {
            check(runtimeIssue() == null) { "Bundled Manga OCR runtime is unavailable" }
            fun rejectsRetiredHandle(call: () -> Unit) {
                var rejected = false
                try { call() } catch (e: IllegalStateException) { rejected = e.message.orEmpty().contains("closed",true) }
                check(rejected) { "Packaged OCR JNI did not reject a retired handle" }
            }
            rejectsRetiredHandle { ComicNative.detect(0,intArrayOf(0),1,1) }
            rejectsRetiredHandle { ComicNative.inpaint(0,intArrayOf(0),1,1,intArrayOf(0,0,1)) }
            rejectsRetiredHandle { JapaneseNative.recognize(0,intArrayOf(0),1,1) }
            rejectsRetiredHandle { PaddleNative.recognize(0,intArrayOf(0),1,1,640) }
            MangaLinePageReader.verifyNativeContract()
        }
        private fun verifyArtifacts(directory: Path, artifacts: List<VisionArtifact>, relativePath: (VisionArtifact) -> String) {
            for (asset in artifacts) {
                val file = directory.resolve(relativePath(asset))
                check(Files.isRegularFile(file) && Files.size(file) == asset.bytes && sha(file) == asset.sha256) {
                    "Manga model checksum/size failed: ${asset.id}. Repair or import the pinned bundle."
                }
            }
        }
        private fun sha(path: Path): String {
            val digest=MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input -> val buffer=ByteArray(65536);while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)} }
            return digest.digest().joinToString("") {"%02x".format(it)}
        }
    }
}

private class DesktopPaddlePageReader(directory: Path, private val profile: PaddleProfile) : PageOcrReader {
    private val recognizer = PaddleRecognizer(
        directory.resolve(PaddleArtifacts.detector.installedFilename).toFile(),
        directory.resolve(profile.recognizer.installedFilename).toFile(),
        readDictionary(),
    )

    private fun readDictionary(): List<String> {
        val bytes = javaClass.getResourceAsStream("/ocr/${profile.id}.json")?.use { it.readNBytes(256_001) }
            ?: error("Packaged PaddleOCR dictionary is missing: ${profile.id}")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(bytes.size <= 256_000 && hash == profile.dictionarySha256) { "Packaged PaddleOCR dictionary checksum failed" }
        return Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonArray.map { it.jsonPrimitive.content }
    }

    override fun recognize(pixels: IntArray, width: Int, height: Int, progress: PageOcrProgress): List<PageText> {
        if (!progress.isCurrent()) return emptyList()
        progress.stage(PageOcrStage.RECOGNITION)
        val lines = recognizer.recognize(pixels, width, height, 640)
        if (!progress.isCurrent()) return emptyList()
        check(lines.size <= 64) { "Page exceeds 64 text regions. Draw a smaller area." }
        val result = lines.map { line ->
            val bounds = OcrRect(line.x, line.y, line.width, line.height)
            check(bounds.x >= 0 && bounds.y >= 0 && bounds.width > 0 && bounds.height > 0 &&
                bounds.right <= width && bounds.bottom <= height) { "PaddleOCR returned a line outside the image" }
            PageText(OcrRegion(bounds, line.confidence), OcrText.logical(line.text, profile.id == "arabic"))
        }.filter { it.text.isNotBlank() }.distinctBy { it.region.bounds }
        progress.detected(result.map { it.region })
        progress.recognized(result)
        return result
    }

    override fun cancel() = recognizer.cancel()
    override fun close() = recognizer.close()
}
private class DesktopMangaInpainter(model: Path): MangaPageInpainter {
    private val handle=AtomicLong(ComicNative.createInpainter(model.toAbsolutePath().toString().toByteArray(Charsets.UTF_8)))
    override fun inpaint(pixels: IntArray,width: Int,height: Int,mask: ComicMask): MangaPatch {
        val id=handle.get();check(id!=0L){"Manga inpainter is closed"}
        return MangaPatch.fromNative(ComicNative.inpaint(id,pixels,width,height,mask.nativeSpans()))
    }
    override fun cancel(){handle.get().takeIf {it!=0L}?.let(ComicNative::cancel)}
    override fun close(){handle.getAndSet(0).takeIf {it!=0L}?.let(ComicNative::destroy)}
}
private class DesktopComicRegionDetector(model: Path,koharu: Boolean): ComicRegionDetector {
    private val handle=AtomicLong(model.toAbsolutePath().toString().toByteArray(Charsets.UTF_8).let {if(koharu)ComicNative.createKoharu(it) else ComicNative.create(it)})
    override fun detect(pixels: IntArray,width: Int,height: Int): List<ComicDetection> {
        val id=handle.get();check(id!=0L) {"Comic detector is closed"}
        return ComicNative.detect(id,pixels,width,height).map { ComicDetection.fromNative(it,width,height) }
    }
    override fun cancel() {handle.get().takeIf {it!=0L}?.let(ComicNative::cancel)}
    override fun close() {handle.getAndSet(0L).takeIf {it!=0L}?.let(ComicNative::destroy)}
}
private class DesktopMangaRegionReader(directory: Path): MangaRegionReader {
    private val vocabulary: List<String> = javaClass.getResourceAsStream("/ocr/manga.json")?.use { input ->
        val bytes=input.readBytes()
        check(bytes.size<=100_000 && MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}==MangaArtifacts.vocabularySha256) {"Packaged Manga vocabulary checksum failed"}
        Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonArray.map {it.jsonPrimitive.content}.also {check(it.size==6144)}
    } ?: error("Packaged Manga vocabulary is missing")
    private val handle=AtomicLong(JapaneseNative.create(1,
        directory.resolve("${MangaArtifacts.encoder.id}.onnx").toAbsolutePath().toString().toByteArray(Charsets.UTF_8),
        directory.resolve("${MangaArtifacts.decoder.id}.onnx").toAbsolutePath().toString().toByteArray(Charsets.UTF_8),byteArrayOf()))
    override fun read(pixels: IntArray,width: Int,height: Int): String {
        val id=handle.get();check(id!=0L) {"Manga reader is closed"}
        return JapaneseNative.recognize(id,pixels,width,height).joinToString("\n") { row ->
            check(row.size>=5) {"Invalid Manga reader result"}
            buildString {for(token in row.drop(5)) {
                check(token in vocabulary.indices) {"Manga token is outside its vocabulary"}
                if(token !in 0..3)append(vocabulary[token].removePrefix("##"))
            }}.trim()
        }
    }
    override fun cancel() {handle.get().takeIf {it!=0L}?.let(JapaneseNative::cancel)}
    override fun close() {handle.getAndSet(0L).takeIf {it!=0L}?.let(JapaneseNative::destroy)}
}
