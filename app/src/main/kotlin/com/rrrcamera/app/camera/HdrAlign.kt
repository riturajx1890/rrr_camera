package com.rrrcamera.app.camera

// Proxy scale and search window: ±SEARCH_RADIUS proxy pixels at 1/DOWNSAMPLE
// scale = ±64 full-resolution pixels, the same reach as NightMerge's search.
private const val DOWNSAMPLE = 8
private const val SEARCH_RADIUS = 8

// Pixels this close to the median (in 0..255 luma) flip between frames from
// noise alone, so they're left out of the comparison (Ward 2003's exclusion band).
private const val EXCLUSION = 4

// A real scene's threshold map barely changes one proxy pixel over (well
// under 20 % flips); noise flips about half. Above this, there is no
// structure to align on.
private const val TEXTURELESS_SELF_MISMATCH = 0.35f

// Under this share of proxy pixels clearly above or below the median, the
// frame is too flat to say anything about motion.
private const val MIN_CONFIDENT_FRACTION = 0.10f

/** Translation that best maps a bracket onto the reference, and how well it fits. */
data class HdrAlignment(
    val dx: Int,
    val dy: Int,
    /** Fraction of compared proxy pixels that still disagree after the shift (0 = perfect). */
    val mismatch: Float
)

/**
 * Exposure-invariant alignment for HDR brackets — Ward's median threshold
 * bitmaps ("Fast, Robust Image Registration for Compositing High Dynamic
 * Range Photographs", 2003). The brackets differ by ±2 EV, so comparing
 * pixel values (what NightMerge does for same-exposure frames) can't find
 * the offset. Thresholding each frame at its OWN median luma gives nearly
 * the same black/white map at any exposure; the shift that makes the two
 * maps agree best is the camera motion between the shots.
 *
 * Translation only, found on a downsampled proxy — the same simplification
 * and reach as NightMerge. Pure (no Android types), unit-tested.
 */
object HdrAlign {

    /** Mismatch above this after the best shift means motion the translation can't explain: don't fuse. */
    const val MAX_MISMATCH = 0.20f

    fun align(reference: IntArray, candidate: IntArray, width: Int, height: Int): HdrAlignment {
        val pw = width / DOWNSAMPLE
        val ph = height / DOWNSAMPLE
        if (pw <= 2 * SEARCH_RADIUS || ph <= 2 * SEARCH_RADIUS) return HdrAlignment(0, 0, 0f)

        val refLuma = proxyLuma(reference, width, pw, ph)
        val candLuma = proxyLuma(candidate, width, pw, ph)
        val refMedian = median(refLuma)
        val candMedian = median(candLuma)

        // A scene with no structure (a dark room, a plain wall, the lens
        // covered) gives a threshold map that is just noise: it disagrees
        // with itself one proxy pixel over. There is nothing to misalign
        // then, so fuse as shot — on device, a near-black scene was
        // rejected as "motion" every time and HDR never fused.
        // Two signs: almost every pixel sits inside the exclusion band around
        // the median (a dark, flat frame), or the map is noise.
        val confident = refLuma.count { kotlin.math.abs(it - refMedian) > EXCLUSION }
        if (confident < refLuma.size * MIN_CONFIDENT_FRACTION) return HdrAlignment(0, 0, 0f)
        val selfMismatch = mismatch(refLuma, refMedian, refLuma, refMedian, pw, ph, 1, 0)
        if (selfMismatch > TEXTURELESS_SELF_MISMATCH) return HdrAlignment(0, 0, 0f)

        var best = HdrAlignment(0, 0, Float.MAX_VALUE)
        for (dy in -SEARCH_RADIUS..SEARCH_RADIUS) {
            for (dx in -SEARCH_RADIUS..SEARCH_RADIUS) {
                val m = mismatch(refLuma, refMedian, candLuma, candMedian, pw, ph, dx, dy)
                if (m < best.mismatch) best = HdrAlignment(dx * DOWNSAMPLE, dy * DOWNSAMPLE, m)
            }
        }
        return best
    }

    /** Fraction of confidently-thresholded proxy pixels whose bits disagree with the candidate sampled at (+dx, +dy). */
    private fun mismatch(ref: IntArray, refMedian: Int, cand: IntArray, candMedian: Int, pw: Int, ph: Int, dx: Int, dy: Int): Float {
        var differ = 0
        var compared = 0
        for (y in SEARCH_RADIUS until ph - SEARCH_RADIUS) {
            for (x in SEARCH_RADIUS until pw - SEARCH_RADIUS) {
                val r = ref[y * pw + x]
                val c = cand[(y + dy) * pw + (x + dx)]
                if (kotlin.math.abs(r - refMedian) <= EXCLUSION || kotlin.math.abs(c - candMedian) <= EXCLUSION) continue
                compared++
                if ((r > refMedian) != (c > candMedian)) differ++
            }
        }
        return if (compared == 0) 0f else differ.toFloat() / compared
    }

    /** 0..255 luma, one sample per DOWNSAMPLE×DOWNSAMPLE block (block average, so noise doesn't decide the bit). */
    private fun proxyLuma(pixels: IntArray, width: Int, pw: Int, ph: Int): IntArray {
        val out = IntArray(pw * ph)
        val area = DOWNSAMPLE * DOWNSAMPLE
        for (py in 0 until ph) {
            for (px in 0 until pw) {
                var sum = 0
                for (y in py * DOWNSAMPLE until (py + 1) * DOWNSAMPLE) {
                    val row = y * width
                    for (x in px * DOWNSAMPLE until (px + 1) * DOWNSAMPLE) {
                        val p = pixels[row + x]
                        sum += (54 * ((p ushr 16) and 0xFF) + 183 * ((p ushr 8) and 0xFF) + 19 * (p and 0xFF)) ushr 8
                    }
                }
                out[py * pw + px] = sum / area
            }
        }
        return out
    }

    private fun median(values: IntArray): Int {
        val histogram = IntArray(256)
        for (v in values) histogram[v]++
        var seen = 0
        for (level in 0..255) {
            seen += histogram[level]
            if (seen * 2 >= values.size) return level
        }
        return 255
    }
}
