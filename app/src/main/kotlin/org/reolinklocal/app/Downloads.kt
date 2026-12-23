package org.reolinklocal.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.BcStatusException
import org.reolinklocal.bc.DownloadEvent
import org.reolinklocal.bc.MediaRecord
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.StreamQuality
import org.reolinklocal.bc.toMp4Samples
import java.time.format.DateTimeFormatter

sealed interface DownloadState {
    /** Camera and start time. */
    val title: String

    data class Running(override val title: String, val percent: Int) : DownloadState

    /** More than one file only if the camera changed its video format inside the range. */
    data class Saved(override val title: String, val files: List<Uri>) : DownloadState

    data class Failed(override val title: String, @StringRes val message: Int, val code: Int?) : DownloadState
}

/** Saves recordings as MP4 files, one download at a time. It continues when the user leaves the screen. */
class Downloads(private val context: Context, private val connections: CameraConnections) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow<DownloadState?>(null)
    private var job: Job? = null

    /** The running or the last download. */
    val state: StateFlow<DownloadState?> = mutableState.asStateFlow()

    /** [span] is the part of [range] from its first to its last video. It is only for the progress. */
    fun start(camera: Camera, range: TimeRange, span: TimeRange, quality: StreamQuality) {
        if (state.value is DownloadState.Running) return
        val title = "${camera.name} ${range.start.format(TITLE_TIME)}"
        mutableState.value = DownloadState.Running(title, 0)
        // The service keeps the app alive, and it shows the progress.
        context.startForegroundService(Intent(context, DownloadService::class.java))
        job = scope.launch {
            mutableState.value = try {
                DownloadState.Saved(title, save(camera, range, quality) { micros ->
                    val percent = (micros / 10_000 / span.seconds).coerceIn(0, 99).toInt()
                    mutableState.value = DownloadState.Running(title, percent)
                })
            } catch (e: CancellationException) {
                mutableState.value = null
                throw e
            } catch (e: BcLoginException) {
                DownloadState.Failed(title, cameraFailure(e, R.string.error_download).message, e.status)
            } catch (e: BcStatusException) {
                DownloadState.Failed(title, R.string.error_download, e.status)
            } catch (_: BcException) {
                DownloadState.Failed(title, R.string.error_download_connection, null)
            } catch (_: NoVideoException) {
                DownloadState.Failed(title, R.string.error_download_empty, null)
            } catch (_: Exception) {
                DownloadState.Failed(title, R.string.error_download_storage, null)
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Forgets the last download. Its file stays. */
    fun dismiss() {
        if (state.value !is DownloadState.Running) mutableState.value = null
    }

    private suspend fun save(
        camera: Camera,
        range: TimeRange,
        quality: StreamQuality,
        onProgress: (Long) -> Unit,
    ): List<Uri> {
        val name = fileName(camera.name, range)
        val files = mutableListOf<VideoFile>()
        var descriptor: ParcelFileDescriptor? = null
        var writer: Mp4Writer? = null
        fun finishFile() {
            writer?.finish()
            writer = null
            descriptor?.close()
            descriptor = null
        }
        try {
            connections.separate(camera).use { client ->
                var first: Long? = null
                client.download(range.start, range.end, quality)
                    .mapNotNull { (it as? DownloadEvent.Media)?.record }
                    .mapNotNull { record ->
                        if (record is MediaRecord.Video) {
                            val start = first ?: record.timestampMicros.also { first = it }
                            onProgress(record.timestampMicros - start)
                        }
                        record
                    }
                    .toMp4Samples()
                    .collect { event ->
                        when (event) {
                            is Mp4Event.Header -> {
                                finishFile()
                                val part = if (files.isEmpty()) name else "$name part ${files.size + 1}"
                                val file = VideoFile.create(context, part, range.start).also { files += it }
                                val opened = file.open().also { descriptor = it }
                                writer = Mp4Writer(opened.fileDescriptor, event)
                            }
                            is Mp4Event.Video -> writer?.write(event)
                            is Mp4Event.Audio -> writer?.write(event)
                        }
                    }
            }
            finishFile()
            if (files.isEmpty()) throw NoVideoException()
            currentCoroutineContext().ensureActive()
            files.forEach { it.publish() }
            return files.map { it.uri }
        } catch (e: Throwable) {
            writer?.release()
            descriptor?.close()
            files.forEach { it.delete() }
            throw e
        }
    }

    private class NoVideoException : Exception()

    companion object {
        private val TITLE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss")

        fun fileName(camera: String, range: TimeRange): String {
            val safe = camera.map { if (it.isLetterOrDigit() || it in " -_") it else '_' }.joinToString("").trim()
            return "${safe.take(60)} ${range.start.format(FILE_TIME)}".trim()
        }
    }
}
