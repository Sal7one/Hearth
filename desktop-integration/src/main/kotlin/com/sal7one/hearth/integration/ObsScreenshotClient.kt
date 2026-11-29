package com.sal7one.hearth.integration

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.awt.image.BufferedImage
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletionStage

/** Reads frames from the local OBS WebSocket v5 server, one request at a time. */
class ObsScreenshotClient private constructor(private val socket: WebSocket, private val inbox: Messages) : AutoCloseable {
    private val requests = Mutex()
    private var nextId = 0L

    suspend fun inputs(): List<String> = request("GetInputList")["inputs"]?.jsonArray.orEmpty()
        .mapNotNull { entry ->
            val input = entry.jsonObject
            val kind = input["inputKind"]?.jsonPrimitive?.contentOrNull
            if (kind == "browser_source") null else input["inputName"]?.jsonPrimitive?.contentOrNull
        }.distinct().sorted()

    suspend fun screenshot(source: String): BufferedImage {
        val response = request("GetSourceScreenshot", buildJsonObject {
            put("sourceName", source)
            put("imageFormat", "jpg")
            put("imageWidth", 1280)
            put("imageHeight", 1280)
            put("imageCompressionQuality", 85)
        })
        val data = response["imageData"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val separator = data.indexOf(',')
        require(separator in 1..32 && data.substring(0, separator) in setOf("data:image/jpeg;base64", "data:image/jpg;base64")) {
            "OBS returned an invalid screenshot"
        }
        return withContext(Dispatchers.Default) {
            val bytes = Base64.getDecoder().decode(data.substring(separator + 1))
            IntegrationImage.decode(bytes, "image/jpeg").image
        }
    }

    private suspend fun request(type: String, payload: JsonObject = buildJsonObject {}): JsonObject = requests.withLock {
        val id = (++nextId).toString()
        send(6, buildJsonObject {
            put("requestType", type)
            put("requestId", id)
            put("requestData", payload)
        })
        val answer = receive(7)
        check(answer["requestId"]?.jsonPrimitive?.content == id) { "OBS replied to a different request" }
        val status = answer["requestStatus"]?.jsonObject ?: error("OBS returned no request status")
        check(status["result"]?.jsonPrimitive?.booleanOrNull == true) {
            "OBS $type failed (${status["code"]?.jsonPrimitive?.intOrNull ?: "unknown"}): " +
                status["comment"]?.jsonPrimitive?.contentOrNull.orEmpty().take(300)
        }
        answer["responseData"]?.jsonObject ?: buildJsonObject {}
    }

    private suspend fun send(op: Int, data: JsonObject) {
        val message = buildJsonObject { put("op", op); put("d", data) }
        check(withTimeoutOrNull(TIMEOUT_MS) { socket.sendText(message.toString(), true).await() } != null) {
            "OBS did not accept a request in time"
        }
    }

    private suspend fun receive(expected: Int): JsonObject {
        val response = withTimeoutOrNull(TIMEOUT_MS) { inbox.channel.receive() }
            ?: error("OBS did not respond in time")
        check(response["op"]?.jsonPrimitive?.intOrNull == expected) { "Unexpected OBS protocol message" }
        return response.getValue("d").jsonObject
    }

    override fun close() {
        socket.abort()
        inbox.channel.cancel()
    }

    companion object {
        private const val TIMEOUT_MS = 5_000L
        private const val MAX_MESSAGE_CHARS = 6 * 1024 * 1024
        private val http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .proxy(object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)
                override fun connectFailed(uri: URI, address: SocketAddress, error: java.io.IOException) = Unit
            }).build()

        suspend fun connect(port: Int, password: String): ObsScreenshotClient {
            require(port in 1..65_535) { "Enter an OBS WebSocket port from 1 to 65535" }
            val listener = Messages()
            val opening = http.newWebSocketBuilder().subprotocols("obswebsocket.json")
                .buildAsync(URI("ws://127.0.0.1:$port"), listener)
            val socket = try {
                withTimeoutOrNull(TIMEOUT_MS) { opening.await() } ?: error("Timed out connecting to OBS")
            } catch (error: Exception) {
                opening.thenAccept(WebSocket::abort)
                listener.channel.cancel()
                if (error is kotlinx.coroutines.CancellationException) throw error
                throw IllegalStateException("Could not connect to OBS on port $port. Enable its WebSocket server in Tools.", error)
            }
            val client = ObsScreenshotClient(socket, listener)
            try {
                val hello = client.receive(0)
                check((hello["rpcVersion"]?.jsonPrimitive?.intOrNull ?: 0) >= 1) { "OBS WebSocket v5 is required" }
                client.send(1, buildJsonObject {
                    put("rpcVersion", 1)
                    put("eventSubscriptions", 0)
                    hello["authentication"]?.jsonObject?.let { auth ->
                        require(password.isNotEmpty()) { "Enter the OBS WebSocket password" }
                        val secret = digest(password + auth.getValue("salt").jsonPrimitive.content)
                        put("authentication", digest(secret + auth.getValue("challenge").jsonPrimitive.content))
                    }
                })
                client.receive(2)
                return client
            } catch (error: Throwable) {
                client.close()
                throw error
            }
        }

        private fun digest(value: String): String = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)),
        )
    }

    private class Messages : WebSocket.Listener {
        val channel = Channel<JsonObject>(1)
        private val text = StringBuilder()

        override fun onOpen(webSocket: WebSocket) { webSocket.request(1) }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            try {
                check(data.length <= MAX_MESSAGE_CHARS - text.length) { "OBS response exceeds the screenshot limit" }
                text.append(data)
                if (last) {
                    val message = Json.parseToJsonElement(text.toString()).jsonObject
                    text.setLength(0)
                    check(channel.trySend(message).isSuccess) { "Unexpected extra OBS protocol message" }
                }
                webSocket.request(1)
            } catch (error: Exception) {
                channel.close(error)
                webSocket.abort()
            }
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            val message = if (statusCode == 4009) "OBS rejected the password" else "OBS closed the connection ($statusCode)"
            channel.close(IllegalStateException(message))
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) { channel.close(error) }
    }
}
