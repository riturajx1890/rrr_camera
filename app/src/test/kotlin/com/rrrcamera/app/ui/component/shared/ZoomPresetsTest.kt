package com.rrrcamera.app.ui.component.shared

import org.junit.Assert.assertEquals
import org.junit.Test

private const val EPS = 0.01f

class ZoomPresetsTest {

    private fun assertPresets(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, EPS) }
    }

    @Test
    fun `main lens only shows 1x and a 2x digital preset`() {
        assertPresets(listOf(1f, 2f), buildZoomPresets(listOf(1f), minZoom = 1f, maxZoom = 8f))
    }

    @Test
    fun `ultrawide plus main shows 0_6x 1x 2x`() {
        assertPresets(listOf(0.6f, 1f, 2f), buildZoomPresets(listOf(0.6f, 1f), minZoom = 0.6f, maxZoom = 8f))
    }

    @Test
    fun `main plus 3x tele shows 1x 2x 3x 6x`() {
        assertPresets(listOf(1f, 2f, 3f, 6f), buildZoomPresets(listOf(1f, 3f), minZoom = 1f, maxZoom = 10f))
    }

    @Test
    fun `ultrawide main and 3x tele shows the full set`() {
        assertPresets(
            listOf(0.6f, 1f, 2f, 3f, 6f),
            buildZoomPresets(listOf(0.6f, 1f, 3f), minZoom = 0.6f, maxZoom = 10f)
        )
    }

    @Test
    fun `a tele preset past the device max is dropped`() {
        // 3x tele would give 6x, but the device only reaches 4x.
        assertPresets(listOf(1f, 2f, 3f), buildZoomPresets(listOf(1f, 3f), minZoom = 1f, maxZoom = 4f))
    }

    @Test
    fun `a physical 2x tele is not printed twice`() {
        // Tele at 2x → 2x and 4x; the synthetic 2x must not duplicate it.
        assertPresets(listOf(1f, 2f, 4f), buildZoomPresets(listOf(1f, 2f), minZoom = 1f, maxZoom = 8f))
    }

    @Test
    fun `a 5x tele gives 5x and 10x when the range allows`() {
        assertPresets(listOf(1f, 2f, 5f, 10f), buildZoomPresets(listOf(1f, 5f), minZoom = 1f, maxZoom = 10f))
        // Range capped at 8x drops the 10x.
        assertPresets(listOf(1f, 2f, 5f), buildZoomPresets(listOf(1f, 5f), minZoom = 1f, maxZoom = 8f))
    }

    @Test
    fun `no 2x when the device cannot reach it`() {
        assertPresets(listOf(1f), buildZoomPresets(listOf(1f), minZoom = 1f, maxZoom = 1.5f))
    }
}
