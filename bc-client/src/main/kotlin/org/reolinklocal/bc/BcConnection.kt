package org.reolinklocal.bc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Time limits of a connection, in milliseconds. */
public class BcTimeouts(
    public val connect: Long = 5_000,
    public val reply: Long = 10_000,
    /** Silence before the client sends a keepalive. The official app uses about 6 s. */
    public val keepalive: Long = 6_000,
    /** Silence before the client declares the connection dead. */
    public val dead: Long = 20_000,
    /** Silence that ends a playback at the end of the recording. The camera sends no end mark. */
    public val streamEnd: Long = 1_500,
)

/**
 * One TCP connection. It sends requests and hands every reply to the exchange that asked for it.
 *
 * A slow stream consumer slows down the whole connection. This is on purpose: TCP flow control then
 * slows down the camera, and memory use stays small.
 */
internal class BcConnection private constructor(
    private val socket: Socket,
    private val timeouts: BcTimeouts,
) {
    /** The replies to one request, in order. */
    inner class Exchange(val command: Int, val number: Int) {
        internal val replies = Channel<BcMessage>(REPLY_BUFFER)

        /** Only the reader uses this. See [BcMessage.decode]. */
        internal var mediaStarted = false

        /**
         * Next reply. Throws [BcTimeoutException] if none arrives in time.
         *
         * If the camera is silent for [BcTimeouts.streamEnd] and [mayEnd] is true, the result is null.
         */
        suspend fun receive(mayEnd: () -> Boolean): BcMessage? {
            val message = withTimeoutOrNull(minOf(timeouts.streamEnd, timeouts.reply)) { replies.receive() }
            if (message != null || mayEnd()) return message
            return withTimeoutOrNull(timeouts.reply - timeouts.streamEnd) { replies.receive() }
                ?: if (mayEnd()) null else throw BcTimeoutException("No reply to command $command in ${timeouts.reply} ms")
        }

        suspend fun receive(): BcMessage =
            receive(mayEnd = { false }) ?: throw BcTimeoutException("No reply to command $command")

        fun close() {
            exchanges.remove(key(command, number))
            replies.cancel()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exchanges = ConcurrentHashMap<Long, Exchange>()
    private val failure = AtomicReference<BcException?>()
    private val writeLock = Mutex()
    private val nextNumber = AtomicInteger(1)

    @Volatile
    private var lastReceived = System.nanoTime()

    /** True while a consumer blocks the reader. Silence then says nothing about the camera. */
    @Volatile
    private var readerWaits = false

    @Volatile
    var cipher: BcCipher = BcCipher.Xor

    val isOpen: Boolean get() = failure.get() == null

    /** Completes with the cause when this connection closes. */
    val closed = CompletableDeferred<BcException>()

    /** Gets the state messages that the camera sends by itself. It runs on the reader, so it must be fast. */
    @Volatile
    var onPush: ((BcMessage) -> Unit)? = null

    private fun start() {
        scope.launch { readLoop() }
        scope.launch { watchSilence() }
    }

    /** Sends one frame and returns the exchange that collects its replies. The caller must close it. */
    suspend fun open(command: Int, body: ByteArray = EMPTY, extension: ByteArray = EMPTY, reuse: Int? = null): Exchange {
        // Old firmware wants one request with the message number of the request before it.
        val number = reuse ?: nextNumber.getAndUpdate { if (it >= MAX_NUMBER) 1 else it + 1 }
        val frame = BcFrame(
            command,
            number,
            BcFrame.FLAGS_REQUEST,
            cipher.encrypt(extension, number),
            cipher.encrypt(body, number),
        )
        return send(frame)
    }

    /** Sends one frame as it is. Only the login needs this. */
    suspend fun send(frame: BcFrame): Exchange {
        val exchange = Exchange(frame.command, frame.number)
        exchanges[key(frame.command, frame.number)] = exchange
        try {
            // Look at the failure after the registration, so that fail() cannot miss this exchange.
            post(frame)
        } catch (e: Throwable) {
            exchange.close()
            throw e
        }
        return exchange
    }

    /** Sends one frame as it is, and reads no reply. The reader drops the replies. Only talk sound needs this. */
    suspend fun post(frame: BcFrame) {
        failure.get()?.let { throw it }
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                try {
                    socket.getOutputStream().run {
                        write(frame.encode())
                        flush()
                    }
                } catch (e: IOException) {
                    throw fail(BcDisconnectedException("Sending command ${frame.command} failed", e))
                }
            }
        }
    }

    /** Sends a request and returns its first reply, whatever its status is. */
    suspend fun request(command: Int, body: ByteArray = EMPTY, extension: ByteArray = EMPTY): BcMessage {
        val exchange = open(command, body, extension)
        try {
            return exchange.receive()
        } finally {
            exchange.close()
        }
    }

    fun close() {
        fail(BcDisconnectedException("The connection is closed"))
    }

    private suspend fun readLoop() {
        try {
            val input = socket.getInputStream().buffered(READ_BUFFER)
            while (true) {
                val frame = BcFrame.read(input)
                    ?: throw BcDisconnectedException("The camera closed the connection")
                lastReceived = System.nanoTime()
                // Frames without an exchange are event pushes, or late frames of a stopped stream.
                val exchange = exchanges[key(frame.command, frame.number)]
                if (exchange == null) {
                    if (frame.command in Command.PUSHES) push(frame)
                    continue
                }
                val message = BcMessage.decode(frame, cipher, exchange.mediaStarted)
                if (message.isMedia) exchange.mediaStarted = true
                deliver(exchange, message)
            }
        } catch (e: BcException) {
            fail(e)
        } catch (e: IOException) {
            fail(BcDisconnectedException("Receiving failed", e))
        }
    }

    private fun push(frame: BcFrame) {
        val listener = onPush ?: return
        try {
            listener(BcMessage.decode(frame, cipher))
        } catch (_: BcException) {
            // A push that this client cannot read must not close the connection.
        }
    }

    private suspend fun deliver(exchange: Exchange, message: BcMessage) {
        if (exchange.replies.trySend(message).isSuccess) return
        readerWaits = true
        try {
            exchange.replies.send(message)
        } catch (_: ClosedSendChannelException) {
            // The consumer is gone.
        } catch (_: CancellationException) {
            // Either the consumer is gone, or this connection closes. Only the second case must stop the reader.
            currentCoroutineContext().ensureActive()
        } finally {
            lastReceived = System.nanoTime()
            readerWaits = false
        }
    }

    private suspend fun watchSilence() {
        var lastKeepalive = System.nanoTime()
        while (scope.isActive) {
            delay(minOf(timeouts.keepalive / 4, 1_000).coerceAtLeast(10))
            if (readerWaits) continue
            val now = System.nanoTime()
            val silence = (now - lastReceived) / NANOS_PER_MILLI
            if (silence >= timeouts.dead) {
                fail(BcDisconnectedException("The camera sent nothing for $silence ms"))
                return
            }
            if (silence >= timeouts.keepalive && (now - lastKeepalive) / NANOS_PER_MILLI >= timeouts.keepalive) {
                lastKeepalive = now
                scope.launch {
                    try {
                        request(Command.KEEPALIVE)
                    } catch (_: BcException) {
                        // The silence check above decides when the connection is dead.
                    }
                }
            }
        }
    }

    /** Closes everything. Returns the first failure, because that one is the real cause. */
    private fun fail(cause: BcException): BcException {
        if (!failure.compareAndSet(null, cause)) return failure.get() ?: cause
        try {
            socket.close()
        } catch (_: IOException) {
            // Nothing more to do.
        }
        exchanges.values.forEach { it.replies.close(cause) }
        closed.complete(cause)
        scope.cancel()
        return cause
    }

    companion object {
        private val EMPTY = ByteArray(0)
        private const val REPLY_BUFFER = 64
        private const val READ_BUFFER = 64 * 1024
        private const val MAX_NUMBER = 0xffffff
        private const val NANOS_PER_MILLI = 1_000_000L

        private fun key(command: Int, number: Int): Long =
            (command.toLong() shl 32) or (number.toLong() and 0xffffffffL)

        suspend fun open(host: String, port: Int, timeouts: BcTimeouts): BcConnection =
            withContext(Dispatchers.IO) {
                val socket = Socket()
                try {
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(host, port), timeouts.connect.toInt())
                } catch (e: IOException) {
                    socket.close()
                    throw BcDisconnectedException("Cannot connect to the camera", e)
                }
                BcConnection(socket, timeouts).also { it.start() }
            }
    }
}
