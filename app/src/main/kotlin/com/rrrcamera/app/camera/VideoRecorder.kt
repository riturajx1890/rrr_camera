package com.rrrcamera.app.camera

import android.Manifest
import android.annotation.SuppressLint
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
    private var codecRecording: CodecRecording? = null
    private var isRecording = false
    private var outputFile: File? = null

    /**
     * [capEncoderFps]: the camera may deliver more than [fps] frames a second
     * (a high-speed session running e.g. 60–120), so the clip goes through
     * [CodecRecording], whose encoder drops down to [fps]. [bootTimeClock]:
     * the camera stamps frames on the boot-time clock, for the sound to match.
     */
    fun prepare(
        width: Int,
        height: Int,
        fps: Int,
        useH265: Boolean,
        isAudioEnabled: Boolean,
        capEncoderFps: Boolean = false,
        bootTimeClock: Boolean = false
    ): Surface {
        if (capEncoderFps) return prepareCodec(width, height, fps, useH265, isAudioEnabled, bootTimeClock)
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        val effectiveAudio = audioAllowed(isAudioEnabled)
        val hevc = hevcFor(useH265, width, height, fps)
        val file = newOutputFile()

        recorder.apply {
            // CAMCORDER: the source phones tune for video (stereo where the mics allow).
            if (effectiveAudio) setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(file.absolutePath)
            setVideoEncoder(if (hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (effectiveAudio) setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setVideoSize(width, height)
            setVideoFrameRate(fps)
            setVideoEncodingBitRate(VideoBitrate.forRecording(width, height, fps, hevc))
            // Like the stock camera: 48 kHz stereo (plan PLAN_VIDEO V3.2). A mono
            // mic is recorded as mono by the platform.
            if (effectiveAudio) {
                setAudioChannels(2)
                setAudioSamplingRate(48_000)
                setAudioEncodingBitRate(192_000)
            }
            prepare()
        }

        mediaRecorder = recorder
        Log.d(TAG, "prepared H265=$hevc audio=$effectiveAudio ${width}x${height}@${fps}fps -> ${file.name}")
        return recorder.surface
    }

    private fun prepareCodec(width: Int, height: Int, fps: Int, useH265: Boolean, isAudioEnabled: Boolean, bootTimeClock: Boolean): Surface {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("a capped frame rate needs API 29")
        val effectiveAudio = audioAllowed(isAudioEnabled)
        val hevc = hevcFor(useH265, width, height, fps)
        val file = newOutputFile()
        val recording = try {
            CodecRecording(file, width, height, fps, hevc, VideoBitrate.forRecording(width, height, fps, hevc), effectiveAudio, bootTimeClock)
        } catch (e: Exception) {
            file.delete()
            outputFile = null
            throw e
        }
        codecRecording = recording
        Log.d(TAG, "prepared (codec, capped) H265=$hevc audio=$effectiveAudio ${width}x${height}@${fps}fps -> ${file.name}")
        return recording.surface
    }

    private fun audioAllowed(requested: Boolean): Boolean {
        val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (requested && !granted) Log.w(TAG, "RECORD_AUDIO permission not granted — recording without audio")
        return requested && granted
    }

    // H.265 only where the device can encode it at this size and rate: the
    // API 28 emulator (and many older phones) has no HEVC encoder, and asking
    // for one failed every recording in prepare().
    private fun hevcFor(useH265: Boolean, width: Int, height: Int, fps: Int): Boolean {
        val hevc = useH265 && hevcEncoderSupports(width, height, fps)
        if (useH265 && !hevc) Log.w(TAG, "no HEVC encoder for ${width}x${height}@$fps — recording H.264")
        return hevc
    }

    private fun newOutputFile(): File {
        val videoDir = MediaPublisher.pendingDir(context, MediaPublisher.PENDING_VIDEOS)
        return File(videoDir, "RRR_${System.currentTimeMillis()}.mp4").also { outputFile = it }
    }

    private fun hevcEncoderSupports(width: Int, height: Int, fps: Int): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } &&
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).videoCapabilities
                    ?.areSizeAndRateSupported(width, height, fps.toDouble()) == true
        }
    }.getOrDefault(false)

    @SuppressLint("NewApi") // codecRecording is only ever created on API 29+ (prepareCodec)
    fun start() {
        check(!isRecording) { "Already recording" }
        codecRecording?.start() ?: mediaRecorder?.start()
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
    @SuppressLint("NewApi") // as start()
    fun stop(): RecordingResult {
        if (!isRecording) return RecordingResult.Discarded("not recording")
        isRecording = false
        val file = outputFile
        outputFile = null

        val codec = codecRecording
        val stoppedCleanly = try {
            if (codec != null) {
                codecRecording = null
                codec.finish()
            } else {
                mediaRecorder?.stop()
                true
            }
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

    @SuppressLint("NewApi") // as start()
    private fun releaseRecorder() {
        codecRecording?.let { runCatching { it.release() } }
        codecRecording = null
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
}
