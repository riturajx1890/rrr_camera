package com.rrrcamera.app.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraLayoutTest {

    private data class Screen(val name: String, val w: Float, val h: Float, val status: Float, val nav: Float)

    private val screens = listOf(
        Screen("16:9 old phone, 3-button nav", 360f, 640f, 24f, 48f),
        Screen("18:9", 360f, 720f, 24f, 48f),
        Screen("19.5:9 gesture nav", 393f, 852f, 24f, 24f),
        Screen("20:9 Pixel-ish", 412f, 915f, 32f, 24f),
        Screen("20:9 tall nav", 412f, 915f, 32f, 48f),
        Screen("21:9 tall", 411f, 959f, 32f, 24f)
    )

    @Test
    fun `viewfinder is always exactly full-width 4 by 3`() {
        screens.forEach { s ->
            val spec = computeCameraLayout(s.w, s.h, s.status, s.nav)
            assertEquals(s.name, s.w * 4f / 3f, spec.viewfinderHeight, 0.001f)
        }
    }

    @Test
    fun `controls always get at least the minimum panel height above the nav bar`() {
        screens.forEach { s ->
            val spec = computeCameraLayout(s.w, s.h, s.status, s.nav)
            val panelHeight = s.h - spec.controlsTop - s.nav
            assertTrue("${s.name}: panel $panelHeight", panelHeight >= BOTTOM_PANEL_MIN_HEIGHT_DP - 0.001f)
        }
    }

    @Test
    fun `viewfinder never starts above the screen`() {
        screens.forEach { s ->
            val spec = computeCameraLayout(s.w, s.h, s.status, s.nav)
            assertTrue(s.name, spec.viewfinderTop >= 0f)
            assertTrue(s.name, spec.visibleViewfinderHeight > 0f)
        }
    }

    @Test
    fun `tall screen keeps preview below a solid top bar with no overlap`() {
        val spec = computeCameraLayout(412f, 915f, 32f, 24f, topBarHeight = 64f)
        assertEquals(96f, spec.viewfinderTop, 0.001f)
        assertEquals(0f, spec.overlayTopInset, 0.001f)
        assertEquals(spec.viewfinderBottom, spec.controlsTop, 0.001f)
    }

    @Test
    fun `medium screen slides preview under the top bar before overlapping the controls`() {
        // Height where the preview fits without the top bar but not below it.
        val spec = computeCameraLayout(393f, 760f, 24f, 24f, topBarHeight = 64f)
        // 760 - (172 + 24) - 524 = 40 -> preview top at 40, under the 88dp status+top bar.
        assertEquals(40f, spec.viewfinderTop, 0.001f)
        assertEquals(48f, spec.overlayTopInset, 0.001f)
        assertEquals(spec.viewfinderBottom, spec.controlsTop, 0.001f)
    }

    @Test
    fun `short screen overlaps the bottom panel instead of squeezing the preview`() {
        val spec = computeCameraLayout(360f, 640f, 24f, 48f)
        assertEquals(0f, spec.viewfinderTop, 0.001f)
        assertEquals(480f, spec.viewfinderHeight, 0.001f)
        assertEquals(640f - 172f - 48f, spec.controlsTop, 0.001f)
        assertTrue(spec.controlsTop < spec.viewfinderBottom)
    }

    @Test
    fun `zero size returns an empty layout instead of crashing`() {
        val spec = computeCameraLayout(0f, 0f, 24f, 24f)
        assertEquals(0f, spec.viewfinderHeight, 0f)
    }

    @Test
    fun `video preview is full-width 16 by 9 when the screen is tall enough`() {
        // Regression: the video preview filled the whole height instead of a 16:9 frame.
        val (w, h) = fitPreview(containerWidth = 412f, containerHeight = 800f, heightPerWidth = VIDEO_PREVIEW_HEIGHT_PER_WIDTH)
        assertEquals(412f, w, 0.01f)
        assertEquals(412f * 16f / 9f, h, 0.01f)
    }

    @Test
    fun `video preview narrows instead of stretching on a short screen`() {
        val (w, h) = fitPreview(containerWidth = 412f, containerHeight = 600f, heightPerWidth = VIDEO_PREVIEW_HEIGHT_PER_WIDTH)
        assertEquals(600f, h, 0.01f)
        assertEquals(600f * 9f / 16f, w, 0.01f)
        assertEquals(16f / 9f, h / w, 0.001f)
    }

    @Test
    fun `fit preview handles an empty container`() {
        assertEquals(0f to 0f, fitPreview(0f, 0f, VIDEO_PREVIEW_HEIGHT_PER_WIDTH))
    }
}
