package org.reolinklocal.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcCredentials
import org.reolinklocal.bc.BcLoginException

/** One connection for each camera, shared by all screens. */
class CameraConnections {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val connections = mutableMapOf<String, CameraConnection>()

    /** An edited camera gets a new connection. The old one closes when nobody uses it. */
    @Synchronized
    fun of(camera: Camera): CameraConnection {
        connections[camera.id]?.takeIf { it.camera === camera }?.let { return it }
        return CameraConnection(camera, scope).also { connections[camera.id] = it }
    }

    /** A connection that no screen uses. A playback on the same connection would slow down a download. */
    fun separate(camera: Camera) = CameraConnection(camera, scope)
}

class CameraConnection(val camera: Camera, private val scope: CoroutineScope) {
    private val lock = Mutex()
    private var client: BcClient? = null
    private var users = 0
    private var closeJob: Job? = null

    /** A wrong password must not be sent again, because the camera counts the failures and locks the account. */
    private var refused: BcLoginException? = null

    /** Runs [block] with an open session. The session stays open for a short time after the last user. */
    suspend fun <T> use(block: suspend (BcClient) -> T): T {
        val session = lock.withLock {
            closeJob?.cancel()
            open().also { users++ }
        }
        try {
            return block(session)
        } finally {
            withContext(NonCancellable) {
                lock.withLock { if (--users == 0) closeLater() }
            }
        }
    }

    /** The user asked for one more login try. */
    suspend fun allowLogin() = lock.withLock { refused = null }

    private suspend fun open(): BcClient {
        client?.let { if (it.isOpen) return it else it.close() }
        client = null
        refused?.let { throw it }
        try {
            val credentials = BcCredentials(camera.user, camera.password, camera.isShared)
            return BcClient.connect(camera.host, credentials, camera.port).also { client = it }
        } catch (e: BcLoginException) {
            if (e.reason == BcLoginException.Reason.BAD_CREDENTIALS || e.reason == BcLoginException.Reason.REFUSED) {
                refused = e
            }
            throw e
        }
    }

    private fun closeLater() {
        closeJob = scope.launch {
            delay(IDLE_TIME)
            lock.withLock {
                if (users == 0) {
                    client?.close()
                    client = null
                }
            }
        }
    }

    private companion object {
        const val IDLE_TIME = 5_000L
    }
}
