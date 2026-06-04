package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_xcursor_manager_create
import dev.junckes.knwm.bindings.wlroots.wlr_xcursor_manager_destroy
import dev.junckes.knwm.bindings.wlroots.wlr_xcursor_manager_load
import kotlinx.cinterop.CPointer

class WlrXCursorManager private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xcursor_manager>,
) {
    fun load(scale: Float): Boolean {
        return wlr_xcursor_manager_load(handle, scale)
    }

    fun destroy() {
        wlr_xcursor_manager_destroy(handle)
    }

    companion object {
        fun create(size: UInt = 24u): WlrXCursorManager {
            return WlrXCursorManager(
                wlrRequire(
                    wlr_xcursor_manager_create(null, size),
                    "failed to create xcursor manager",
                ),
            )
        }
    }
}
