package org.reolinklocal.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.StreamQuality
import org.reolinklocal.bc.toMp4Samples
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * Small pictures of the recordings of one camera, for the list of the playback screen.
 *
 * The pictures come over a connection of their own, one after the other, because every answer on the connection of
 * the playback waits behind its video. The camera sends one key frame for a picture.
 */
class Thumbnails(private val context: Context, private val connection: CameraConnection) {
    private val pictures = mutableStateMapOf<LocalDateTime, ImageBitmap>()

    /** The loaded pictures, oldest first. */
    private val order = ArrayDeque<LocalDateTime>()
    private val asked = ConcurrentHashMap.newKeySet<LocalDateTime>()
    private val failures = ConcurrentHashMap<LocalDateTime, Int>()
    private val queue = Channel<LocalDateTime>(Channel.UNLIMITED)

    /** The picture of the recording that starts at [start], or null while there is none. */
    operator fun get(start: LocalDateTime): ImageBitmap? = pictures[start]

    /** Asks for the picture of the recording that starts at [start]. Call it from the main thread. */
    fun want(start: LocalDateTime) {
        if (asked.add(start)) queue.trySend(start)
    }

    /** Loads the wanted pictures until it is cancelled, or until the camera refuses the login. */
    suspend fun run() = withContext(Dispatchers.IO) {
        for (start in queue) {
            try {
                val bitmap = connection.use { load(it, start) } ?: continue
                if (order.size >= MAX_PICTURES) {
                    // The list asks again for a picture that is gone, when its row comes back.
                    val oldest = order.removeFirst()
                    pictures.remove(oldest)
                    asked.remove(oldest)
                }
                order.addLast(start)
                pictures[start] = bitmap.asImageBitmap()
            } catch (e: CancellationException) {
                // The screen went to the background. The picture is still wanted when it comes back.
                queue.trySend(start)
                throw e
            } catch (_: BcLoginException) {
                // No second login: the camera counts the failures.
                return@withContext
            } catch (_: BcException) {
                // Mostly a network error. Wait, so that a camera that is away does not get one connection after the
                // other, and try this picture once more.
                delay(RETRY_WAIT)
                if (failures.merge(start, 1, Int::plus) == 1) queue.trySend(start)
            } catch (_: Exception) {
                // The phone could not decode the frame.
            }
        }
    }

    private suspend fun load(client: BcClient, start: LocalDateTime): Bitmap? {
        val events = client.cover(start, StreamQuality.SUB).toMp4Samples().toList()
        val header = events.firstNotNullOfOrNull { it as? Mp4Event.Header } ?: return null
        val frame = events.firstNotNullOfOrNull { it as? Mp4Event.Video } ?: return null
        // The decoder of Android for single pictures reads files. A file with this one frame is the shortest way.
        val file = File.createTempFile("cover", ".mp4", context.cacheDir)
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { descriptor ->
                val writer = Mp4Writer(descriptor.fileDescriptor, Mp4Event.Header(header.video, null))
                try {
                    writer.write(Mp4Event.Video(0, true, frame.data))
                    writer.finish()
                } catch (e: Exception) {
                    writer.release()
                    throw e
                }
            }
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(file.path)
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.RGB_565 }
                val video = header.video
                val height = if (video.width > 0) WIDTH * video.height / video.width else WIDTH * 9 / 16
                return reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, height.coerceAtLeast(1), params)
            } finally {
                reader.release()
            }
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val WIDTH = 240

        /** About 90 kB each. */
        const val MAX_PICTURES = 200
        const val RETRY_WAIT = 5_000L
    }
}
