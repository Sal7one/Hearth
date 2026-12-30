package com.sal7one.hearth.bench

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import org.json.JSONObject
import kotlin.concurrent.thread

/** Runs one job in its own process, answers, and ends the process when the app lets go of it. */
class RunService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        val reply = message.replyTo
        val request = message.data.getByteArray(REQUEST)!!
        thread(name = "bench") {
            // A thrown error must reach the screen; a native crash is noticed by the app when this process dies.
            val answer = Bundle()
            try {
                val job = JSONObject(request.toString(Charsets.UTF_8))
                val result = when (job.getString("kind")) {
                    "vosk" -> BenchVosk.run(applicationContext, job)
                    "ct2" -> BenchCt2.run(job)
                    "marian" -> BenchMarian.run(applicationContext, job)
                    else -> NativeBench.run(request)
                }
                answer.putByteArray(RESULT, result)
            } catch (e: Throwable) { answer.putString(FAILURE, e.toString()) }
            reply.send(Message.obtain().apply { data = answer })
        }
        true
    })
    override fun onBind(intent: Intent): IBinder = messenger.binder
    override fun onDestroy() { super.onDestroy(); Process.killProcess(Process.myPid()) }

    companion object { const val REQUEST = "request"; const val RESULT = "result"; const val FAILURE = "failure" }
}
