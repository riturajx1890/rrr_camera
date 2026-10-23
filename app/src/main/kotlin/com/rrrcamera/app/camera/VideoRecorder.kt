package com.rrrcamera.app.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.rrrcamera.app.data.datasource.MediaPublisher
import java.io.File

private const val TAG = "VideoRecorder"

/** How a recording ended — the stop isn't finished until one of these exists (design doc 03 §3.6). */
sealed interface RecordingResult {
    data class Saved(val uri: Uri) : RecordingResult
    data class Discarded(val reason: String) : RecordingResult
    data class Failed(val error: Throwable) : RecordingResult
}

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

        // H.265 only where the device can encode it at this size and rate:
        // the API 28 emulator (and many older phones) has no HEVC encoder,
        // and asking for one failed every recording in prepare().
        val hevc = useH265 && hevcEncoderSupports(width, height, fps)
        if (useH265 && !hevc) Log.w(TAG, "no HEVC encoder for ${width}x${height}@$fps — recording H.264")

        val videoDir = MediaPublisher.pendingDir(context, MediaPublisher.PENDING_VIDEOS)
        val file = File(videoDir, "RRR_${System.currentTimeMillis()}.mp4")
        outputFile = file

        recorder.apply {
            if (effectiveAudio) setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(file.absolutePath)
            setVideoEncoder(if (hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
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
        Log.d(TAG, "prepared H265=$hevc audio=$effectiveAudio ${width}x${height}@${fps}fps -> ${file.name}")
        return recorder.surface
    }

    private fun hevcEncoderSupports(width: Int, height: Int, fps: Int): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } &&
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).videoCapabilities
                    ?.areSizeAndRateSupported(width, height, fps.toDouble()) == true
        }
    }.getOrDefault(false)

    fun start() {
        check(!isRecording) { "Already recording" }
        mediaRecorder?.start()
        isRecording = true
    }

    val isActive: Boolean get() = isRecording

    /**
     * Stops recording and publishes the clip. Blocking: MediaRecorder.stop()
     * can take hundreds of ms to write the moov atom and the copy is the size
     * of the clip, so callers run this on IO, never Main or the camera thread.
     * Always ends with the recorder released and no pending row or temp file
     * left behind (design doc 03 §3.6).
     */
    fun stop(): RecordingResult {
        if (!isRecording) return RecordingResult.Discarded("not recording")
        isRecording = false
        val file = outputFile
        outputFile = null

        val stoppedCleanly = try {
            mediaRecorder?.stop()
            true
        } catch (e: RuntimeException) {
            // MediaRecorder.stop() throws for a clip under ~0.5s.
            Log.w(TAG, "stop() failed (clip too short?): ${e.message}")
            false
        } finally {
            releaseRecorder()
        }

        if (!stoppedCleanly || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            return RecordingResult.Discarded("clip too short")
        }
        return try {
            RecordingResult.Saved(saveToGallery(file))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save video to gallery: ${e.message}")
            file.delete()
            RecordingResult.Failed(e)
        }
    }

    /** Drops a prepared-but-unstarted (or failed) recording: releases the recorder and deletes its file. */
    fun discard() {
        isRecording = false
        releaseRecorder()
        outputFile?.delete()
        outputFile = null
    }

    private fun releaseRecorder() {
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
    }

    private fun saveToGallery(file: File): Uri {
        if (!MediaPublisher.isScopedStorage) {
            // API 24–28: no IS_PENDING, so the clip only enters DCIM once complete.
            return MediaPublisher.publishLegacy(
                context, file, file.nameWithoutExtension, "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            )
        }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            // Same folder the stock camera app saves to — see
            // GalleryRepositoryImpl.createPendingPhoto's matching comment.
            put(MediaStore.Video.Media.RELATIVE_PATH, MediaPublisher.RELATIVE_DIR)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null")
        try {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: error("Failed to open MediaStore output stream")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        } catch (e: Exception) {
            // Before, a failed copy left a pending row behind forever.
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
        }
        file.delete()
        return uri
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
