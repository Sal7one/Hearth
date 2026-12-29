package com.sal7one.common_jni.speech

import com.sal7one.common_jni.model.ModelIntegrity
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/** Verified, immutable-by-contract app-private snapshot. Keep its files unchanged while a session is open. */
class SpeechModelPackage private constructor(
    val root: File,
    val profile: SpeechProfile,
    val sizeBytes: Long,
    val manifestSha256: String,
    internal val roles: Map<String, String>,
    internal val allowI8mm: Boolean,
) {
    internal fun path(role: String): String = roles[role]?.let { File(root, it).absolutePath }.orEmpty()
    companion object {
        const val MANIFEST = "hearth-speech.json"
        // Custom Nemotron exports remain valid, but only verified publisher Q8 weights
        // may opt into the packed kernel. The manifest and filenames cannot opt in.
        internal fun isPackedQ8(profile: SpeechProfile, bytes: Long, sha256: String): Boolean {
            if (profile != SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8 &&
                profile != SpeechProfile.NEMOTRON_3_5_ASR_0_6B) return false
            val pin = AndroidGgufSpeechCatalog.find(profile.id) ?: return false
            return bytes == pin.bytes && sha256 == pin.sha256
        }

        /** IO operation. Does not download, unzip, or mutate the model directory. */
        fun verify(root: File): SpeechModelPackage {
            require(root.isDirectory && !Files.isSymbolicLink(root.toPath())) { "Speech package must be a real directory: $root" }
            val manifest = File(root, MANIFEST)
            require(manifest.isFile && manifest.length() in 1..65536) { "Missing or oversized $MANIFEST" }
            val manifestInspection = ModelIntegrity.inspect(manifest)
            val json = JSONObject(manifest.readText())
            require(json.get("schemaVersion") is Number && json.get("schemaVersion").toString() == "1") { "Unsupported speech package schema" }
            val profile = SpeechProfile.fromId(json.getString("profile"))
            val roleJson = json.getJSONObject("roles")
            val roles = roleJson.keys().asSequence().associateWith { safeRelative(roleJson.getString(it)) }
            // A user manifest may rename a model. Bind the actual role to the catalog
            // digest, then verify the file in the same SHA-256 pass as other packages.
            val gguf = GgufSpeechCatalog.find(profile.id)
            val files = json.getJSONArray("files")
            require(files.length() in 1..1000) { "Speech package requires 1..1000 assets" }
            val tstt = if (profile.backend == SpeechBackend.TSTT) {
                val pin = requireNotNull(TsttCatalog.find(profile.id)) { "Missing tstt model pin" }
                require(roles == mapOf("model" to pin.filename) && files.length() == 1) {
                    "${profile.id} requires one pinned tstt model: ${pin.filename}"
                }
                pin
            } else null
            val declared = linkedSetOf<String>()
            // ZIP manifests can be supplied by the user. Verify both TinyASR files against
            // the publisher pins as well as the manifest, including the shared Silero VAD.
            val tinyPack = TinyAsrCatalog.find(profile.id)
            val pins = tinyPack?.let { mapOf(it.model.filename to it.model, TinyAsrCatalog.vad.filename to TinyAsrCatalog.vad) }
            var total = 0L
            var allowI8mm = false
            for (i in 0 until files.length()) {
                val entry = files.getJSONObject(i)
                val path = safeRelative(entry.getString("path"))
                require(path != MANIFEST && declared.add(path)) { "Duplicate/reserved speech asset: $path" }
                val sizeToken = entry.get("bytes")
                require(sizeToken is Number && sizeToken.toString().matches(Regex("[1-9][0-9]*"))) { "Asset bytes must be an integer: $path" }
                val bytes = entry.getLong("bytes")
                require(bytes in 1..ModelIntegrity.MAX_SINGLE_FILE_BYTES) { "Invalid size for speech asset: $path" }
                total = Math.addExact(total, bytes)
                require(total <= ModelIntegrity.MAX_TREE_BYTES) { "Speech package exceeds size limit" }
                val sha = entry.getString("sha256")
                require(sha.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256 for speech asset: $path" }
                if (gguf != null && path == roles["model"]) {
                    require(bytes == gguf.bytes && sha == gguf.sha256) { "Wrong GGUF for ${profile.id}: $path" }
                }
                if (tstt != null) {
                    require(path == tstt.filename && bytes == tstt.bytes && sha == tstt.sha256) {
                        "Wrong tstt model for ${profile.id}: $path"
                    }
                }
                if (pins != null) {
                    val pin = pins[path]
                    require(pin != null && pin.bytes == bytes && pin.sha256 == sha) { "Wrong TinyASR component for ${profile.id}: $path" }
                }
                val file = File(root, path)
                require(ModelIntegrity.isContained(root, file)) { "Speech asset escapes package: $path" }
                // Every path component must be real; no hidden links into another model.
                var component = root.toPath()
                path.split('/').forEach { part ->
                    component = component.resolve(part)
                    require(!Files.isSymbolicLink(component)) { "Symbolic link in speech package: $path" }
                }
                require(file.isFile && file.length() == bytes) { "Speech asset missing or wrong size: $path" }
                val inspected = ModelIntegrity.inspect(file, sha)
                if (path == roles["model"]) {
                    allowI8mm = isPackedQ8(profile, inspected.sizeBytes, inspected.digest.hex)
                }
            }
            val actual = linkedSetOf<String>()
            var visited = 0
            Files.walk(root.toPath()).use { walk -> walk.forEach { path ->
                require(++visited <= 2000) { "Speech package exceeds entry count limit" }
                require(!Files.isSymbolicLink(path)) { "Symbolic link in speech package: $path" }
                if (Files.isRegularFile(path)) {
                    actual.add(root.toPath().relativize(path).toString().replace(File.separatorChar, '/'))
                    require(actual.size <= 1001) { "Speech package exceeds file count limit" }
                }
            } }
            require(actual == declared + MANIFEST) { "Speech package contains undeclared files: ${actual - declared - MANIFEST}" }
            val expected = when (profile.backend) {
                SpeechBackend.MOONSHINE -> setOf("model", "encoder", "decoder")
                SpeechBackend.QWEN3_ASR -> setOf("frontend", "encoder", "decoder", "tokenizer")
                SpeechBackend.OMNILINGUAL_CTC -> setOf("model", "tokenizer")
                SpeechBackend.TINYASR -> {
                    require(roles["model"] == checkNotNull(tinyPack).model.filename &&
                        roles["frontend"] == TinyAsrCatalog.vad.filename) { "TinyASR requires the pinned language pack and Silero VAD" }
                    setOf("model", "frontend")
                }
                SpeechBackend.PHONON -> setOf("model", "frontend", "encoder", "decoder")
                SpeechBackend.AUDAR -> setOf("model", "encoder")
                SpeechBackend.COHERE_V2 -> if (profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS)
                    setOf("model", "encoder") else setOf("model")
                SpeechBackend.OWSM, SpeechBackend.PARAKEET, SpeechBackend.TSTT -> setOf("model")
                SpeechBackend.NEMOTRON_3_5, SpeechBackend.TRANSCRIBEPSY, SpeechBackend.COHERE, SpeechBackend.FUNASR_MLT, SpeechBackend.VOXTRAL_REALTIME -> setOf("model")
            }
            require(roles.keys == expected) { "${profile.id} requires roles: $expected" }
            if (profile.backend == SpeechBackend.AUDAR || profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS)
                require(roles.getValue("model") != roles.getValue("encoder")) { "Speech model and encoder must be separate assets" }
            roles.forEach { (role, path) ->
                if (role == "tokenizer" && profile.backend == SpeechBackend.QWEN3_ASR) {
                    listOf("vocab.json", "merges.txt", "tokenizer_config.json").forEach { required ->
                        require("$path/$required" in declared) { "Missing Qwen tokenizer asset: $path/$required" }
                    }
                } else require(path in declared) { "Role $role references undeclared asset: $path" }
            }
            if (profile.backend in setOf(SpeechBackend.NEMOTRON_3_5, SpeechBackend.TRANSCRIBEPSY, SpeechBackend.COHERE, SpeechBackend.COHERE_V2, SpeechBackend.FUNASR_MLT, SpeechBackend.VOXTRAL_REALTIME, SpeechBackend.OWSM, SpeechBackend.AUDAR, SpeechBackend.PARAKEET)) {
                val requiredGguf = if ("encoder" in expected) listOf("model", "encoder") else listOf("model")
                requiredGguf.forEach { role ->
                val magic = ByteArray(4)
                File(root, roles.getValue(role)).inputStream().use { require(it.read(magic) == 4 && magic.contentEquals("GGUF".toByteArray())) { "${profile.id} requires a GGUF $role" } }
                }
            }
            return SpeechModelPackage(root.absoluteFile, profile, total, manifestInspection.digest.hex, roles, allowI8mm)
        }
        private fun safeRelative(path: String): String {
            require(path.isNotBlank() && path.length <= 1024 && !path.startsWith('/') && '\\' !in path && '\u0000' !in path && ':' !in path) { "Invalid relative speech asset path: $path" }
            require(path.split('/').size <= ModelIntegrity.MAX_RELATIVE_DEPTH && path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }) { "Invalid relative speech asset path: $path" }
            return path
        }
    }
}
