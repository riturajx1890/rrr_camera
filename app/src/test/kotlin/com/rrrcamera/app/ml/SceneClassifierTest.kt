package com.rrrcamera.app.ml

import com.rrrcamera.app.data.model.SceneType
import org.junit.Assert.assertEquals
import org.junit.Test

class SceneClassifierTest {

    @Test
    fun `pure black frame has zero average luma`() {
        val pixels = IntArray(16) { argb(0, 0, 0) }
        assertEquals(0f, averageLumaPixels(pixels), 0.0001f)
    }

    @Test
    fun `pure white frame has average luma of 1`() {
        val pixels = IntArray(16) { argb(255, 255, 255) }
        assertEquals(1f, averageLumaPixels(pixels), 0.0001f)
    }

    @Test
    fun `mixed frame luma sits between black and white pixels`() {
        val pixels = intArrayOf(argb(0, 0, 0), argb(255, 255, 255))
        val luma = averageLumaPixels(pixels)
        assert(luma in 0.01f..0.99f) { "expected a mid-range luma, got $luma" }
    }

    @Test
    fun `a real food label above threshold categorizes as FOOD`() {
        assertEquals(SceneType.FOOD, categorizeLabel("pizza", 0.9f))
    }

    @Test
    fun `a real landscape label above threshold categorizes as LANDSCAPE`() {
        assertEquals(SceneType.LANDSCAPE, categorizeLabel("seashore", 0.5f))
    }

    @Test
    fun `an unmapped label categorizes as NONE regardless of confidence`() {
        assertEquals(SceneType.NONE, categorizeLabel("goldfish", 0.99f))
    }

    @Test
    fun `a real category label below the confidence threshold is rejected as NONE`() {
        assertEquals(SceneType.NONE, categorizeLabel("pizza", 0.1f))
    }

    @Test
    fun `low light overrides everything else`() {
        val result = resolveScene(luma = 0.02f, personMaskCoverage = 0.9f, labelCategory = SceneType.FOOD)
        assertEquals(SceneType.LOW_LIGHT, result)
    }

    @Test
    fun `portrait subject overrides the classifier label when not low light`() {
        val result = resolveScene(luma = 0.5f, personMaskCoverage = 0.8f, labelCategory = SceneType.LANDSCAPE)
        assertEquals(SceneType.PORTRAIT_SUBJECT, result)
    }

    @Test
    fun `falls through to the classifier label when neither cheap signal fires`() {
        val result = resolveScene(luma = 0.5f, personMaskCoverage = 0.1f, labelCategory = SceneType.MACRO)
        assertEquals(SceneType.MACRO, result)
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (255 shl 24) or (r shl 16) or (g shl 8) or b
}
