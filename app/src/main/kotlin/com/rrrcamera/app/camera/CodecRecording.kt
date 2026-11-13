package com.rrrcamera.app.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val TAG = "CodecRecording"

/**
 * A recording through MediaCodec + MediaMuxer, for 60 fps clips on phones
 * that offer 60 only in the high-speed session (plan PLAN_VIDEO V2.1). There
 * the sensor may run anywhere in e.g. 60–120 fps; MediaRecorder would write
 * every frame, so the encoder is told to drop down to [fps]
 * (KEY_MAX_FPS_TO_ENCODER, API 29). Audio matches VideoRecorder: CAMCORDER,
 * AAC 48 kHz stereo 192 kbit/s, timed on the camera's own clock
 * ([bootTimeClock]: SENSOR_INFO_TIMESTAMP_SOURCE is REALTIME) so sound and
 * picture line up.
 *
 * Lifecycle: construct (encoder running, [surface] ready for the camera) →
 * [start] (audio) → [finish] or [release].
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class CodecRecording(
    file: File,
    width: Int,
    height: Int,
    private val fps: Int,
    hevc: Boolean,
    bitrate: Int,
    private val audio: Boolean,
    private val bootTimeClock: Boolean
) {
    private val encoderThread = HandlerThread("rrr-video-encoder").apply { start() }
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val video: MediaCodec
    val surface: Surface

    private val lock = Any()
    private var videoTrack = -1
    private var audioTrack = -1
    private var audioExpected = audio
    private var muxerStarted = false
    private var videoSamples = 0
    private var firstVideoUs = -1L
    private var lastAudioUs = -1L
    private val pending = ArrayList<Sample>()
    private val videoEnded = CountDownLatch(1)

    @Volatile private var audioRunning = false
    private var audioThread: Thread? = null

    private class Sample(val video: Boolean, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private val videoCallback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val buffer = codec.getOutputBuffer(index)
                if (buffer != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    write(video = true, buffer, info)
                }
                codec.releaseOutputBuffer(index, false)
            } catch (e: Exception) {
                Log.w(TAG, "video output: ${e.message}")
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) videoEnded.countDown()
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.e(TAG, "video encoder: ${e.message}")
            videoEnded.countDown()
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = addTrack(video = true, format)
    }

    init {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real time
        }
        val codec = MediaCodec.createEncoderByType(mime)
        try {
            codec.setCallback(videoCallback, Handler(encoderThread.looper))
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (e: Exception) {
            runCatching { codec.release() }
            runCatching { muxer.release() }
            encoderThread.quitSafely()
            throw e
        }
        video = codec
        Log.i(TAG, "encoder ${if (hevc) "H.265" else "H.264"} ${width}x$height capped at $fps fps, ${bitrate / 1_000_000} Mbit/s")
    }

    /** Starts the sound; the picture is already flowing into [surface]. */
    fun start() {
        if (!audio) return
        audioRunning = true
        audioThread = thread(name = "rrr-audio-encoder") { runAudio() }
    }

    /** Ends the clip and writes the file. False when nothing usable was recorded. */
    fun finish(): Boolean {
        audioRunning = false
        runCatching { video.signalEndOfInputStream() }
        if (!videoEnded.await(END_TIMEOUT_MS, TimeUnit.MILLISECONDS)) Log.w(TAG, "video encoder didn't finish in time")
        audioThread?.join(END_TIMEOUT_MS)
        val usable = synchronized(lock) { muxerStarted && videoSamples > 0 }
        return release() && usable
    }

    /** Stops everything without caring about the file. True when the muxer closed cleanly. */
    fun release(): Boolean {
        audioRunning = false
        runCatching { video.stop() }
        runCatching { video.release() }
        runCatching { surface.release() }
        val closed = synchronized(lock) {
            val stopped = !muxerStarted || runCatching { muxer.stop() }.onFailure { Log.w(TAG, "muxer stop: ${it.message}") }.isSuccess
            runCatching { muxer.release() }
            muxerStarted = false
            stopped
        }
        encoderThread.quitSafely()
        return closed
    }

    // ── Muxing ───────────────────────────────────────────────────────────

    private fun addTrack(video: Boolean, format: MediaFormat) = synchronized(lock) {
        if (muxerStarted) return@synchronized
        if (video) videoTrack = muxer.addTrack(format) else audioTrack = muxer.addTrack(format)
        maybeStartMuxer()
    }

    /** Lock held. Starts once every expected track is known, then writes what waited. */
    private fun maybeStartMuxer() {
        if (muxerStarted || videoTrack < 0 || (audioExpected && audioTrack < 0)) return
        muxer.start()
        muxerStarted = true
        pending.forEach { writeLocked(it.video, it.data, it.info) }
        pending.clear()
    }

    private fun write(video: Boolean, buffer: ByteBuffer, info: MediaCodec.BufferInfo) = synchronized(lock) {
        if (video && firstVideoUs < 0) firstVideoUs = info.presentationTimeUs
        if (muxerStarted) {
            writeLocked(video, buffer, info)
        } else if (pending.size < MAX_PENDING) {
            buffer.position(info.offset)
            buffer.limit(info.offset + info.size)
            val copy = ByteBuffer.allocateDirect(info.size).put(buffer).also { it.flip() }
            pending += Sample(video, copy, MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) })
        }
    }

    private fun writeLocked(video: Boolean, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (video) {
            muxer.writeSampleData(videoTrack, buffer, info)
            videoSamples++
        } else {
            // Sound from before the first picture, or out of order, is dropped.
            if (firstVideoUs < 0 || info.presentationTimeUs < firstVideoUs || info.presentationTimeUs <= lastAudioUs) return
            lastAudioUs = info.presentationTimeUs
            muxer.writeSampleData(audioTrack, buffer, info)
        }
    }

    private fun audioFailed(reason: String) {
        Log.w(TAG, "recording without sound: $reason")
        synchronized(lock) {
            audioExpected = false
            maybeStartMuxer()
        }
    }

    // ── Audio ────────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission") // VideoRecorder only asks for sound once RECORD_AUDIO is granted
    private fun runAudio() {
        val channelMask = AudioFormat.CHANNEL_IN_STEREO
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return audioFailed("no PCM buffer size")
        val bufferSize = maxOf(minBuffer * 2, 16_384)
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
        }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            return audioFailed("AudioRecord didn't initialise")
        }
        val aac = runCatching { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC) }.getOrNull()
        if (aac == null) {
            record.release()
            return audioFailed("no AAC encoder")
        }
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }
            aac.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aac.start()
            record.startRecording()
            encodeAudio(record, aac)
        } catch (e: Exception) {
            Log.e(TAG, "audio: ${e.message}")
            synchronized(lock) { if (audioTrack < 0) { audioExpected = false; maybeStartMuxer() } }
        } finally {
            runCatching { record.stop() }
            record.release()
            runCatching { aac.stop() }
            aac.release()
        }
    }

    private fun encodeAudio(record: AudioRecord, aac: MediaCodec) {
        val stamp = AudioTimestamp()
        val timebase = if (bootTimeClock) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC
        val startNs = clockNs()
        var framesRead = 0L
        var lastPtsUs = -1L
        val info = MediaCodec.BufferInfo()
        var endQueued = false
        var ended = false

        fun ptsUs(): Long {
            val ns = if (record.getTimestamp(stamp, timebase) == AudioRecord.SUCCESS) {
                stamp.nanoTime + (framesRead - stamp.framePosition) * 1_000_000_000L / SAMPLE_RATE
            } else {
                startNs + framesRead * 1_000_000_000L / SAMPLE_RATE
            }
            return maxOf(ns / 1000, lastPtsUs + 1).also { lastPtsUs = it }
        }

        while (!ended) {
            if (!endQueued) {
                val index = aac.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                if (index >= 0) {
                    val input = aac.getInputBuffer(index) ?: error("no audio input buffer")
                    input.clear()
                    if (!audioRunning) {
                        aac.queueInputBuffer(index, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        endQueued = true
                    } else {
                        val pts = ptsUs()
                        val read = record.read(input, input.remaining() - input.remaining() % BYTES_PER_FRAME)
                        val size = read.coerceAtLeast(0)
                        framesRead += size / BYTES_PER_FRAME
                        aac.queueInputBuffer(index, 0, size, pts, 0)
                    }
                }
            }
            while (true) {
                val index = aac.dequeueOutputBuffer(info, 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(video = false, aac.outputFormat)
                    index >= 0 -> {
                        val output = aac.getOutputBuffer(index)
                        if (output != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            write(video = false, output, info)
                        }
                        aac.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                    }
                    else -> break
                }
                if (ended) break
            }
        }
    }

    private fun clockNs(): Long = if (bootTimeClock) SystemClock.elapsedRealtimeNanos() else System.nanoTime()

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        const val BYTES_PER_FRAME = 2 * CHANNELS
        const val AUDIO_BITRATE = 192_000
        const val DEQUEUE_TIMEOUT_US = 10_000L
        const val END_TIMEOUT_MS = 3_000L
        /** Samples held while waiting for the second track's format (a few seconds at most). */
        const val MAX_PENDING = 600
    }
}
