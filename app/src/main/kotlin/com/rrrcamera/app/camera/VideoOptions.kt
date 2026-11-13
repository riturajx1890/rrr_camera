package com.rrrcamera.app.camera

import com.rrrcamera.app.data.model.VideoQuality

/**
 * Which video resolutions and frame rates a camera can really record
 * (plan PLAN_VIDEO V2): the picker offers only these, and a choice the
 * current camera can't do (e.g. 4K after flipping to the front camera) falls
 * back to the closest one it can. Pure; unit-tested in VideoOptionsTest.
 */
object VideoOptions {

    /** Frame rates offered, lowest first. */
    val FRAME_RATES = listOf(30, 60)

    /** Slack on the 1/fps frame-time check: HALs report e.g. 16 666 667 ns for 60 fps. */
    private const val FRAME_TIME_SLACK_NS = 200_000L

    /**
     * Supported frame rates per resolution. A resolution counts when the
     * camera lists its exact size for MediaRecorder; a frame rate counts when
     * an AE target range covers it, the size's minimum frame duration allows
     * it, and a video encoder accepts that size at that rate.
     */
    internal fun probe(
        recorderSizes: List<PixelSize>,
        fpsRanges: List<IntRange>,
        minFrameDurationNs: (PixelSize) -> Long,
        encoderSupports: (width: Int, height: Int, fps: Int) -> Boolean,
        highSpeedRanges: (PixelSize) -> List<IntRange> = { emptyList() }
    ): Map<VideoQuality, List<Int>> = VideoQuality.entries.mapNotNull { quality ->
        val size = recorderSizes.firstOrNull { it.width == quality.width && it.height == quality.height } ?: return@mapNotNull null
        val minFrame = minFrameDurationNs(size)
        val rates = FRAME_RATES.filter { fps ->
            val normal = fpsRanges.any { fps in it } &&
                (minFrame <= 0L || minFrame <= 1_000_000_000L / fps + FRAME_TIME_SLACK_NS)
            val highSpeed = !normal && highSpeedRange(fps, highSpeedRanges(size)) != null
            (normal || highSpeed) && encoderSupports(quality.width, quality.height, fps)
        }
        if (rates.isEmpty()) null else quality to rates
    }.toMap()

    /**
     * The high-speed (constrained session) AE range to record [fps] with, when
     * the normal session can't: many phones (the vivo among them) list 60 fps
     * only there, as variable ranges like 60–120. A fixed [fps, fps] range is
     * best; else the range starting at [fps] with the lowest top, so the
     * sensor never runs slower than [fps] and the encoder drops the surplus
     * frames (VideoRecorder caps it at [fps]). Null when none starts at [fps].
     */
    fun highSpeedRange(fps: Int, ranges: List<IntRange>): IntRange? =
        ranges.filter { it.first == fps && it.last >= fps }.minByOrNull { it.last }

    /**
     * What to record when the user chose [quality] at [fps] on a camera with
     * [options]. Unknown options (empty: not probed yet, or a test) keep the
     * choice. Otherwise the choice if supported, else the largest supported
     * resolution not above it (else the smallest), and the highest supported
     * frame rate not above the chosen one (else the lowest).
     */
    fun effective(quality: VideoQuality, fps: Int, options: Map<VideoQuality, List<Int>>): Pair<VideoQuality, Int> {
        if (options.isEmpty()) return quality to fps
        val q = when {
            quality in options -> quality
            else -> options.keys.filter { it <= quality }.maxOrNull() ?: options.keys.min()
        }
        val rates = options.getValue(q)
        val f = if (fps in rates) fps else rates.filter { it <= fps }.maxOrNull() ?: rates.min()
        return q to f
    }
}
