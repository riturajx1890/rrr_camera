package com.rrrcamera.app.domain.usecase

import com.rrrcamera.app.profiles.BaseFilter

/**
 * Deliberate no-op — filter selection itself is just FilterViewModel state;
 * the actual color processing happens in FilterRenderer.kt, invoked at
 * capture time via CapturePhotoUseCase(filter), not through this use case.
 * Kept as a real collaborator (rather than removed) so FilterViewModel has
 * something concrete to call instead of a TODO.
 */
class ApplyFilterUseCase {
    operator fun invoke(filter: BaseFilter) {
        // See FilterRenderer.kt — this use case intentionally does nothing.
    }
}
