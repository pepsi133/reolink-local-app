package org.reolinklocal.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.resume

/** Gives pictures of the video that a [VideoSurface] shows. */
class Snapshots {
    @Volatile
    internal var surface: Surface? = null

    /** The size of the video in pixels. Null while no frame is visible. */
    var size by mutableStateOf<IntSize?>(null)

    /**
     * The whole frame in the size of the video, also when the user zoomed in. Null if there is no frame.
     * The caller must recycle the bitmap: a frame of a large camera needs more than 60 MB.
     */
    suspend fun take(): Bitmap? {
        val from = surface?.takeIf { it.isValid } ?: return null
        val size = size ?: return null
        val bitmap = withContext(Dispatchers.Default) { Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888) }
        try {
            val result = suspendCancellableCoroutine { continuation ->
                try {
                    PixelCopy.request(from, bitmap, { continuation.resume(it) }, Handler(Looper.getMainLooper()))
                } catch (_: IllegalArgumentException) {
                    // The surface went away after the check.
                    continuation.resume(PixelCopy.ERROR_SOURCE_INVALID)
                }
            }
            if (result == PixelCopy.SUCCESS) return bitmap
        } catch (e: CancellationException) {
            // The copy can still write to the bitmap, so the garbage collector frees it later.
            throw e
        }
        bitmap.recycle()
        return null
    }

    /** Saves the frame as a picture. False if there is no frame, or if the phone did not save the file. */
    suspend fun save(context: Context, name: String): Boolean {
        val bitmap = take() ?: return false
        return try {
            savePicture(context, bitmap, name, LocalDateTime.now())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The media store has more errors than IOException, for example when the storage is not there.
            false
        } finally {
            bitmap.recycle()
        }
    }
}

private const val PICTURE_FOLDER = "Local Cameras"
private const val JPEG_QUALITY = 92

/** Saves [bitmap] in the public "Pictures" folder. [name] is without ".jpg". */
suspend fun savePicture(context: Context, bitmap: Bitmap, name: String, takenAt: LocalDateTime) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$PICTURE_FOLDER")
        put(MediaStore.Images.Media.IS_PENDING, 1)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.DATE_TAKEN, takenAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    }
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val uri = resolver.insert(collection, values) ?: throw IOException("No new picture file")
    try {
        val stream = resolver.openOutputStream(uri) ?: throw IOException("The new picture file does not open")
        stream.use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)) throw IOException("The picture was not written") }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}
