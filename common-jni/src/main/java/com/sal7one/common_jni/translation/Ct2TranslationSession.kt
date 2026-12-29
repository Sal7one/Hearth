package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.hearth.core.Ct2TextTranslation
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object Ct2Native {
    init { System.loadLibrary("transiber_ct2") }
    external fun protocolVersion(): Int
    external fun create(path: ByteArray, mode: Int): Long
    external fun translate(handle: Long, text: ByteArray, target: ByteArray): ByteArray
    external fun cancel(handle: Long)
    external fun destroy(handle: Long)
}
internal interface Ct2Runtime {
    fun protocolVersion(): Int
    fun create(path: ByteArray,mode: Int): Long
    fun translate(handle: Long,text: ByteArray,target: ByteArray): ByteArray
    fun cancel(handle: Long)
    fun destroy(handle: Long)
}
private object JniCt2Runtime : Ct2Runtime {
    override fun protocolVersion()=Ct2Native.protocolVersion()
    override fun create(path: ByteArray,mode: Int)=Ct2Native.create(path,mode)
    override fun translate(handle: Long,text: ByteArray,target: ByteArray)=Ct2Native.translate(handle,text,target)
    override fun cancel(handle: Long)=Ct2Native.cancel(handle)
    override fun destroy(handle: Long)=Ct2Native.destroy(handle)
}
class Ct2TranslationSession private constructor(private val spec: Ct2ModelSpec, handle: Long,private val runtime: Ct2Runtime, private val arabicDialect: String) : CancellableTextTranslator {
    private val handle = AtomicLong(handle)
    private val cancelled = AtomicBoolean(false)
    override val id get() = spec.id
    override val directions get() = spec.directions
    override fun captionDirections(target: String) = spec.sources.asSequence()
        .filter { spec.supports(it, target) }
        .map { TranslationDirection(it, target) }.toSet()
    override val executionInfo get() = "CPU · CTranslate2 4.8.3 · Ruy · ${if(spec.quickMtInt8 || spec.tokenizerMode in 1..3) "INT8_FLOAT32" else "FLOAT32"} · 2 threads · greedy" + if (spec.tokenizerMode==2 || spec.tokenizerMode==4) " · $arabicDialect" else ""
    override suspend fun translate(text: String, direction: TranslationDirection): String {
        require(spec.supports(direction.source,direction.target)) { "${spec.label} does not support ${direction.source} → ${direction.target}" }
        return decode(text, direction.target)
    }

    /** SMaLL-100 takes a target prefix and the original text. Its input contains no
     * source tag. Only the live draft worker can use it before ASR reports a language. */
    internal suspend fun translateUnidentifiedDraft(text: String, target: String): String {
        require(spec.id == "ct2-small100-int8" && spec.tokenizerMode == 1 && target in spec.targets)
        require(text.isNotBlank() && text.length <= 240)
        return decode(text, target)
    }

    private suspend fun decode(text: String, targetLanguage: String): String = withContext(Dispatchers.IO) {
        val current=handle.get();check(current!=0L) { "CT2 session is closed" }
        val context=currentCoroutineContext()
        fun ensureRunning() {
            context.ensureActive()
            check(!cancelled.get() && handle.get()==current) { "CT2 translation cancelled or closed" }
        }
        ensureRunning()
        if (text.length <= Ct2TextTranslation.MAX_REQUEST_CHARACTERS && text.isStandaloneDecoration()) {
            return@withContext text
        }
        val normalized=TranslationLanguages.normalize(targetLanguage)
        val target=when { spec.tokenizerMode==2 || spec.tokenizerMode==4 -> arabicDialect; spec.tokenizerMode==1 && normalized=="fil" -> "tl"; else -> normalized }
        val targetBytes=target.toByteArray(Charsets.UTF_8)
        try {
            Ct2TextTranslation.translate(text, ::ensureRunning) { part ->
                runtime.translate(current, part.toByteArray(Charsets.UTF_8), targetBytes).toString(Charsets.UTF_8)
            }
        } catch (error: RuntimeException) {
            if (error is CancellationException ||
                (error.message != "CT2 returned no translation" && error.message != "CT2 returned empty text")
            ) throw error
            ensureRunning()
            throw EmptyTranslationOutputException(checkNotNull(error.message)).apply { initCause(error) }
        }
    }

    // Tiny OCR regions often contain a checkbox or punctuation. Sending them to a
    // text model can generate words from visual decoration, even with greedy decoding.
    private fun String.isStandaloneDecoration(): Boolean {
        var offset = 0
        var hasDecoration = false
        while (offset < length) {
            val codePoint = codePointAt(offset)
            offset += Character.charCount(codePoint)
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) ||
                codePoint == 0xFE0E || codePoint == 0xFE0F
            ) continue
            when (Character.getType(codePoint).toByte()) {
                Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
                Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> hasDecoration = true
                else -> return false
            }
        }
        return hasDecoration
    }
    override fun cancel() { cancelled.set(true);handle.get().takeIf { it!=0L }?.let(runtime::cancel) }
    override fun close() { cancelled.set(true);handle.getAndSet(0).takeIf { it!=0L }?.let(runtime::destroy) }
    companion object {
        fun open(directory: File,spec: Ct2ModelSpec, arabicDialect: String = "ar"): Ct2TranslationSession = openWithRuntime(directory,spec,JniCt2Runtime,arabicDialect)
        internal fun openWithRuntime(directory: File,spec: Ct2ModelSpec,runtime: Ct2Runtime, arabicDialect: String = "ar"): Ct2TranslationSession {
            JisrDialects.requireSupported(arabicDialect)
            val protocol=try { runtime.protocolVersion() } catch(e: LinkageError) { throw IllegalStateException("CT2 runtime is unavailable for this APK architecture: ${e.message}",e) }
            check(protocol==2) { "CT2 native runtime protocol mismatch; update the app runtime" }
            spec.verify(directory)
            val handle=runtime.create(directory.absolutePath.toByteArray(Charsets.UTF_8),spec.runtimeMode)
            check(handle!=0L) { "CT2 returned an invalid handle" }
            return Ct2TranslationSession(spec,handle,runtime,arabicDialect)
        }
    }
}
