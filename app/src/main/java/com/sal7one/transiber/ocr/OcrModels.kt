package com.sal7one.transiber.ocr

import android.content.Context
import com.sal7one.common_jni.ocr.PaddleOcr
import com.sal7one.common_jni.ocr.OcrEngine
import com.sal7one.common_jni.ocr.JapaneseOcr
import com.sal7one.common_jni.ocr.MangaLineOcr
import com.sal7one.common_jni.ocr.MangaPageEngine
import com.sal7one.hearth.core.vision.MangaArtifacts
import com.sal7one.hearth.core.vision.PaddleArtifacts
import com.sal7one.hearth.core.vision.VisionArtifact
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class OcrAsset(val id: String, val repository: String, val revision: String, val bytes: Long, val sha256: String,
    val owner: String = "PaddlePaddle", val remoteFile: String = "inference.onnx", val installedFilename: String = "$id.onnx") {
    val url get() = "https://huggingface.co/$owner/$repository/resolve/$revision/$remoteFile"
    val filename get() = if(owner == "PaddlePaddle") "$repository.onnx" else installedFilename
    val modelCard get() = "https://huggingface.co/$owner/$repository"
    val filesUrl get() = "$modelCard/tree/$revision"
    val license get() = when(owner) { "rtr46" -> "LGPL-3.0"; "ShiniShiho" -> "Other · Manga109 academic-data terms"; else -> "Apache-2.0" }
    val licenseUrl get() = "$modelCard/blob/$revision/README.md"
    val originalModelCard get() = when (owner) {
        "PaddlePaddle" -> "https://github.com/PaddlePaddle/PaddleOCR"
        "onnx-community" -> "https://huggingface.co/kha-white/manga-ocr-base"
        else -> modelCard
    }
}
internal data class OcrProfile(
    val id: String, val label: String, val languages: Set<String>, val asset: OcrAsset,
    val engine: String = "paddle", val extraAssets: List<OcrAsset> = emptyList(),
    val description: String = "Horizontal printed text · Apache-2.0",
    val detector: OcrAsset? = null,
    val dictionaryId: String = id,
) {
    val paddleDetector get() = detector ?: OcrCatalog.detector
    val assets get() = if (engine == "paddle") listOf(paddleDetector, asset) else listOf(asset) + extraAssets
    val live get() = engine == "paddle"
    val pageReader get() = engine == "manga-page" || id == MangaArtifacts.lineProfileId
    val family get() = if (pageReader) "manga" else engine
}
internal object OcrCatalog {
    private fun VisionArtifact.asset() = OcrAsset(id,repository,revision,bytes,sha256,owner,filename,installedFilename)
    val detector = PaddleArtifacts.detector.asset()
    val tinyDetector = OcrAsset("ocr-v6-tiny-detector", "PP-OCRv6_tiny_det_onnx",
        "2ba1506c0380b8f0b03dd142459aac66d4421f6c", 1780590,
        "193bab7a04fca699a6c82e6abb5b81bdb28177f0abd4062552b04908dafb19f8")
    private val tinyRecognizer = OcrAsset("ocr-v6-tiny-recognizer", "PP-OCRv6_tiny_rec_onnx",
        "2612ab37152ae0a677521bae4e1e3d4fb4cf7c30", 4462639,
        "9ef676d6ed3c88256a2d92c640c44f25b0c40947e111b14b8be8f594091563e6")
    private val arabic = PaddleArtifacts.profiles.single { it.id == "arabic" }
    val comicDetector = MangaArtifacts.detector.asset()
    val koharuDetector = MangaArtifacts.koharuDetector.asset()
    val mangaInpainter = MangaArtifacts.inpainter.asset()
    val mangaLineDetector = MangaArtifacts.lineDetector.asset()
    val mangaLineRecognizer = MangaArtifacts.lineRecognizer.asset()
    val mangaLineVocabulary = MangaArtifacts.lineVocabulary.asset()
    val lineProfile = OcrProfile(MangaArtifacts.lineProfileId, "Japanese & Chinese · Fast manga lines", setOf("ja", "zh"),
        mangaLineDetector, "manga-lines", listOf(mangaLineRecognizer, mangaLineVocabulary),
        "PP-OCRv6 Manga detects and reads vertical and horizontal text lines in one page scan. CPU · Apache-2.0")
    // Publisher language table, checked 2026-09-20; tied to each pinned recognition artifact.
    // https://www.paddleocr.ai/latest/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5_multi_languages.html
    // Latin profile's Serbian/Kurdish are Latin-script; choose the Arabic reader for Arabic-script Kurdish.
    private val readerProfiles = PaddleArtifacts.profiles.map {
        OcrProfile(it.id, it.label, it.languages, it.recognizer.asset())
    } + listOf(
        OcrProfile("v6-tiny", "PP-OCRv6 Tiny · English and Chinese", setOf("en", "zh"), tinyRecognizer,
            description = "Small reader for live subtitles. Try the Latin or CJK reader for difficult print. · Apache-2.0",
            detector = tinyDetector),
        OcrProfile("arabic-live", "Arabic subtitles · PP-OCRv6 + v5", setOf("ar"), arabic.recognizer.asset(),
            description = "The Tiny detector finds text. The Arabic v5 reader recognizes the words. · Apache-2.0",
            detector = tinyDetector, dictionaryId = arabic.id),
        OcrProfile("manga","Japanese · Manga bubble",setOf("ja"),MangaArtifacts.encoder.asset(),"manga",
            listOf(MangaArtifacts.decoder.asset()),"Draw around one bubble. Vertical/horizontal Japanese and furigana · Experimental · Apache-2.0"),
        OcrProfile("meiki","Japanese · Meiki text lines",setOf("ja"),OcrAsset("ocr-meiki-detector","meiki.text.detect.v0","a9cffa4f60cbf72ddb87edf19c6f98a01cd042e6",14503825,"40b6a016667745cae7d3055929ae3b8b1e7716aac795f5904cd3c2c7c3b8404b","rtr46","meiki.text.detect.v0.1.960x544.onnx"),"meiki",listOf(OcrAsset("ocr-meiki-reader","meiki.txt.recognition.v0","a28cf5874dc2438ebb1c86336be26bcec51e3375",18593254,"3e96bc772fbee9717e536a6353032bb944c3382dd2f6960ef4890decda43b000","rtr46","meiki.text.rec.v0.960x32.onnx"),OcrAsset("ocr-meiki-vertical","meiki.txt.recognition.v0","a28cf5874dc2438ebb1c86336be26bcec51e3375",12872961,"2c2a83a23bc3b7e6c63962175f507ecc6c5e85cc174f17bdec37d9bbd0bf895a","rtr46","meiki.text.rec.v0.vertical.32x480.onnx")),"Japanese line detection and recognition. Vertical reader is beta · Experimental · LGPL-3.0 model weights"),
    )
    // Reuse the exact existing reader weights. Upgrading to automatic pages adds only the 11.1 MB detector.
    private val manualManga get() = readerProfiles.first { it.id == "manga" }
    val pageProfile get() = OcrProfile("manga-page","Japanese · Automatic manga page",setOf("ja"),manualManga.asset,
        "manga-page",manualManga.extraAssets+comicDetector,"Find text and speech bubbles automatically, then read each region. Japanese · CPU · Experimental · Apache-2.0")
    val koharuProfile get() = OcrProfile("manga-koharu-page","Japanese · Koharu manga segmentation",setOf("ja"),manualManga.asset,
        "manga-page",manualManga.extraAssets+listOf(koharuDetector,comicDetector),"Quick highlights, then Koharu RF-DETR pixel masks, panels and bubbles. Japanese · CPU · Experimental · About 2 GB runtime memory; quality pass can take a minute · Manga109 academic-data terms; read the model card.")
    val koharuCleanupProfile get() = OcrProfile("manga-koharu-clean-page","Japanese · Koharu manga + cleanup",setOf("ja"),manualManga.asset,
        "manga-page",koharuProfile.extraAssets+mangaInpainter,"Koharu pixel segmentation, Manga OCR and LaMa neural text cleanup. Japanese · CPU · Experimental · High memory use · Detector weights have Manga109 academic-data terms.")
    val profiles get() = readerProfiles.toMutableList().apply {
        val index = indexOfFirst { it.id == "manga" }
        addAll(index, listOf(lineProfile, pageProfile, koharuProfile, koharuCleanupProfile))
    }.toList()
    val assets get() = profiles.flatMap { it.assets }.distinctBy { it.id }
    fun find(id: String) = assets.firstOrNull { it.id == id }
    fun profile(id: String) = profiles.firstOrNull { it.id == id } ?: error("Unknown OCR profile: $id")
}
/** Shared download/import sink: content identity, bounded staging, atomic publication. */
internal class OcrModels(private val root: File) {
    fun file(asset: OcrAsset) = File(root, asset.installedFilename)
    fun installed(asset: OcrAsset) = file(asset).let { it.isFile && it.length() == asset.bytes }
    fun ready(profile: OcrProfile) = profile.assets.all(::installed)
    fun missing(profile: OcrProfile) = profile.assets.filterNot(::installed)
    fun effectiveProfile(selection: OcrSelection): OcrProfile =
        if (selection.canUseFasterMangaReader && ready(OcrCatalog.lineProfile)) OcrCatalog.lineProfile else selection.profile
    fun import(input: InputStream, expected: OcrAsset? = null, cancelled: () -> Unit = {}): OcrAsset {
        root.mkdirs(); val temp = File.createTempFile("ocr-import-", ".part", root)
        try {
            val digest = MessageDigest.getInstance("SHA-256"); var total = 0L
            temp.outputStream().use { out ->
                val buffer = ByteArray(65536)
                while(true) { cancelled(); val count = input.read(buffer); if(count < 0) break
                    total += count; require(total <= (expected?.bytes ?: OcrCatalog.assets.maxOf { it.bytes })) { "OCR file exceeds supported model size" }
                    digest.update(buffer,0,count); out.write(buffer,0,count)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val asset = OcrCatalog.assets.firstOrNull { it.bytes == total && it.sha256 == sha } ?: error("OCR file checksum is not in the supported catalog. Use the exact files linked in Models.")
            require(expected == null || expected.id == asset.id) { "Downloaded OCR model does not match the selected model" }
            cancelled(); Files.move(temp.toPath(),file(asset).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            return asset
        } finally { temp.delete() }
    }
    fun open(context: Context, profile: OcrProfile): OcrEngine {
        com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(context, "OCR")
        for(asset in profile.assets) {
            val path = file(asset); check(installed(asset)) { "Download or import ${asset.filename} first" }
            val hash = path.inputStream().use { input -> val digest=MessageDigest.getInstance("SHA-256");val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)};digest.digest().joinToString(""){"%02x".format(it)} }
            check(hash == asset.sha256) { "Installed OCR model checksum failed: ${asset.id}" }
        }
        if (profile.id == MangaArtifacts.lineProfileId) return MangaLineOcr(
            file(OcrCatalog.mangaLineDetector), file(OcrCatalog.mangaLineRecognizer), file(OcrCatalog.mangaLineVocabulary),
        )
        if(profile.engine == "meiki")return JapaneseOcr(2,file(profile.asset),file(profile.extraAssets[0]),file(profile.extraAssets[1]))
        val vocabularyId = if (profile.engine == "manga-page") "manga" else profile.dictionaryId
        val array=JSONArray(context.assets.open("ocr/$vocabularyId.json").bufferedReader().use { it.readText() })
        if(profile.engine == "manga-page") {
            val reader=JapaneseOcr(1,file(profile.asset),file(profile.extraAssets[0]),vocabulary=(0 until array.length()).map(array::getString))
            val koharu=profile.assets.any {it.id == MangaArtifacts.koharuDetector.id}
            return try { MangaPageEngine(file(if(koharu)OcrCatalog.koharuDetector else OcrCatalog.comicDetector),reader,koharu,
                if(koharu)file(OcrCatalog.comicDetector) else null,
                if(profile.assets.any {it.id==MangaArtifacts.inpainter.id})file(OcrCatalog.mangaInpainter) else null) }
                catch(error: Throwable) { reader.close();throw error }
        }
        if(profile.engine == "manga")return JapaneseOcr(1,file(profile.asset),file(profile.extraAssets[0]),vocabulary=(0 until array.length()).map(array::getString))
        return PaddleOcr(file(profile.paddleDetector),file(profile.asset),(0 until array.length()).map(array::getString))
    }
}
