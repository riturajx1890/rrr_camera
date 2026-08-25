package com.rrrcamera.app.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import java.io.File

private const val TAG = "VideoRecorder"

/**
 * Raw MediaRecorder + a Camera2 recording Surface — CameraX's VideoCapture
 * use case did this invisibly before; now that the engine is raw Camera2
 * (see CameraEngine), this app owns that plumbing directly. Ported from the
 * sibling Flutter project's already-working, device-tested VideoRecorder.
 *
 * Records to a private cache file first, then copies into MediaStore on
 * stop() — matches CameraEngine's still-capture path, which also decodes to
 * a Bitmap before any MediaStore write, so both capture paths share the same
 * "produce a local result, let the repository layer own gallery writes"
 * shape.
 */
class VideoRecorder(private val context: Context) {

    private var mediaRecorder: MediaRecorder? = null
    private var isRecording = false
    private var outputFile: File? = null

    fun prepare(width: Int, height: Int, fps: Int, useH265: Boolean, isAudioEnabled: Boolean): Surface {
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        val audioPermissionGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val effectiveAudio = isAudioEnabled && audioPermissionGranted
        if (isAudioEnabled && !audioPermissionGranted) {
            Log.w(TAG, "RECORD_AUDIO permission not granted — recording without audio")
        }

        val videoDir = File(context.cacheDir, "video_captures").apply { mkdirs() }
        val file = File(videoDir, "RRR_${System.currentTimeMillis()}.mp4")
        outputFile = file

        recorder.apply {
            if (effectiveAudio) setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(file.absolutePath)
            setVideoEncoder(if (useH265) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (effectiveAudio) setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setVideoSize(width, height)
            setVideoFrameRate(fps)
            setVideoEncodingBitRate(resolutionToBitrate(height, fps))
            if (effectiveAudio) {
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(128_000)
            }
            prepare()
        }

        mediaRecorder = recorder
        Log.d(TAG, "prepared H265=$useH265 audio=$effectiveAudio ${width}x${height}@${fps}fps -> ${file.name}")
        return recorder.surface
    }

    fun start() {
        check(!isRecording) { "Already recording" }
        mediaRecorder?.start()
        isRecording = true
    }

    /** Stops recording and moves the result into MediaStore, returning its Uri (null if nothing was recorded — MediaRecorder.stop() throws for a clip under ~0.5s). */
    fun stop(): Uri? {
        if (!isRecording) return null
        isRecording = false
        val file = outputFile

        val stoppedCleanly = try {
            mediaRecorder?.stop()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "stop() failed (clip too short?): ${e.message}")
            false
        } finally {
            mediaRecorder?.reset()
            mediaRecorder?.release()
            mediaRecorder = null
        }

        if (!stoppedCleanly || file == null || !file.exists()) return null
        return runCatching { saveToGallery(file) }
            .onFailure { Log.e(TAG, "Failed to save video to gallery: ${it.message}") }
            .getOrNull()
    }

    private fun saveToGallery(file: File): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                // Same folder the stock camera app saves to — see
                // GalleryRepositoryImpl.writeNewPhoto's matching comment.
                put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert returned null")
            context.contentResolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: error("Failed to open MediaStore output stream")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            file.delete()
            return uri
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        val dstFile = File(dir, "Camera/${file.name}").apply { parentFile?.mkdirs() }
        file.copyTo(dstFile, overwrite = true)
        file.delete()
        MediaScannerConnection.scanFile(context, arrayOf(dstFile.absolutePath), arrayOf("video/mp4"), null)
        return Uri.fromFile(dstFile)
    }

    // ~10 Mbps for 1080p, 20 Mbps for 2K, 50 Mbps for 4K — doubled above 30fps.
    private fun resolutionToBitrate(height: Int, fps: Int): Int {
        val base = when {
            height >= 2160 -> 50_000_000
            height >= 1440 -> 20_000_000
            else -> 10_000_000
        }
        return if (fps > 30) base * 2 else base
    }
}
