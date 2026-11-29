package com.sal7one.hearth.integration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import javax.imageio.ImageIO

class ObsScreenshotClientTest {
    @Test fun authenticatedObsInputDecodesBoundedScreenshots() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val peer = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = DataInputStream(socket.getInputStream().buffered())
                    val output = DataOutputStream(socket.getOutputStream().buffered())
                    val headers = readHandshake(input)
                    val key = headers.lineSequence().first { it.startsWith("Sec-WebSocket-Key:", true) }.substringAfter(':').trim()
                    val accept = digest("SHA-1", key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                    output.writeBytes("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $accept\r\nSec-WebSocket-Protocol: obswebsocket.json\r\n\r\n")
                    output.flush()
                    frame(output, """{"op":0,"d":{"rpcVersion":1,"authentication":{"salt":"salt","challenge":"challenge"}}}""")
                    val identify = message(input, 1)
                    assertEquals(digest("SHA-256", digest("SHA-256", "passwordsalt") + "challenge"),
                        identify.getValue("authentication").jsonPrimitive.content)
                    assertEquals(0, identify.getValue("eventSubscriptions").jsonPrimitive.int)
                    frame(output, """{"op":2,"d":{"negotiatedRpcVersion":1}}""")
                    val list = message(input, 6)
                    assertEquals("GetInputList", list.getValue("requestType").jsonPrimitive.content)
                    respond(output, list, """{"inputs":[{"inputName":"Video","inputKind":"image_source"},{"inputName":"Overlay","inputKind":"browser_source"}]}""")
                    val capture = message(input, 6)
                    val params = capture.getValue("requestData").jsonObject
                    assertEquals("Video", params.getValue("sourceName").jsonPrimitive.content)
                    assertEquals(1280, params.getValue("imageWidth").jsonPrimitive.int)
                    val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB), "jpg", it) }
                    val url = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg.toByteArray())
                    respond(output, capture, """{"imageData":"$url"}""")
                }
            }
            ObsScreenshotClient.connect(server.localPort, "password").use { client ->
                assertEquals(listOf("Video"), client.inputs())
                val image = client.screenshot("Video")
                assertEquals(64, image.width)
                assertEquals(32, image.height)
            }
            peer.await()
            Unit
        }
    }

    private fun readHandshake(input: DataInputStream): String {
        val buffer = StringBuilder()
        while (!buffer.endsWith("\r\n\r\n")) {
            check(buffer.length < 8192)
            buffer.append(input.readUnsignedByte().toChar())
        }
        return buffer.toString()
    }

    private fun message(input: DataInputStream, opcode: Int): JsonObject {
        assertEquals(0x81, input.readUnsignedByte())
        val header = input.readUnsignedByte()
        assertTrue(header and 128 != 0)
        val length = when (val short = header and 127) {
            126 -> input.readUnsignedShort()
            127 -> error("Unexpected oversized client frame")
            else -> short
        }
        val mask = ByteArray(4).also(input::readFully)
        val decoded = ByteArray(length) { i -> (input.readUnsignedByte() xor mask[i % 4].toInt()).toByte() }
        val value = Json.parseToJsonElement(decoded.toString(Charsets.UTF_8)).jsonObject
        assertEquals(opcode, value.getValue("op").jsonPrimitive.int)
        return value.getValue("d").jsonObject
    }

    private fun respond(output: DataOutputStream, request: JsonObject, data: String) {
        val id = request.getValue("requestId").jsonPrimitive
        frame(output, """{"op":7,"d":{"requestId":$id,"requestStatus":{"result":true,"code":100},"responseData":$data}}""")
    }

    private fun frame(output: DataOutputStream, text: String) {
        val bytes = text.toByteArray()
        output.writeByte(0x81)
        if (bytes.size < 126) output.writeByte(bytes.size)
        else { output.writeByte(126); output.writeShort(bytes.size) }
        output.write(bytes)
        output.flush()
    }

    private fun digest(algorithm: String, value: String) =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance(algorithm).digest(value.toByteArray()))
}
