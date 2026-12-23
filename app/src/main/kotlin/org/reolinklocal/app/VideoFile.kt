package org.reolinklocal.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/** A video in the public "Movies" folder. Other apps see it only after [publish]. */
class VideoFile private constructor(private val context: Context, val uri: Uri) {
    fun open(): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("The new video file does not open")

    fun publish() {
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null)
    }

    fun delete() {
        context.contentResolver.delete(uri, null, null)
    }

    companion object {
        private const val FOLDER = "Local Cameras"

        /** [name] without ".mp4". */
        fun create(context: Context, name: String, recordedAt: LocalDateTime): VideoFile {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                put(MediaStore.Video.Media.IS_PENDING, 1)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.DATE_TAKEN, recordedAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            }
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = context.contentResolver.insert(collection, values) ?: throw IOException("No new video file")
            return VideoFile(context, uri)
        }
    }
}
