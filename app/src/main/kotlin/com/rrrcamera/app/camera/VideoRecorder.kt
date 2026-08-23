package com.rrrcamera.app.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker

class VideoRecorder(private val context: Context) {

    private var activeRecording: Recording? = null

    fun start(
        videoCapture: VideoCapture<Recorder>,
        displayName: String,
        onEvent: (VideoRecordEvent) -> Unit
    ) {
        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RRR Camera")
        }
        val outputOptions = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(contentValues)
            .build()

        val pendingRecording = videoCapture.output.prepareRecording(context, outputOptions)
        val recordingWithAudio = if (hasAudioPermission()) pendingRecording.withAudioEnabled() else pendingRecording

        activeRecording = recordingWithAudio.start(ContextCompat.getMainExecutor(context)) { event -> onEvent(event) }
    }

    fun stop() {
        activeRecording?.stop()
        activeRecording = null
    }

    private fun hasAudioPermission(): Boolean =
        PermissionChecker.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PermissionChecker.PERMISSION_GRANTED
}
