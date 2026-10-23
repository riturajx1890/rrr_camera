package com.rrrcamera.app.ui.component.shared

import com.rrrcamera.app.data.model.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ModeSwipeTest {

    @Test
    fun `swipe left advances to the next mode on the right`() {
        assertEquals(CaptureMode.VIDEO, modeAfterSwipe(CaptureMode.PHOTO, swipeLeft = true))
        assertEquals(CaptureMode.NIGHT, modeAfterSwipe(CaptureMode.PORTRAIT, swipeLeft = true))
    }

    @Test
    fun `swipe right goes to the previous mode on the left`() {
        assertEquals(CaptureMode.NIGHT, modeAfterSwipe(CaptureMode.PHOTO, swipeLeft = false))
        assertEquals(CaptureMode.PHOTO, modeAfterSwipe(CaptureMode.VIDEO, swipeLeft = false))
    }

    @Test
    fun `swiping past the last mode does nothing`() {
        assertNull(modeAfterSwipe(CaptureMode.VIDEO, swipeLeft = true))
    }

    @Test
    fun `swiping past the first mode does nothing`() {
        assertNull(modeAfterSwipe(CaptureMode.PORTRAIT, swipeLeft = false))
    }

    @Test
    fun `a non-swipeable mode never changes`() {
        assertNull(modeAfterSwipe(CaptureMode.PRO, swipeLeft = true))
        assertNull(modeAfterSwipe(CaptureMode.PRO, swipeLeft = false))
    }

    @Test
    fun `the swipe order is portrait night photo video and excludes pro`() {
        assertEquals(
            listOf(CaptureMode.PORTRAIT, CaptureMode.NIGHT, CaptureMode.PHOTO, CaptureMode.VIDEO),
            SWIPEABLE_MODES
        )
        assertFalse(CaptureMode.PRO in SWIPEABLE_MODES)
    }

    @Test
    fun `every swipeable mode can be reached by stepping across the list`() {
        // Walking left from the first mode visits each swipeable mode exactly once.
        val visited = generateSequence(SWIPEABLE_MODES.first()) { modeAfterSwipe(it, swipeLeft = true) }.toList()
        assertEquals(SWIPEABLE_MODES, visited)
    }
}
