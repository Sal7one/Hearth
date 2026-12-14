package com.sal7one.transiber.translation

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * API roots, not individual translate URLs. DeepL Pro uses https://api.deepl.com/v2.
 * Every built-in provider can detect the source language from the text.
 */
enum class TextTranslationProvider(
    val id: String, val label: String, val defaultEndpoint: String, val sourceUrl: String,
    /** True when the provider can detect the spoken language from the text. */
    val autoSource: Boolean = false,
) {
    GOOGLE("google", "Google Cloud Translation", "https://translation.googleapis.com/language/translate/v2",
        "https://docs.cloud.google.com/translate/docs/basic/translating-text", autoSource = true),
    AZURE("azure", "Microsoft Azure Translator", "https://api.cognitive.microsofttranslator.com",
        "https://learn.microsoft.com/en-us/azure/ai-services/translator/text-translation/reference/v3/reference", autoSource = true),
    DEEPL("deepl", "DeepL", "https://api-free.deepl.com/v2",
        "https://developers.deepl.com/api-reference/translate/request-translation", autoSource = true),
    LIBRETRANSLATE("libretranslate", "LibreTranslate", "https://libretranslate.com",
        "https://docs.libretranslate.com/guides/api_usage/", autoSource = true);
    internal val supportsTextBatch get() = this != LIBRETRANSLATE
    companion object { fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: error("Unknown text translation provider: $id") }
}

data class CloudTranslationConnection(
    val provider: TextTranslationProvider, val endpoint: String, val key: String, val region: String = "",
) {
    override fun toString() = "CloudTranslationConnection(provider=${provider.id}, key=<redacted>)"
}

/** Maps contain only discovered capabilities. Base app codes retain the exact provider wire code. */
data class CloudTranslationLanguages(
    val sourceCodes: Map<String, String>,
    val targetCodes: Map<String, String>,
    /** Empty means the provider advertises every source/target combination. Libre always supplies edges. */
    val targetsBySource: Map<String, Set<String>> = emptyMap(),
) {
    val sourceLanguages: Set<String> get() = sourceCodes.keys
    val targetLanguages: Set<String> get() = targetCodes.keys
    internal fun hasPair(from: String, to: String): Boolean =
        from != to && from in sourceCodes && to in targetCodes &&
            (targetsBySource.isEmpty() || to in targetsBySource[from].orEmpty())
    fun supports(source: String, target: String): Boolean = try {
        hasPair(CloudTranslationProtocol.normalize(source), CloudTranslationProtocol.normalize(target))
    } catch (_: IllegalArgumentException) { false }
    fun requirePair(source: String, target: String) {
        require(supports(source, target)) { "This connection does not advertise translation from $source to $target. Refresh supported languages or choose another pair." }
    }
    fun apiSource(code: String): String = sourceCodes[CloudTranslationProtocol.normalize(code)] ?: error("Unsupported source language: $code")
    fun apiTarget(code: String): String = targetCodes[CloudTranslationProtocol.normalize(code)] ?: error("Unsupported target language: $code")
}

/**
 * Pure protocol only; callers must disable HTTP redirects and gate network use by flavor.
 * Never log requests/connection bodies or headers: they contain keys or conversation text.
 * Google authentication header is documented with this exact v2 translate URL:
 * https://docs.cloud.google.com/docs/authentication/api-keys-use
 * Azure languages: https://learn.microsoft.com/en-us/rest/api/translator/translator/languages?view=rest-translator-v3.0
 * DeepL text translation stays on v2; language discovery uses the sibling v3 resource endpoint:
 * https://developers.deepl.com/docs/languages/migrating-from-v2-languages
 * Libre directed targets: https://docs.libretranslate.com/api/operations/languages/
 */
object CloudTranslationProtocol {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val codePattern = Regex("[a-zA-Z]{2,3}(?:[-_][a-zA-Z0-9]{2,8})*")
    fun normalize(code: String): String {
        require(codePattern.matches(code)) { "Invalid language code: $code" }
        return when (val base = code.lowercase(Locale.ROOT).replace('_', '-').substringBefore('-')) {
            "iw" -> "he"; "tl" -> "fil"; "no" -> "nb"; "in" -> "id"; "ji" -> "yi"
            else -> base
        }
    }

    fun sameEndpoint(provider: TextTranslationProvider, first: String, second: String): Boolean = runCatching {
        endpoint(CloudTranslationConnection(provider, first, "")) == endpoint(CloudTranslationConnection(provider, second, ""))
    }.getOrDefault(false)

    fun translateRequest(connection: CloudTranslationConnection, text: String, source: String, target: String,
                         languages: CloudTranslationLanguages? = null): Request =
        translateTextRequest(connection, listOf(text), source, target, languages)

    /**
     * Requests source-language detection using the provider's wire format.
     * Local/directional translators cannot do this and must keep requiring an explicit source.
     */
    fun translateAutoRequest(connection: CloudTranslationConnection, text: String, target: String,
                             languages: CloudTranslationLanguages? = null): Request {
        require(connection.provider.autoSource) { "${connection.provider.label} cannot detect the source language" }
        return buildTranslateRequest(connection, listOf(text), null, target, languages)
    }

    internal fun translateTextRequest(connection: CloudTranslationConnection, texts: List<String>, source: String, target: String,
                                      languages: CloudTranslationLanguages? = null): Request =
        buildTranslateRequest(connection, texts, source, target, languages)

    private fun buildTranslateRequest(connection: CloudTranslationConnection, texts: List<String>, source: String?, target: String,
                                      languages: CloudTranslationLanguages?): Request {
        require(texts.size in 1..8 && texts.all { it.isNotBlank() } && texts.sumOf { it.length.toLong() } <= 5000) {
            "Translation accepts 1–8 texts and up to 5,000 characters"
        }
        require(texts.size == 1 || connection.provider.supportsTextBatch) { "This connection only accepts one text at a time" }
        if (source != null) {
            require(normalize(source) != normalize(target)) { "Choose different source and destination languages" }
            languages?.requirePair(source, target)
        }
        val from = source?.let { languages?.apiSource(it) ?: defaultCode(connection.provider, it, false) }
        val to = languages?.apiTarget(target) ?: defaultCode(connection.provider, target, true)
        val url = endpoint(connection)
        // The public LibreTranslate instance requires a key even though its language catalog is public.
        // A self-hosted instance can choose to allow keyless translation.
        val request = authorized(connection, needsKey = connection.provider != TextTranslationProvider.LIBRETRANSLATE ||
            url.host == "libretranslate.com")
        val body: String
        when (connection.provider) {
            TextTranslationProvider.GOOGLE -> {
                request.url(url)
                body = JSONObject().put("q", JSONArray(texts)).put("target", to).put("format", "text")
                    .apply { if (from != null) put("source", from) }.toString()
            }
            TextTranslationProvider.AZURE -> {
                request.url(child(url, "translate").newBuilder().addQueryParameter("api-version", "3.0")
                    .addQueryParameter("to", to).addQueryParameter("textType", "plain")
                    .apply { if (from != null) addQueryParameter("from", from) }.build())
                body = JSONArray(texts.map { JSONObject().put("Text", it) }).toString()
            }
            TextTranslationProvider.DEEPL -> {
                request.url(child(url, "translate"))
                body = JSONObject().put("text", JSONArray(texts)).put("target_lang", to)
                    .apply { if (from != null) put("source_lang", from) }.toString()
            }
            TextTranslationProvider.LIBRETRANSLATE -> {
                request.url(child(url, "translate"))
                body = JSONObject().put("q", texts.single()).put("source", from ?: "auto").put("target", to).put("format", "text")
                    .apply { if (connection.key.isNotBlank()) put("api_key", connection.key.trim()) }.toString()
            }
        }
        return request.post(body.toRequestBody(jsonType)).build()
    }

    fun languageRequests(connection: CloudTranslationConnection): List<Request> {
        val url = child(endpoint(connection), "languages")
        return when (connection.provider) {
            TextTranslationProvider.GOOGLE -> listOf(authorized(connection, true).url(url).get().build())
            TextTranslationProvider.AZURE -> listOf(Request.Builder().url(url.newBuilder().addQueryParameter("api-version", "3.0")
                .addQueryParameter("scope", "translation").build()).get().build()) // Discovery requires no auth.
            TextTranslationProvider.DEEPL -> listOf(authorized(connection, true).url(
                deepLLanguagesUrl(connection).newBuilder().addQueryParameter("resource", "translate_text").build()
            ).get().build())
            TextTranslationProvider.LIBRETRANSLATE -> listOf(Request.Builder().url(url).get().build())
        }
    }

    /** Google returned entities are left untouched; Android consumer may decode them once, for Google only. */
    fun parseTranslation(provider: TextTranslationProvider, body: String): String =
        parseTranslationTexts(provider, body, 1, requireText = true).single()

    internal fun parseTranslationTexts(provider: TextTranslationProvider, body: String, expected: Int, requireText: Boolean = false): List<String> = parse(provider, body) { json ->
        require(expected in 1..8)
        fun ordered(array: JSONArray, text: (JSONObject) -> String): List<String> {
            require(array.length() == expected) { "Expected $expected translation results, got ${array.length()}" }
            return List(expected) { text(array.getJSONObject(it)) }
        }
        val translations = when (provider) {
            TextTranslationProvider.GOOGLE -> ordered((json as JSONObject).getJSONObject("data").getJSONArray("translations")) { it.strictString("translatedText") }
            TextTranslationProvider.AZURE -> ordered(json as JSONArray) { single(it.getJSONArray("translations")).strictString("text") }
            TextTranslationProvider.DEEPL -> ordered((json as JSONObject).getJSONArray("translations")) { it.strictString("text") }
            TextTranslationProvider.LIBRETRANSLATE -> {
                require(expected == 1)
                listOf((json as JSONObject).strictString("translatedText"))
            }
        }
        require(!requireText || translations.all { it.isNotBlank() }) { "Empty translated text" }
        translations
    }

    fun parseLanguages(provider: TextTranslationProvider, bodies: List<String>): CloudTranslationLanguages = parse(provider, bodies.singleOrNull()) { json ->
        fun list(array: JSONArray, key: String): List<String> {
            require(array.length() in 1..1000) { "Empty or oversized language list" }
            return (0 until array.length()).map { array.getJSONObject(it).strictString(key) }
        }
        when (provider) {
            TextTranslationProvider.GOOGLE -> {
                val rawCodes = list((json as JSONObject).getJSONObject("data").getJSONArray("languages"), "language")
                val map = codes(provider, rawCodes, false)
                CloudTranslationLanguages(map, codes(provider, rawCodes, true))
            }
            TextTranslationProvider.AZURE -> {
                val languages = (json as JSONObject).getJSONObject("translation")
                require(languages.length() in 1..1000)
                val raw = languages.keys().asSequence().toList()
                // A translation scope key is explicitly documented as both a source and a target.
                raw.forEach { languages.getJSONObject(it) }
                CloudTranslationLanguages(codes(provider, raw, false), codes(provider, raw, true))
            }
            TextTranslationProvider.DEEPL -> {
                val array = json as JSONArray
                require(array.length() in 1..1000) { "Empty or oversized language list" }
                val sources = mutableListOf<String>()
                val targets = mutableListOf<String>()
                val seen = mutableSetOf<String>()
                for (index in 0 until array.length()) {
                    val language = array.getJSONObject(index)
                    val code = language.strictString("lang").also { normalize(it) }
                    require(seen.add(code.lowercase(Locale.ROOT))) { "Duplicate DeepL language" }
                    val source = language.strictBoolean("usable_as_source")
                    val target = language.strictBoolean("usable_as_target")
                    // No beta/external opt-in is requested. Do not expose unavailable variants
                    // if a proxy returns more than the stable resource's advertised languages.
                    if (language.strictString("status") == "stable") {
                        if (source) sources += code
                        if (target) targets += code
                    }
                }
                require(sources.isNotEmpty() && targets.isNotEmpty()) { "No stable DeepL translation languages" }
                CloudTranslationLanguages(codes(provider, sources, false), codes(provider, targets, true))
            }
            TextTranslationProvider.LIBRETRANSLATE -> {
                val array = json as JSONArray
                val rawSources = list(array, "code")
                require(rawSources.distinct().size == rawSources.size) { "Duplicate LibreTranslate source language" }
                val sourceMap = codes(provider, rawSources, false)
                val rawEdges = (0 until array.length()).associate { i ->
                    val row = array.getJSONObject(i)
                    val targets = row.getJSONArray("targets")
                    require(targets.length() <= 1000)
                    row.strictString("code") to (0 until targets.length()).map { j ->
                        (targets.get(j) as? String ?: error("Invalid target language")).also { normalize(it) }
                    }
                }
                val targetMap = codes(provider, rawEdges.values.flatten(), true)
                // Use only edges belonging to the retained wire source. Never turn this into an all-pairs set.
                val edges = sourceMap.mapValues { (_, wire) ->
                    // Base-code UI cannot represent two wire variants independently. Keep only
                    // edges to the chosen exact target variant, instead of inventing cross-variant support.
                    rawEdges.getValue(wire).filter { targetMap[normalize(it)] == it }.map(::normalize).toSet()
                }
                CloudTranslationLanguages(sourceMap, targetMap, edges)
            }
        }
    }

    private fun codes(provider: TextTranslationProvider, values: List<String>, target: Boolean): Map<String, String> {
        val map = linkedMapOf<String, String>()
        values.sorted().forEach { raw ->
            val normalized = normalize(raw)
            val current = map[normalized]
            if (current == null || preference(provider, normalized, raw, target) > preference(provider, normalized, current, target)) map[normalized] = raw
        }
        return map
    }
    private fun preference(provider: TextTranslationProvider, base: String, raw: String, target: Boolean): Int {
        if (raw.equals(defaultCode(provider, base, target), true)) return 3
        if (raw.equals(base, true)) return 2
        return 1
    }
    /** Used only without a discovered mapping. This maps wire syntax, never claims language support. */
    // Explicit variant choices (when present in discovery): EN-US, PT-PT, ZH-HANS.
    // https://github.com/DeepL/deepl-api-prompts/blob/main/llms.md lists the provider wire conventions.
    private fun defaultCode(provider: TextTranslationProvider, value: String, target: Boolean): String {
        val code = normalize(value)
        return when (provider) {
            TextTranslationProvider.AZURE -> when (code) { "zh" -> "zh-Hans"; "sr" -> "sr-Cyrl"; else -> code }
            TextTranslationProvider.GOOGLE -> when (code) { "zh" -> "zh-CN"; "nb" -> "no"; else -> code }
            TextTranslationProvider.DEEPL -> if (target) when (code) {
                "en" -> "EN-US"; "pt" -> "PT-PT"; "zh" -> "ZH-HANS"; else -> code.uppercase(Locale.ROOT)
            } else code.uppercase(Locale.ROOT)
            TextTranslationProvider.LIBRETRANSLATE -> code
        }
    }
    internal fun endpoint(connection: CloudTranslationConnection): HttpUrl {
        // Do not echo a rejected URL; it may contain credentials supplied accidentally.
        val input = connection.endpoint.trim()
        require(input.isNotEmpty() && input.none { it.isWhitespace() || it == '\\' }) { "Enter an HTTPS API root without spaces" }
        val url = input.toHttpUrlOrNull() ?: error("Enter a valid HTTPS API root")
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            "API root must use HTTPS without credentials, query parameters, or a fragment"
        }
        return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/').ifBlank { "/" }).build()
    }
    private fun child(root: HttpUrl, path: String) = root.newBuilder().addPathSegment(path).build()
    private fun deepLLanguagesUrl(connection: CloudTranslationConnection): HttpUrl {
        val root = endpoint(connection)
        require(root.pathSegments.last() == "v2") { "DeepL API root must end in /v2; language discovery uses its sibling /v3 endpoint" }
        return child(root.newBuilder().setPathSegment(root.pathSegments.lastIndex, "v3").build(), "languages")
    }
    private fun authorized(connection: CloudTranslationConnection, needsKey: Boolean): Request.Builder {
        val key = connection.key.trim()
        require(key.none { it.code < 32 || it.code == 127 }) { "API key contains a control character" }
        if (needsKey) require(key.isNotBlank()) { "Enter the ${connection.provider.label} API key" }
        val request = Request.Builder().header("Accept", "application/json")
        when (connection.provider) {
            TextTranslationProvider.GOOGLE -> request.header("X-goog-api-key", key)
            TextTranslationProvider.AZURE -> {
                request.header("Ocp-Apim-Subscription-Key", key)
                if (connection.region.isNotBlank()) {
                    require(connection.region.matches(Regex("[a-zA-Z0-9-]{1,64}"))) { "Enter a valid Azure resource region" }
                    request.header("Ocp-Apim-Subscription-Region", connection.region)
                }
            }
            TextTranslationProvider.DEEPL -> request.header("Authorization", "DeepL-Auth-Key $key")
            TextTranslationProvider.LIBRETRANSLATE -> Unit
        }
        return request
    }
    private fun single(array: JSONArray): JSONObject {
        require(array.length() == 1) { "Expected one translation result" }
        return array.getJSONObject(0)
    }
    private fun JSONObject.strictString(key: String): String = get(key) as? String ?: error("Invalid $key")
    private fun JSONObject.strictBoolean(key: String): Boolean = get(key) as? Boolean ?: error("Invalid $key")
    private fun <T> parse(provider: TextTranslationProvider, body: String?, action: (Any) -> T): T {
        checkNotNull(body) { "${provider.label} returned the wrong number of responses" }
        check(body.isNotBlank() && body.length <= 1024 * 1024) { "${provider.label} returned an empty or oversized response" }
        // Parse once. Conversation history retains errors, so never attach raw bodies or parser exceptions.
        val json = try {
            val tokens = JSONTokener(body)
            val value = checkNotNull(tokens.nextValue())
            require(tokens.nextClean() == '\u0000' && (value is JSONObject || value is JSONArray))
            value
        } catch (_: Exception) {
            error("${provider.label} returned invalid JSON")
        }
        if (json is JSONObject && (json.has("error") || json.has("message"))) {
            val code = json.optJSONObject("error")?.optInt("code", -1)?.takeIf { it > 0 }
            error("${provider.label} reported an error" + (code?.let { " ($it)" } ?: ""))
        }
        return try { action(json) }
        catch (_: Exception) { error("${provider.label} returned an invalid or incomplete response") }
    }
}
