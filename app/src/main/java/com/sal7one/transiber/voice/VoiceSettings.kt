package com.sal7one.transiber.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sal7one.hearth.tts.ming.MingCatalog
import com.sal7one.transiber.byok.ByokPolicy
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class VoiceChoice(val backend: String="system",val voice: String="F1",val rate: Float=1f,val steps: Int=5,val family: String="supertonic")
internal object VoiceSettings {
    fun prefs(context: Context)=com.sal7one.transiber.preferences.UserPreferences.store(context, "voice-output")
    fun choice(context: Context): VoiceChoice = prefs(context).let {p ->
        val savedFamily = p.getString("local-family","supertonic").orEmpty().takeIf {it in LocalVoiceFamilies.ids} ?: "supertonic"
        // A deliberately disabled experimental engine must not remain the saved selection, and
        // its voice must not leak into Supertonic when the family falls back.
        val family = if(savedFamily == MingCatalog.FAMILY && !MingLocalFeature.enabled(context)) "supertonic" else savedFamily
        val voice = if(savedFamily != family) familyVoice(context, family) else p.getString("voice","F1").orEmpty()
        VoiceChoice(
            p.getString("backend","system").orEmpty().let {if(it=="remote" && !ByokPolicy.FEATURE_BYOK)"system" else it},
            voice,p.getFloat("rate",1f).coerceIn(.5f,2f),p.getInt("steps",5).coerceIn(2,12),family)}
    fun familyVoice(context: Context,family: String): String = prefs(context).getString("family-voice-$family",null)
        ?: when(family) { "magpie" -> "John"; "omnivoice" -> "auto"; "moss-nano" -> "Ava"; "chatterbox-v3" -> "default"; "oute" -> "EN-FEMALE-1-NEUTRAL"; MingCatalog.FAMILY -> "US_Emma"; else -> "F1" }
    fun localReady(context: Context, gender: VoiceGender = VoiceGender.ANY): Boolean {
        return LocalVoiceFamilies.ready(context, choice(context), gender)
    }
    fun customBackend(context: Context): String? = prefs(context).let { p ->
        VoiceSelection.customBackend(p.getString("backend","system").orEmpty(), p.getString("custom-backend",null), ByokPolicy.FEATURE_BYOK)
    }
    fun save(context: Context,value: VoiceChoice) {
        require(value.family in LocalVoiceFamilies.ids)
        require(value.backend in setOf("system","supertonic","remote"))
        check(value.backend!="remote" || ByokPolicy.FEATURE_BYOK)
        val p=prefs(context)
        val previous=choice(context)
        val custom=VoiceSelection.customBackend(value.backend, customBackend(context), ByokPolicy.FEATURE_BYOK)
        p.edit().apply {if(previous.family!=value.family)putString("family-voice-${previous.family}",previous.voice)}.putString("backend",value.backend).putString("custom-backend",custom)
            .putString("voice",value.voice).putString("family-voice-${value.family}",value.voice).putString("local-family",value.family).putFloat("rate",value.rate).putInt("steps",value.steps).apply()
    }
    fun remote(context: Context): RemoteVoiceConnection {
        check(ByokPolicy.FEATURE_BYOK){"Network voices are unavailable in the offline build"}
        // Settings can change during key decryption. Read endpoint, key and capabilities atomically.
        val saved = prefs(context).all
        val capabilities = saved["capabilities"] as? String ?: error("Check the voice server in Voice settings first")
        return RemoteVoiceConnection(
            (saved["endpoint"] as? String).orEmpty(),
            decryptKey(saved["secret"] as? String),
            RemoteVoiceProtocol.capabilities(capabilities)
        )
    }
    fun saveRemote(context: Context,endpoint: String,key: String?,capabilities: String){
        check(ByokPolicy.FEATURE_BYOK);RemoteVoiceProtocol.endpoint(endpoint);RemoteVoiceProtocol.capabilities(capabilities)
        val edit=prefs(context).edit().putString("endpoint",endpoint.trim()).putString("capabilities",capabilities)
        val scopedKey = key ?: if (RemoteVoiceProtocol.sameEndpoint(endpoint, prefs(context).getString("endpoint", "").orEmpty())) null else ""
        scopedKey?.let {if(it.isBlank())edit.remove("secret") else {val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,master());edit.putString("secret",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(it.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP))}}
        check(edit.commit()){"Could not save voice connection"}
    }
    fun hasKey(context: Context)=prefs(context).contains("secret")
    fun readKey(context: Context): String {
        check(ByokPolicy.FEATURE_BYOK)
        return decryptKey(prefs(context).getString("secret",null))
    }
    private fun decryptKey(saved: String?): String {
        if (saved == null) return ""
        val pair=saved.split(':',limit=2);check(pair.size==2){"Invalid encrypted voice credential"}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,master(),GCMParameterSpec(128,Base64.decode(pair[0],Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(pair[1],Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }
    fun forget(context: Context){prefs(context).edit().remove("secret").remove("capabilities").remove("endpoint").remove("remote-voice").remove("custom-backend").putString("backend","system").apply()}
    private fun master(): SecretKey {
        val alias="hearth_voice_v1";val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let {return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())}.generateKey()
    }
}

/** Preferred voice gender; engines apply it where they can and keep the configured voice otherwise. */
enum class VoiceGender { ANY, FEMALE, MALE }

/** Pure gender→voice mappings per backend, unit-testable without engines. */
object VoiceGenderMapping {
    /** Supertonic voices are gender-coded ids (F1..F5, M1..M5): swap the prefix, keep the index. */
    fun supertonicVoice(current: String, gender: VoiceGender): String {
        if (gender == VoiceGender.ANY) return current
        val index = current.drop(1).takeIf { current.length == 2 && it.toIntOrNull() in 1..5 } ?: "1"
        val wanted = (if (gender == VoiceGender.FEMALE) "F" else "M") + index
        return if (wanted in VoiceCatalog.voices) wanted else current
    }

    /** OpenAI-compatible cloud voices; ANY keeps the user's configured voice. */
    fun cloudVoice(configured: String, gender: VoiceGender): String = when (gender) {
        VoiceGender.FEMALE -> listOf("nova", "shimmer", "coral").firstOrNull { it == configured } ?: "nova"
        VoiceGender.MALE -> listOf("echo", "onyx", "fable", "ash").firstOrNull { it == configured } ?: "echo"
        VoiceGender.ANY -> configured
    }

    /** Android system voice names rarely carry gender; match "fem" before "male" ("female" contains "male"). */
    fun systemVoiceMatches(name: String, gender: VoiceGender): Boolean {
        if (gender == VoiceGender.ANY) return true
        val lower = name.lowercase(java.util.Locale.ROOT)
        val female = lower.contains("fem") || lower.contains("-f-") || lower.endsWith(".f")
        val male = !female && (lower.contains("male") || lower.contains("-m-") || lower.endsWith(".m"))
        return if (gender == VoiceGender.FEMALE) female else male
    }
}
