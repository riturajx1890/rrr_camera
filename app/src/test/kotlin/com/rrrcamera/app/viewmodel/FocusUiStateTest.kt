package com.rrrcamera.app.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusUiStateTest {

    @Test
    fun `failed lock does not show a lock`() {
        // Regression: the ViewModel used to set locked = true unconditionally.
        assertFalse(FocusUiState().onLockResult(success = false).isLocked)
    }

    @Test
    fun `successful lock shows the lock and ends manual focus`() {
        val state = FocusUiState().onManualFocus(5f).onLockResult(success = true)
        assertTrue(state.isLocked)
        assertFalse(state.isManual)
    }

    @Test
    fun `lock is cleared when the session is rebuilt`() {
        // Regression: lock -> lens flip / zoom crossing kept the badge up.
        val state = FocusUiState().onLockResult(success = true).onSessionRebuilt()
        assertFalse(state.isLocked)
    }

    @Test
    fun `manual focus is cleared when the session is rebuilt but the distance is kept`() {
        val state = FocusUiState().onManualFocus(5f).onSessionRebuilt()
        assertFalse(state.isManual)
        assertEquals(5f, state.distance, 0f)
    }

    @Test
    fun `tap during manual focus returns to auto`() {
        // Regression: tap switched the camera to AF but the slider stayed in manual mode.
        val state = FocusUiState().onManualFocus(5f).onTapFocus()
        assertFalse(state.isManual)
    }

    @Test
    fun `tap while locked releases the lock`() {
        assertFalse(FocusUiState().onLockResult(success = true).onTapFocus().isLocked)
    }

    @Test
    fun `manual focus releases the lock`() {
        assertFalse(FocusUiState().onLockResult(success = true).onManualFocus(2f).isLocked)
    }

    @Test
    fun `exposure change releases the lock`() {
        assertFalse(FocusUiState().onLockResult(success = true).onExposureChange().isLocked)
    }

    @Test
    fun `negative manual distance is clamped to infinity`() {
        assertEquals(0f, FocusUiState().onManualFocus(-3f).distance, 0f)
    }
}
