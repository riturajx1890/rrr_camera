package com.rrrcamera.app.viewmodel

/**
 * What the focus/exposure UI shows (lock badge + ring, manual-focus slider).
 * Every transition mirrors what CameraEngine actually does to the session,
 * so the UI can't claim a lock or manual focus the camera isn't using.
 * Pure — unit-tested in FocusUiStateTest.
 */
data class FocusUiState(
    val isLocked: Boolean = false,
    val isManual: Boolean = false,
    /** Last manual distance in diopters — kept across resets so re-entering manual focus starts where the user left off. */
    val distance: Float = 0f
) {
    /** Long-press result: lockFocusAt switches AF to AUTO, so a successful lock also ends manual focus. */
    fun onLockResult(success: Boolean): FocusUiState =
        if (success) copy(isLocked = true, isManual = false) else copy(isLocked = false)

    fun onUnlock(): FocusUiState = copy(isLocked = false)

    /** Tap-to-focus: focusAt switches to one-shot AF and back to continuous, releasing any lock or manual focus. */
    fun onTapFocus(): FocusUiState = copy(isLocked = false, isManual = false)

    /** setFocusDistance switches AF off and releases the AE lock. */
    fun onManualFocus(distance: Float): FocusUiState =
        copy(isLocked = false, isManual = true, distance = distance.coerceAtLeast(0f))

    fun onManualFocusOff(): FocusUiState = copy(isManual = false)

    /** Exposure changes unlock AE first (a locked AE ignores compensation), like the stock camera. */
    fun onExposureChange(): FocusUiState = copy(isLocked = false)

    /** Any new/rebuilt session (reopen, lens switch, mode change, resume, video start/stop) starts in continuous AF with AE free. */
    fun onSessionRebuilt(): FocusUiState = copy(isLocked = false, isManual = false)
}
