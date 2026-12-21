package com.sal7one.hearth.quest

import android.content.Context
import android.content.res.AssetManager
import com.sal7one.common_jni.model.ModelIntegrity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal interface LiveInput {
    fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onDiscard: () -> Unit,
        onStatus: (String) -> Unit,
        onFatal: (String) -> Unit,
        onReady: () -> Unit = {},
    )
    fun stop()
}

// Same expanded tree as Android VoskDownloads and the desktop model catalogue.
internal const val LIVE_SPEECH_SHA = "1855931c4d84fa0f731a5a7906c1356837335d49ee7f2ca6a6a32389bac7f8e8"
internal const val SPEECH_ASSET = "vosk-model-small-en-us-0.15"
private val preparation = Dispatchers.IO.limitedParallelism(1)
private val speechFiles = listOf(
    "README", "am/final.mdl", "conf/mfcc.conf", "conf/model.conf", "graph/disambig_tid.int",
    "graph/Gr.fst", "graph/HCLr.fst", "graph/phones/word_boundary.int", "ivector/final.dubm",
    "ivector/final.ie", "ivector/final.mat", "ivector/global_cmvn.stats", "ivector/online_cmvn.conf",
    "ivector/splice.conf",
)

/** Only the signed APK supplies model bytes. Publish the tree atomically after validating all 14 files. */
internal suspend fun liveSpeechDirectory(context: Context): File = withContext(preparation) {
    val root = File(context.filesDir, "quest-speech")
    val name = "speech-$LIVE_SPEECH_SHA"
    val installed = File(root, name)
    if (installed.exists()) {
        ModelIntegrity.inspect(installed, LIVE_SPEECH_SHA)
        return@withContext installed
    }
    val job = currentCoroutineContext()
    ModelIntegrity.stageDirectory(root, name, LIVE_SPEECH_SHA) { sink ->
        for (file in speechFiles) {
            job.ensureActive()
            context.assets.open("$SPEECH_ASSET/$file", AssetManager.ACCESS_STREAMING).use { sink.addFile(file, it) }
        }
    }.file
}
