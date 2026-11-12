package com.rrrcamera.app.camera

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** Plan S3: skin gets gentler processing, a backlit face a bounded lift, and nothing else changes. */
class SkinRenderingTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    /** A mask of size w×h with the given skin / face-skin value inside [region], 0 elsewhere. */
    private fun mask(w: Int, h: Int, inside: (Int, Int) -> Boolean, face: Boolean = true): SkinMask {
        val skin = FloatArray(w * h) { i -> if (inside(i % w, i / w)) 1f else 0f }
        val faceSkin = if (face) skin.copyOf() else FloatArray(w * h)
        return SkinMask(w, h, skin, faceSkin, FloatArray(w * h))
    }

    @Test
    fun `no face lift unless the face is dark and darker than the frame`() {
        assertEquals(0f, SkinRendering.faceLiftFor(faceMean = 0.5f, frameMean = 0.8f)) // face not dark
        assertEquals(0f, SkinRendering.faceLiftFor(faceMean = 0.3f, frameMean = 0.35f)) // whole frame is dark
        val k = SkinRendering.faceLiftFor(faceMean = 0.2f, frameMean = 0.7f)
        assertTrue(k > 0f)
        assertTrue(k <= SkinRendering.MAX_FACE_LIFT)
    }

    @Test
    fun `the lift aims the face at the target, capped`() {
        val k = SkinRendering.faceLiftFor(faceMean = 0.35f, frameMean = 0.7f)
        // m + k·m·(1−m) ≈ 0.45
        assertEquals(SkinRendering.FACE_TARGET, 0.35f + k * 0.35f * 0.65f, 0.01f)
        assertEquals(SkinRendering.MAX_FACE_LIFT, SkinRendering.faceLiftFor(faceMean = 0.05f, frameMean = 0.9f), 1e-6f)
    }

    @Test
    fun `a backlit face is planned a lift, a well-lit one is not`() {
        val w = 32
        val h = 32
        val inFace: (Int, Int) -> Boolean = { x, y -> x in 8..23 && y in 8..23 }
        val backlit = IntArray(w * h) { i -> if (inFace(i % w, i / w)) gray(50) else gray(230) }
        val lit = IntArray(w * h) { i -> if (inFace(i % w, i / w)) gray(150) else gray(160) }
        assertTrue(SkinRendering.plan(mask(w, h, inFace), backlit).faceLift > 0f)
        assertEquals(0f, SkinRendering.plan(mask(w, h, inFace), lit).faceLift)
    }

    @Test
    fun `skin colour is measured in Lab`() {
        val w = 16
        val h = 16
        val tone = (0xFF shl 24) or (200 shl 16) or (150 shl 8) or 120 // a light skin tone
        val plan = SkinRendering.plan(mask(w, h, { _, _ -> true }), IntArray(w * h) { tone })
        val lab = plan.skinLab
        assertNotNull(lab)
        val (hue, chroma) = SkinRendering.hueChroma(lab!!)
        assertTrue("skin hue should be orange-ish, was $hue", hue in 30f..80f)
        assertTrue(chroma > 5f)
    }

    @Test
    fun `without skin in the photo, the clean-up is exactly the plain one`() = runBlocking {
        val w = 40
        val h = 40
        val random = Random(3)
        val pixels = IntArray(w * h) { gray(random.nextInt(40, 220)) }
        val noSkin = SkinRendering.plan(mask(w, h, { _, _ -> false }), pixels.copyOf())
        val plain = CleanPhoto.applyPixelsParallel(pixels, w, h, stripRows = 16, threads = 2)
        val withPlan = CleanPhoto.applyPixelsParallel(pixels, w, h, stripRows = 16, threads = 2, skin = noSkin)
        assertArrayEquals(plain, withPlan)
    }

    @Test
    fun `skin comes out smoother than the same texture outside it`() = runBlocking {
        val w = 64
        val h = 32
        val random = Random(5)
        // The same grainy mid-tone on both halves; the left half is skin.
        val pixels = IntArray(w * h) { gray(120 + random.nextInt(-12, 13)) }
        val plan = SkinRendering.plan(mask(w, h, { x, _ -> x < w / 2 }, face = false), pixels.copyOf())
        val out = CleanPhoto.applyPixelsParallel(pixels, w, h, stripRows = 16, threads = 2, skin = plan)
        fun roughness(x0: Int, x1: Int): Double {
            var sum = 0.0
            var count = 0
            for (y in 4 until h - 4) for (x in x0 + 4 until x1 - 5) {
                sum += abs(((out[y * w + x] ushr 8) and 0xFF) - ((out[y * w + x + 1] ushr 8) and 0xFF))
                count++
            }
            return sum / count
        }
        assertTrue("skin ${roughness(0, w / 2)} vs other ${roughness(w / 2, w)}", roughness(0, w / 2) < roughness(w / 2, w))
    }

    @Test
    fun `a backlit face gets brighter, the background doesn't change`() = runBlocking {
        val w = 32
        val h = 32
        val inFace: (Int, Int) -> Boolean = { x, y -> x in 8..23 && y in 8..23 }
        val pixels = IntArray(w * h) { i -> if (inFace(i % w, i / w)) gray(50) else gray(230) }
        val plan = SkinRendering.plan(mask(w, h, inFace), pixels.copyOf())
        val plain = CleanPhoto.applyPixelsParallel(pixels, w, h, stripRows = 16, threads = 2)
        val lifted = CleanPhoto.applyPixelsParallel(pixels, w, h, stripRows = 16, threads = 2, skin = plan)
        val centre = 16 * w + 16
        val corner = 1 * w + 1
        assertTrue((lifted[centre] and 0xFF) > (plain[centre] and 0xFF) + 5)
        assertEquals(plain[corner], lifted[corner])
    }
}
