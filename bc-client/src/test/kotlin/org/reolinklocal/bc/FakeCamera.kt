package org.reolinklocal.bc

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A small camera on the loopback interface. Each test describes its replies with [on]. */
internal class FakeCamera(
    private val user: String = "viewer",
    private val password: String = "Zażółć-test_1!",
    private val mode: Int = 0x12,
    /** The camera gives [user] and [password] to the client that sends this code, and accepts only shared logins. */
    private val authCode: String? = null,
) : AutoCloseable {
    class Request(
        val command: Int,
        val number: Int,
        val xml: XmlNode?,
        val payload: ByteArray = ByteArray(0),
        /** The decrypted bytes of [xml]. */
        val document: ByteArray = ByteArray(0),
        val extension: XmlNode? = null,
    )

    inner class Reply(private val socket: Socket, private val request: Request) {
        fun status(status: Int) = send(status, ByteArray(0), ByteArray(0))

        fun xml(name: String, status: Int = 200, content: XmlWriter.() -> Unit) =
            send(status, ByteArray(0), cipher.encrypt(XmlWriter.body(name, content), request.number))

        /** Sends a document as it is, for example one with attributes. */
        fun rawXml(document: String) = send(200, ByteArray(0), cipher.encrypt(document.toByteArray(), request.number))

        /** Sends media the way the real camera does: only the first [encrypted] bytes are encrypted. */
        fun media(data: ByteArray, encrypted: Int = 0, flags: Int = 200) {
            val extension = XmlWriter.document {
                node("Extension", "1.1") {
                    leaf("binaryData", 1)
                    if (encrypted > 0) leaf("encryptLen", encrypted)
                }
            }
            val end = minOf(encrypted, data.size)
            val payload = cipher.encrypt(data.copyOf(end), request.number) + data.copyOfRange(end, data.size)
            send(flags, cipher.encrypt(extension, request.number), payload)
        }

        /** The rest of a large frame. The real camera sends it without an extension. */
        fun continuation(data: ByteArray) = send(200, ByteArray(0), data)

        /** The same for newer models, which add an extension that does not mark the data as media. */
        fun checkedContinuation(data: ByteArray) {
            val extension = XmlWriter.document { node("Extension", "1.1") { leaf("checkPos", 0); leaf("checkValue", 1) } }
            send(200, cipher.encrypt(extension, request.number), data)
        }

        fun push(command: Int) = write(BcFrame(command, 0, 200, ByteArray(0), cipher.encrypt("<?xml?>x".toByteArray(), 0)))

        /** A state message that the camera sends by itself. It has the number of the request that asked for such messages. */
        fun push(command: Int, name: String, content: XmlWriter.() -> Unit) =
            write(BcFrame(command, request.number, 200, ByteArray(0), cipher.encrypt(XmlWriter.body(name, content), request.number)))

        fun hangUp() = socket.close()

        private fun send(flags: Int, extension: ByteArray, payload: ByteArray) =
            write(BcFrame(request.command, request.number, flags, extension, payload))

        private fun write(frame: BcFrame) = synchronized(socket) { socket.getOutputStream().write(frame.encode()) }
    }

    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val handlers = mutableMapOf<Int, Reply.(Request) -> Unit>()
    private var cipher: BcCipher = BcCipher.Xor

    val requests = CopyOnWriteArrayList<Request>()
    val port: Int get() = server.localPort

    init {
        on(Command.LOGOUT) { status(200) }
        on(Command.KEEPALIVE) { status(200) }
    }

    fun on(command: Int, handler: Reply.(Request) -> Unit) {
        handlers[command] = handler
    }

    fun commands(): List<Int> = requests.map { it.command }

    fun start(): FakeCamera {
        thread(isDaemon = true) {
            try {
                while (true) server.accept().let { socket -> thread(isDaemon = true) { serve(socket) } }
            } catch (_: java.io.IOException) {
                // close() ends the loop.
            }
        }
        return this
    }

    private fun serve(socket: Socket) = try {
        val input = socket.getInputStream().buffered()
        while (true) {
            val frame = BcFrame.read(input) ?: break
            if (frame.command == Command.LOGIN) login(socket, frame) else {
                // Talk sound is not XML and not encrypted.
                val isSound = frame.command == Command.TALK_SOUND
                val hasXml = frame.payload.isNotEmpty() && !isSound
                val document = if (hasXml) cipher.decrypt(frame.payload, frame.number) else ByteArray(0)
                val xml = if (hasXml) XmlNode.parse(document) else null
                val extension = if (frame.extension.isEmpty()) null else {
                    XmlNode.parse(cipher.decrypt(frame.extension, frame.number))
                }
                val request = Request(frame.command, frame.number, xml, frame.payload, document, extension)
                requests += request
                handlers[frame.command]?.invoke(Reply(socket, request), request)
            }
        }
    } catch (_: java.io.IOException) {
        // The client closed the connection.
    }

    private fun login(socket: Socket, frame: BcFrame) {
        val out = socket.getOutputStream()
        fun xor(xml: ByteArray) = BcCipher.Xor.encrypt(xml, frame.number)
        if (frame.flags == BcFrame.FLAGS_HANDSHAKE_REQUEST) {
            val body = xor(XmlWriter.body("Encryption") { leaf("type", "md5"); leaf("nonce", NONCE) })
            out.write(BcFrame(1, frame.number, (0x6614 shl 16) or 0xdd00 or mode, ByteArray(0), body).encode())
            return
        }
        val sent = XmlNode.parse(BcCipher.Xor.decrypt(frame.payload, frame.number)).find("LoginUser")!!
        requests += Request(1, frame.number, sent)
        if (sent.string("authType") == "getAccesskey") {
            val isRight = sent.find("AuthInfo")?.string("authCode") == BcHash.login(authCode.orEmpty(), NONCE)
            val codeCipher = BcCipher.Aes(BcHash.aesKey(NONCE, authCode.orEmpty()))
            fun secret(text: String) = Base64.getEncoder().encodeToString(codeCipher.encrypt(text.toByteArray().copyOf(33), 0))
            val body = if (!isRight) ByteArray(0) else xor(XmlWriter.body("accessInfo") {
                leaf("userName", secret(user)); leaf("accesskey", secret(password))
            })
            out.write(BcFrame(1, frame.number, if (isRight) 200 else 401, ByteArray(0), body).encode())
            return
        }
        val valid = sent.string("authType") == (if (authCode == null) null else "authLogin") &&
            sent.string("userName") == BcHash.login(user, NONCE) &&
            sent.string("password") == BcHash.login(password, NONCE)
        if (mode != 1) cipher = BcCipher.Aes(BcHash.aesKey(NONCE, password))
        val reply = if (valid) {
            val info = xor(XmlWriter.body("DeviceInfo") {
                leaf("type", "ipc"); leaf("channelNum", 1); leaf("sdCard", 1); leaf("ptzMode", "af")
            })
            BcFrame(1, frame.number, 200, ByteArray(0), info)
        } else {
            BcFrame(1, frame.number, 401, ByteArray(0), xor(XmlWriter.body("LoginErrInfo") { leaf("remainTimes", 9) }))
        }
        out.write(reply.encode())
        // Real cameras push encrypted events directly after the login.
        if (valid) Reply(socket, Request(0, 0, null)).push(78)
    }

    override fun close() = server.close()

    companion object {
        const val NONCE = "0A1B2C3D-synthetic-nonce"
    }
}
