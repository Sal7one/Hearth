package com.sal7one.transiber.translation

import okhttp3.Request
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudTranslationProtocolTest {
    private fun connection(provider: TextTranslationProvider, endpoint: String = provider.defaultEndpoint, key: String = "test-secret") =
        CloudTranslationConnection(provider, endpoint, key)
    private fun body(request: Request): String = Buffer().let { buffer -> checkNotNull(request.body).writeTo(buffer); buffer.readUtf8() }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun googleUsesHeaderPlainTextJsonAndExactDiscoveredLanguageCodes() {
        val caps = CloudTranslationProtocol.parseLanguages(TextTranslationProvider.GOOGLE, listOf(
            """{"data":{"languages":[{"language":"iw"},{"language":"en"},{"language":"zh-TW"},{"language":"zh-CN"},{"language":"tl"}]}}"""))
        assertEquals("iw", caps.apiSource("he"))
        assertEquals("tl", caps.apiSource("fil"))
        assertEquals("zh-CN", caps.apiTarget("zh"))
        val text = "line \"one\"\nשלום & <b>two</b>"
        val request = CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE), text, "he", "en", caps)
        assertEquals("https://translation.googleapis.com/language/translate/v2", request.url.toString())
        assertEquals("test-secret", request.header("X-goog-api-key"))
        assertNull(request.url.queryParameter("key"))
        assertEquals(text, JSONObject(body(request)).getJSONArray("q").getString(0))
        assertEquals("text", JSONObject(body(request)).getString("format"))
        assertEquals("iw", JSONObject(body(request)).getString("source"))
        assertTrue(request.body!!.contentType().toString().startsWith("application/json"))
        val languages = CloudTranslationProtocol.languageRequests(connection(TextTranslationProvider.GOOGLE)).single()
        assertEquals("/language/translate/v2/languages", languages.url.encodedPath)
        assertEquals("test-secret", languages.header("X-goog-api-key"))
    }
    @Test fun azureKeepsCustomPathRegionAndDoesNotAuthenticatePublicDiscovery() {
        val c = connection(TextTranslationProvider.AZURE, "https://example.cognitiveservices.azure.com/translator/text/v3.0/").copy(region = "eastus")
        val request = CloudTranslationProtocol.translateRequest(c, "你好", "zh", "iw")
        assertEquals("/translator/text/v3.0/translate", request.url.encodedPath)
        assertEquals("3.0", request.url.queryParameter("api-version"))
        assertEquals("zh-Hans", request.url.queryParameter("from"))
        assertEquals("he", request.url.queryParameter("to"))
        assertEquals("plain", request.url.queryParameter("textType"))
        assertEquals("eastus", request.header("Ocp-Apim-Subscription-Region"))
        assertEquals("test-secret", request.header("Ocp-Apim-Subscription-Key"))
        assertEquals("你好", JSONArray(body(request)).getJSONObject(0).getString("Text"))
        val discovery = CloudTranslationProtocol.languageRequests(c).single()
        assertNull(discovery.header("Ocp-Apim-Subscription-Key"))
        assertEquals("translation", discovery.url.queryParameter("scope"))
        val caps = CloudTranslationProtocol.parseLanguages(TextTranslationProvider.AZURE,
            listOf("""{"translation":{"zh-Hant":{},"zh-Hans":{},"ar":{},"he":{}}}"""))
        assertEquals("zh-Hans", caps.apiTarget("zh"))
        assertTrue(caps.supports("ar", "he"))
        assertFalse(caps.supports("ru", "he"))
    }
    @Test fun deeplV3KeepsAdvertisedRolesAndWireCodesWhileTranslationStaysV2() {
        val caps = CloudTranslationProtocol.parseLanguages(TextTranslationProvider.DEEPL, listOf(
            """[
                {"lang":"en","usable_as_source":true,"usable_as_target":false,"status":"stable"},
                {"lang":"ar","usable_as_source":true,"usable_as_target":false,"status":"stable"},
                {"lang":"nb","usable_as_source":true,"usable_as_target":false,"status":"stable"},
                {"lang":"ckb","usable_as_source":true,"usable_as_target":false,"status":"stable"},
                {"lang":"en-GB","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"en-US","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"de","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"pt-BR","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"pt-PT","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"zh-Hant","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"zh-Hans","usable_as_source":false,"usable_as_target":true,"status":"stable"},
                {"lang":"es","usable_as_source":true,"usable_as_target":true,"status":"beta"}
            ]"""))
        assertEquals(setOf("en", "ar", "nb", "ckb"), caps.sourceLanguages)
        assertEquals(setOf("en", "de", "pt", "zh"), caps.targetLanguages)
        assertEquals("en-US", caps.apiTarget("en"))
        assertEquals("pt-PT", caps.apiTarget("pt"))
        assertEquals("zh-Hans", caps.apiTarget("zh"))
        assertTrue(caps.supports("ar", "en"))
        assertTrue(caps.supports("ckb", "de"))
        assertFalse(caps.supports("en", "ar"))
        assertFalse(caps.supports("es", "en"))
        val discovery = CloudTranslationProtocol.languageRequests(connection(TextTranslationProvider.DEEPL)).single()
        assertEquals("https://api-free.deepl.com/v3/languages?resource=translate_text", discovery.url.toString())
        assertEquals("GET", discovery.method)
        assertEquals("DeepL-Auth-Key test-secret", discovery.header("Authorization"))
        val request = CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.DEEPL, "https://api.deepl.com/v2"), "مرحبا", "ar", "en", caps)
        assertEquals("https://api.deepl.com/v2/translate", request.url.toString())
        assertEquals("en-US", JSONObject(body(request)).getString("target_lang"))
        assertEquals("ar", JSONObject(body(request)).getString("source_lang"))
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.DEEPL), "Hi", "en", "ar", caps) }
    }
    @Test fun deeplDiscoveryPreservesCustomProxyPrefixAndKeepsKeysOffTheUrl() {
        val connection = connection(TextTranslationProvider.DEEPL, "https://proxy.example/api/deepl/v2/")
        val discovery = CloudTranslationProtocol.languageRequests(connection).single()
        assertEquals("https://proxy.example/api/deepl/v3/languages?resource=translate_text", discovery.url.toString())
        assertEquals("DeepL-Auth-Key test-secret", discovery.header("Authorization"))
        assertEquals("https://proxy.example/api/deepl/v2/translate",
            CloudTranslationProtocol.translateRequest(connection, "Hi", "en", "ar").url.toString())
        rejects { CloudTranslationProtocol.languageRequests(connection.copy(endpoint = "https://proxy.example/api/deepl")) }
    }
    @Test fun deeplRejectsLegacyMalformedUnadvertisedAndOversizedLanguageDiscovery() {
        val valid = JSONObject().put("lang", "en").put("usable_as_source", true).put("usable_as_target", true).put("status", "stable")
        val badBodies = listOf(
            "[]",
            """[{"language":"EN"}]""",
            JSONArray().put(JSONObject(valid.toString()).put("usable_as_source", "true")).toString(),
            JSONArray().put(JSONObject(valid.toString()).put("usable_as_target", 1)).toString(),
            JSONArray().put(JSONObject(valid.toString()).apply { remove("usable_as_target") }).toString(),
            JSONArray().put(JSONObject(valid.toString()).put("lang", "invalid language")).toString(),
            JSONArray().put(JSONObject(valid.toString()).put("status", "beta")).toString(),
            JSONArray().put(valid).put(JSONObject(valid.toString()).put("lang", "EN")).toString(),
            JSONArray().apply { repeat(1001) { put(valid) } }.toString(),
            """{"message":"Authentication failure"}""",
        )
        badBodies.forEach { raw ->
            try { CloudTranslationProtocol.parseLanguages(TextTranslationProvider.DEEPL, listOf(raw)); fail("Expected discovery failure") }
            catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("DeepL"))
                assertFalse(e.message!!.contains(raw))
                assertNull(e.cause)
            }
        }
        try {
            CloudTranslationProtocol.parseLanguages(TextTranslationProvider.DEEPL, listOf(JSONArray().put(valid).toString(), JSONArray().put(valid).toString()))
            fail("Expected one v3 discovery response")
        } catch (e: IllegalStateException) { assertTrue(e.message.orEmpty().contains("wrong number")) }
    }
    @Test fun librePreservesDirectedEdgesAndOptionalKeyWithoutCreatingAllPairs() {
        val caps = CloudTranslationProtocol.parseLanguages(TextTranslationProvider.LIBRETRANSLATE, listOf(
            """[{"code":"en","targets":["ar","es"]},{"code":"ar","targets":["en"]},{"code":"es","targets":[]}]"""))
        assertTrue(caps.supports("en", "ar"))
        assertFalse(caps.supports("ar", "es"))
        assertFalse(caps.supports("es", "en"))
        assertEquals(setOf("ar", "es"), caps.targetsBySource["en"])
        val request = CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.LIBRETRANSLATE, "https://host.example/custom", ""), "Hi", "en", "ar", caps)
        assertEquals("/custom/translate", request.url.encodedPath)
        assertFalse(JSONObject(body(request)).has("api_key"))
        val keyed = CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.LIBRETRANSLATE), "Hi", "en", "ar", caps)
        assertEquals("test-secret", JSONObject(body(keyed)).getString("api_key"))
        assertEquals("https://libretranslate.com/languages", CloudTranslationProtocol.languageRequests(connection(TextTranslationProvider.LIBRETRANSLATE)).single().url.toString())
    }
    @Test fun libreHostedRequiresAKeyBeforeSavingAConnection() {
        val hosted = connection(TextTranslationProvider.LIBRETRANSLATE, key = " ")
        val error = assertThrows(IllegalArgumentException::class.java) {
            CloudTranslationProtocol.translateRequest(hosted, "Hi", "en", "ar")
        }
        assertEquals("Enter the LibreTranslate API key", error.message)
        assertEquals("GET", CloudTranslationProtocol.languageRequests(hosted).single().method)
    }
    @Test fun libreVariantNormalizationDoesNotInventAnUnadvertisedWirePair() {
        val caps = CloudTranslationProtocol.parseLanguages(TextTranslationProvider.LIBRETRANSLATE, listOf(
            """[{"code":"ar","targets":["en-US"]},{"code":"es","targets":["en-GB"]}]"""))
        // One base English choice: the retained exact variant has to be in that source's target list.
        val selectedWire = caps.apiTarget("en")
        assertEquals(selectedWire == "en-US", caps.supports("ar", "en"))
        assertEquals(selectedWire == "en-GB", caps.supports("es", "en"))
    }
    @Test fun parsesExactlyOneNonemptyTranslationAndLeavesGoogleEntityDecodeToAndroid() {
        assertEquals("Tom &amp; Jerry", CloudTranslationProtocol.parseTranslation(TextTranslationProvider.GOOGLE,
            """{"data":{"translations":[{"translatedText":"Tom &amp; Jerry"}]}}"""))
        assertEquals("مرحبا", CloudTranslationProtocol.parseTranslation(TextTranslationProvider.AZURE,
            """[{"translations":[{"text":"مرحبا","to":"ar"}]}]"""))
        assertEquals("Hallo", CloudTranslationProtocol.parseTranslation(TextTranslationProvider.DEEPL, """{"translations":[{"text":"Hallo"}]}"""))
        assertEquals("Hola", CloudTranslationProtocol.parseTranslation(TextTranslationProvider.LIBRETRANSLATE, """{"translatedText":"Hola"}"""))
    }
    @Test fun orderedOcrBatchUsesEachProvidersOwnArrayAndRejectsMisalignedReplies() {
        val texts = listOf("Title", "Body")
        val providers = listOf(TextTranslationProvider.GOOGLE, TextTranslationProvider.AZURE, TextTranslationProvider.DEEPL)
        providers.forEach { provider ->
            val request = CloudTranslationProtocol.translateTextRequest(connection(provider), texts, "en", "ar")
            val raw = body(request)
            val array = when (provider) {
                TextTranslationProvider.GOOGLE -> JSONObject(raw).getJSONArray("q")
                TextTranslationProvider.DEEPL -> JSONObject(raw).getJSONArray("text")
                TextTranslationProvider.AZURE -> JSONArray(raw)
                else -> error("Unexpected provider")
            }
            assertEquals(2, array.length())
            assertEquals(texts, List(2) { if (provider == TextTranslationProvider.AZURE) array.getJSONObject(it).getString("Text") else array.getString(it) })
        }
        assertEquals(listOf("العنوان", "النص"), CloudTranslationProtocol.parseTranslationTexts(TextTranslationProvider.GOOGLE,
            """{"data":{"translations":[{"translatedText":"العنوان"},{"translatedText":"النص"}]}}""", 2))
        assertEquals(listOf("العنوان", "النص"), CloudTranslationProtocol.parseTranslationTexts(TextTranslationProvider.AZURE,
            """[{"translations":[{"text":"العنوان"}]},{"translations":[{"text":"النص"}]}]""", 2))
        assertEquals(listOf("العنوان", ""), CloudTranslationProtocol.parseTranslationTexts(TextTranslationProvider.DEEPL,
            """{"translations":[{"text":"العنوان"},{"text":""}]}""", 2))
        assertThrows(IllegalStateException::class.java) {
            CloudTranslationProtocol.parseTranslationTexts(TextTranslationProvider.DEEPL, """{"translations":[{"text":"العنوان"}]}""", 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloudTranslationProtocol.translateTextRequest(connection(TextTranslationProvider.LIBRETRANSLATE), texts, "en", "ar")
        }
    }
    @Test fun reportsProviderAndCodeWithoutCopyingPrivateResponsesIntoHistory() {
        val cases = listOf(
            TextTranslationProvider.GOOGLE to """{"error":{"code":403,"message":"API key not valid."}}""",
            TextTranslationProvider.AZURE to """{"error":{"code":401000,"message":"The request is not authorized."}}""",
            TextTranslationProvider.DEEPL to """{"message":"Quota exceeded"}""",
            TextTranslationProvider.LIBRETRANSLATE to """{"error":"Language pair is not supported"}""",
            TextTranslationProvider.GOOGLE to "bad JSON",
            TextTranslationProvider.LIBRETRANSLATE to """{"translatedText":"Hi"} trailing""",
            TextTranslationProvider.AZURE to "[]",
            TextTranslationProvider.DEEPL to """{"translations":[{"text":""}]}""",
            TextTranslationProvider.LIBRETRANSLATE to """{"translatedText":null}""",
        )
        cases.forEach { (provider, raw) ->
            try { CloudTranslationProtocol.parseTranslation(provider, raw); fail("Expected failure") }
            catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains(provider.label))
                assertFalse(e.message!!.contains(raw))
                assertNull(e.cause)
                if ("401000" in raw) assertTrue(e.message!!.contains("401000"))
            }
        }
        val badLanguages = """[{"code":"en"}]"""
        try { CloudTranslationProtocol.parseLanguages(TextTranslationProvider.LIBRETRANSLATE, listOf(badLanguages)); fail() }
        catch (e: IllegalStateException) { assertFalse(e.message!!.contains(badLanguages)) }
    }
    @Test fun rejectsUnsafeEndpointsCredentialsAndInvalidPairsBeforeRequest() {
        listOf("http://host.example", "https://user:pass@host.example", "https://host.example?key=secret", "https://host.example#fragment",
            "https://host.example\\evil", "https://host.example/a b").forEach { url ->
            rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE, url), "Hi", "en", "ar") }
        }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE, key = ""), "Hi", "en", "ar") }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.DEEPL, key = "key\nInjected"), "Hi", "en", "ar") }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.AZURE).copy(region = "eastus\nkey"), "Hi", "en", "ar") }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE), "Hi", "en", "en-US") }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE), "Hi", "auto", "ar") }
        rejects { CloudTranslationProtocol.translateRequest(connection(TextTranslationProvider.GOOGLE), "", "en", "ar") }
        assertFalse(connection(TextTranslationProvider.GOOGLE).toString().contains("test-secret"))
    }

    @Test fun autoSourceRequestUsesEachProvidersDetectionFormat() {
        val caps = CloudTranslationLanguages(mapOf("fr" to "fr", "en" to "en"), mapOf("en" to "en", "ar" to "ar"))
        // Every built-in cloud provider detects the source itself; local routes cannot.
        assertTrue(TextTranslationProvider.entries.all { it.autoSource })

        val googleAuto = CloudTranslationProtocol.translateAutoRequest(connection(TextTranslationProvider.GOOGLE), "Bonjour", "en", caps)
        assertFalse(JSONObject(body(googleAuto)).has("source"))
        assertEquals("en", JSONObject(body(googleAuto)).getString("target"))
        assertEquals("fr", JSONObject(body(CloudTranslationProtocol.translateRequest(
            connection(TextTranslationProvider.GOOGLE), "Bonjour", "fr", "en", caps))).getString("source"))

        val azureAuto = CloudTranslationProtocol.translateAutoRequest(connection(TextTranslationProvider.AZURE), "Bonjour", "en", caps)
        assertNull(azureAuto.url.queryParameter("from"))
        assertEquals("en", azureAuto.url.queryParameter("to"))
        assertEquals("fr", CloudTranslationProtocol.translateRequest(
            connection(TextTranslationProvider.AZURE), "Bonjour", "fr", "en", caps).url.queryParameter("from"))

        val deeplAuto = CloudTranslationProtocol.translateAutoRequest(connection(TextTranslationProvider.DEEPL), "Bonjour", "en", caps)
        assertFalse(JSONObject(body(deeplAuto)).has("source_lang"))
        assertEquals("en", JSONObject(body(deeplAuto)).getString("target_lang"))
        assertEquals("fr", JSONObject(body(CloudTranslationProtocol.translateRequest(
            connection(TextTranslationProvider.DEEPL), "Bonjour", "fr", "en", caps))).getString("source_lang"))

        val libreAuto = CloudTranslationProtocol.translateAutoRequest(connection(TextTranslationProvider.LIBRETRANSLATE), "Bonjour", "en", caps)
        assertEquals("auto", JSONObject(body(libreAuto)).getString("source"))
        assertEquals("en", JSONObject(body(libreAuto)).getString("target"))
        assertEquals("fr", JSONObject(body(CloudTranslationProtocol.translateRequest(
            connection(TextTranslationProvider.LIBRETRANSLATE), "Bonjour", "fr", "en", caps))).getString("source"))
    }

    @Test fun languageDiscoveryAndKeysAreScopedToTheExactApiRoot() {
        for(provider in TextTranslationProvider.entries) {
            assertTrue(CloudTranslationProtocol.sameEndpoint(provider,"https://translation.example/v2/","https://translation.example/v2"))
            assertFalse(CloudTranslationProtocol.sameEndpoint(provider,"https://translation.example/v2","https://other.example/v2"))
            assertFalse(CloudTranslationProtocol.sameEndpoint(provider,"https://translation.example/v2","https://translation.example/v3"))
            assertFalse(CloudTranslationProtocol.sameEndpoint(provider,"http://translation.example","http://translation.example"))
        }
    }
}
