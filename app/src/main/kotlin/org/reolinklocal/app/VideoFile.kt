package org.reolinklocal.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/** A video in the public "Movies" folder. Other apps see it only after [publish]. */
class VideoFile private constructor(private val context: Context, val uri: Uri) {
    fun open(): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("The new video file does not open")

    fun publish() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null)
    }

    fun delete() {
        context.contentResolver.delete(uri, null, null)
    }

    companion object {
        private const val FOLDER = "Local Cameras"

        /** [name] without ".mp4". Android 9 needs the permission to write to the storage. */
        fun create(context: Context, name: String, recordedAt: LocalDateTime): VideoFile {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.DATE_TAKEN, recordedAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            }
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                values.put(MediaStore.Video.Media.IS_PENDING, 1)
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                @Suppress("DEPRECATION")
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER)
                folder.mkdirs()
                @Suppress("DEPRECATION")
                values.put(MediaStore.Video.Media.DATA, freeName(folder, name).path)
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val uri = context.contentResolver.insert(collection, values) ?: throw IOException("No new video file")
            return VideoFile(context, uri)
        }

        /** Newer Android versions do this by themselves. */
        private fun freeName(folder: File, name: String): File =
            generateSequence(0) { it + 1 }
                .map { File(folder, if (it == 0) "$name.mp4" else "$name ($it).mp4") }
                .first { !it.exists() }
    }
}
