package com.sal7one.transiber.voice

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.sal7one.common_jni.audio.PcmWave
import com.sal7one.hearth.tts.ArticleReader
import com.sal7one.hearth.tts.ArticleSpeech
import com.sal7one.hearth.tts.SpeechOptions
import com.sal7one.hearth.tts.VoicePreference
import com.sal7one.hearth.tts.supertonic.SupertonicSpeechEngine
import com.sal7one.transiber.R
import com.sal7one.transiber.byok.ByokPolicy
import com.sal7one.transiber.i18n.uiText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import com.sal7one.common_jni.voice.VoiceText
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Locale
import java.util.UUID

/** One bounded utterance queue for Android, native and self-hosted speech, with exact cancellation. */
internal class VoicePlayer(context: Context,private val backendOverride: String?=null, private val changed: (Boolean,String?) -> Unit) : AutoCloseable {
    private val context=context.applicationContext
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private class Request(
        val text: String, val language: String, val generation: Long,
        val choice: VoiceChoice, val gender: VoiceGender, val volume: Float,
        val remoteEndpoint: String?, val remoteVoice: String?
    )
    private val queue=Channel<Request>(3)
    private var generation=0L
    private var operation: Job?=null
    private var systemPending: Pair<String,CompletableDeferred<Unit>>?=null
    private val systemReady=CompletableDeferred<Unit>()
    private var system: TextToSpeech?=null
    @Volatile private var articleReader: ArticleReader?=null
    @Volatile private var track: AudioTrack?=null
    private var network: RemoteVoiceClient?=null
    private val audioManager=context.getSystemService(AudioManager::class.java)
    private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(audioAttributes)
        .setOnAudioFocusChangeListener { change -> if(change==AudioManager.AUDIOFOCUS_LOSS || change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)stop() }
        .build()
    init {
        scope.launch {
            for(request in queue) {
                if(request.generation!=generation)continue
                operation=launch {
                    var failure: String? = null
                    try {
                        changed(true,null)
                        val choice = request.choice
                        when(choice.backend) {
                            "system" -> withAudioFocus { systemSpeak(request.text,request.language,choice.rate,request.gender,request.volume) }
                            "supertonic" -> withAudioFocus { local(request,choice) }
                            "remote" -> remote(request)
                            else -> error("Unknown voice backend: ${choice.backend}")
                        }
                    }catch(e: CancellationException){throw e}
                    catch(e: Exception){failure=e.message ?: e.toString()}
                    catch(e: LinkageError){failure=e.message ?: e.toString()}
                    finally {if(request.generation==generation)changed(false,failure)}
                }
                operation?.join();operation=null
            }
        }
    }
    private suspend fun withAudioFocus(playback: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        check(audioManager.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            "Android could not grant audio focus for read aloud"
        }
        try { playback() } finally { audioManager.abandonAudioFocusRequest(focus) }
    }
    fun speak(text: String,language: String,mode: VoicePlaybackMode=VoicePlaybackMode.DEFAULT) {
        scope.launch {stopNow();queueSpeech(text,language,mode)}
    }
    fun enqueue(text: String,language: String,mode: VoicePlaybackMode=VoicePlaybackMode.DEFAULT) {
        scope.launch {queueSpeech(text,language,mode)}
    }
    fun enqueue(text: String,language: String,mode: VoicePlaybackMode,gender: VoiceGender,volume: Float) {
        scope.launch {queueSpeech(text,language,mode,gender,volume)}
    }
    private fun queueSpeech(text: String,language: String,mode: VoicePlaybackMode,gender: VoiceGender=VoiceGender.ANY,volume: Float=1f) {
        if(text.isBlank())return
        if(text.length>5000){changed(false,"Read aloud accepts at most 5000 characters");return}
        val request = try {
            // A queued local line must never become a network request after a settings change.
            val saved = VoiceSettings.choice(context)
            val backend = if (mode == VoicePlaybackMode.DEFAULT) backendOverride ?: saved.backend
                else VoiceSelection.backend(mode, saved.backend, VoiceSettings.customBackend(context), ByokPolicy.FEATURE_BYOK)
            val remote = if (backend == "remote") {
                check(ByokPolicy.FEATURE_BYOK) { "Network voices are unavailable in the offline build" }
                VoiceSettings.prefs(context).all
            } else null
            Request(text, Locale.forLanguageTag(language).toLanguageTag(), generation, saved.copy(backend = backend),
                gender, volume, remote?.get("endpoint") as? String, remote?.get("remote-voice") as? String)
        } catch(e: Exception) { changed(false,e.message ?: e.toString()); return }
        val owner=audibleOwner
        if(owner!==this){owner?.stop();audibleOwner=this}
        if(!queue.trySend(request).isSuccess)
            changed(true,"Speech queue is full. Skipped a new line to avoid falling behind.")
    }
    private fun initSystem() {
        if(system!=null)return
        system=TextToSpeech(context){code ->if(code==TextToSpeech.SUCCESS)systemReady.complete(Unit) else systemReady.completeExceptionally(IllegalStateException("Android TTS initialization returned $code"))}.apply {
            setAudioAttributes(audioAttributes)
            setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(id: String?)=Unit
                override fun onDone(id: String?)=finish(id,null)
                @Deprecated("Android callback") override fun onError(id: String?)=finish(id,"Android speech failed")
                override fun onError(id: String?,code: Int)=finish(id,"Android speech error: $code")
                override fun onStop(id: String?,interrupted: Boolean)=finish(id,"Android speech was interrupted")
            })
        }
    }
    private fun finish(id: String?,error: String?) {Handler(Looper.getMainLooper()).post {systemPending?.takeIf {it.first==id}?.second?.let {if(error==null)it.complete(Unit) else it.completeExceptionally(IllegalStateException(error))}}}
    private suspend fun systemSpeak(text: String,language: String,rate: Float,gender: VoiceGender=VoiceGender.ANY,volume: Float=1f) {
        initSystem();withTimeout(15000){systemReady.await()};val tts=checkNotNull(system)
        val baseLanguage=Locale.forLanguageTag(language).language
        // Gender is best-effort here: Android voice names rarely carry it.
        val candidates=tts.voices.orEmpty().filterNot {it.isNetworkConnectionRequired}
        val saved=VoiceSettings.prefs(context).getString("system-voice-$baseLanguage",null)
        val id=OfflineVoicePolicy.selectForReadAloud(
            candidates.map {OfflineVoicePolicy.Candidate(it.name,it.locale,false,it.quality)},
            Locale.forLanguageTag(language), saved, gender)
        val voice=candidates.firstOrNull {it.name==id} ?: error("No installed offline $language voice. Install one in Android text-to-speech settings")
        check(tts.setVoice(voice)==TextToSpeech.SUCCESS){"Android could not select voice ${voice.name}"}
        check(tts.setSpeechRate(rate)==TextToSpeech.SUCCESS){"Android could not set speech speed"}
        val utteranceParams=android.os.Bundle().apply {putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,volume.coerceIn(0f,1f))}
        for(part in VoiceText.chunks(text,300)) {
            val pending=UUID.randomUUID().toString() to CompletableDeferred<Unit>();systemPending=pending
            try {check(tts.speak(part,TextToSpeech.QUEUE_FLUSH,utteranceParams,pending.first)==TextToSpeech.SUCCESS){"Android rejected the speech request"};withTimeout(120000){pending.second.await()}}
            finally {systemPending=null}
        }
    }
    private suspend fun local(request: Request,choice: VoiceChoice)=nativeGate.withLock {
        com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(context, "downloaded speech voices")
        val baseLanguage=Locale.forLanguageTag(request.language).language
        LocalVoiceFamilies.requireAllowed(context,choice.family,"speech playback")
        val fixedRate=choice.family!="supertonic"
        if(!LocalVoiceFamilies.verifiedGender(choice.family)) {
            require(request.gender==VoiceGender.ANY){if(choice.family=="magpie")context.uiText()(R.string.magpie_gender_unverified) else context.uiText()(R.string.local_voice_gender_unverified,LocalVoiceFamilies.label(choice.family))}
        }
        require(baseLanguage in LocalVoiceFamilies.languages(choice.family)){context.uiText()(R.string.local_voice_language_unsupported,LocalVoiceFamilies.label(choice.family),request.language)}
        val voice=if(fixedRate)choice.voice else VoiceGenderMapping.supertonicVoice(choice.voice,request.gender)
        val engine=LocalVoiceFamilies.engine(context,choice.family)
        val reader=ArticleReader(engine)
        articleReader=reader
        try {
            streamArticle(reader.read(request.text,if(fixedRate)request.language else baseLanguage,VoicePreference(id=voice),SpeechOptions(if(fixedRate)1f else choice.rate,choice.steps)),request.volume,if(fixedRate)choice.rate else 1f)
        }finally {
            withContext(NonCancellable){reader.closeAndJoin()}
            if(articleReader===reader)articleReader=null
        }
    }
    /** One AudioTrack stays open across bounded SDK frames and article parts. */
    private suspend fun streamArticle(events: Flow<ArticleSpeech>,volume: Float,speed: Float=1f)=withContext(Dispatchers.IO) {
        var player: AudioTrack?=null
        var sampleRate=0
        var written=0L
        try {
            events.collect { event ->
                if(event is ArticleSpeech.Audio) {
                    val pcm=event.pcm
                    if(player==null) {
                        sampleRate=pcm.sampleRate
                        val minimum=AudioTrack.getMinBufferSize(sampleRate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_FLOAT)
                        check(minimum>0){"Android cannot play $sampleRate Hz voice audio: $minimum"}
                        player=AudioTrack.Builder().setAudioAttributes(audioAttributes)
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(minimum,sampleRate/10*4)).build()
                        check(player!!.state==AudioTrack.STATE_INITIALIZED){"Voice audio output failed to initialize"}
                        track=player;player!!.setVolume(volume.coerceIn(0f,1f));if(speed!=1f)player!!.playbackParams=PlaybackParams().allowDefaults().setSpeed(speed);player!!.play()
                    }
                    check(pcm.sampleRate==sampleRate){"Voice changed sample rate during the article"}
                    var offset=0
                    while(offset<pcm.samples.size) {
                        currentCoroutineContext().ensureActive()
                        val count=player!!.write(pcm.samples,offset,minOf(4096,pcm.samples.size-offset),AudioTrack.WRITE_BLOCKING)
                        check(count>0){"Android voice audio write failed: $count"}
                        offset+=count;written+=count
                    }
                }
            }
            check(written>0){"Voice returned no article audio"}
            withTimeout(120000){while((player!!.playbackHeadPosition.toLong() and 0xffffffffL)<written)delay(20)}
        }finally {track=null;player?.release()}
    }
    private suspend fun remote(request: Request) {
        val connection = withContext(Dispatchers.IO) { VoiceSettings.remote(context) }
        check(request.remoteEndpoint == connection.endpoint) { "Voice server changed. Skipped queued speech." }
        val language=connection.capabilities.languages.firstOrNull {it.equals(request.language,ignoreCase=true)}
            ?: Locale.forLanguageTag(request.language).language.takeIf {it in connection.capabilities.languages}
            ?: error("The selected voice server does not advertise ${request.language}")
        val voice=request.remoteVoice?.takeIf {it in connection.capabilities.voices} ?: connection.capabilities.voices.first()
        val spokenVoice=if(request.gender==VoiceGender.ANY) voice
            else connection.capabilities.voices.firstOrNull {VoiceGenderMapping.systemVoiceMatches(it,request.gender)} ?: voice
        val client=RemoteVoiceClient();network=client
        try {
            for(part in VoiceText.chunks(request.text,300)) {
                currentCoroutineContext().ensureActive()
                check(VoiceSettings.prefs(context).getString("endpoint", null) == connection.endpoint) {
                    "Voice server changed. Stopped read aloud."
                }
                val raw=client.execute(RemoteVoiceProtocol.request(connection.endpoint,connection.key,part,language,spokenVoice,connection.capabilities),connection.key,true)
                val pcm=withContext(Dispatchers.Default){PcmWave.decode(raw)}
                withAudioFocus { playRemote(pcm, request.choice.rate, request.volume) }
            }
        }finally {client.close();network=null}
    }
    private suspend fun playRemote(pcm: PcmWave.Audio, speed: Float, volume: Float) = withContext(Dispatchers.IO) {
        val samples = pcm.samples
        val rate = pcm.sampleRate
        val minimum=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
        check(minimum>0){"Android cannot play $rate Hz voice audio: $minimum"}
        val player = AudioTrack.Builder().setAudioAttributes(audioAttributes)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(minimum, rate / 10 * 2)).build()
        try {
            check(player.state==AudioTrack.STATE_INITIALIZED){"Voice audio output failed to initialize"}
            track=player;player.setVolume(volume.coerceIn(0f,1f));if(speed!=1f)player.playbackParams=PlaybackParams().allowDefaults().setSpeed(speed)
            player.play();var offset=0
            while(offset<samples.size){currentCoroutineContext().ensureActive();val count=player.write(samples,offset,minOf(4096,samples.size-offset),AudioTrack.WRITE_BLOCKING);check(count>0){"Android voice audio write failed: $count"};offset+=count}
            withTimeout(120000){while((player.playbackHeadPosition.toLong() and 0xffffffffL)<samples.size){delay(20)}}
        }finally {track=null;player.release()}
    }
    fun stop(){scope.launch {stopNow()}}
    private fun stopNow() {
        generation++;while(queue.tryReceive().isSuccess)Unit
        articleReader?.stop();network?.close();operation?.cancel();systemPending?.second?.cancel();system?.stop()
        runCatching {track?.pause();track?.flush()};changed(false,null)
    }
    override fun close(){scope.launch {stopNow();queue.close();scope.cancel();system?.shutdown();system=null;if(audibleOwner===this@VoicePlayer)audibleOwner=null}}
    companion object {
        private val nativeGate=Mutex()
        private var audibleOwner: VoicePlayer?=null
        private val audioAttributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}
