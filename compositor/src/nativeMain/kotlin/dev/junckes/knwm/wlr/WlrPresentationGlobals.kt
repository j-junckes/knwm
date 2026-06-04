package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_fractional_scale_manager_v1_create
import dev.junckes.knwm.bindings.wlroots.wlr_viewporter_create
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_output_manager_v1_create
import kotlinx.cinterop.CPointer

class WlrViewporter private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_viewporter>,
) {
    companion object {
        fun create(display: WlDisplay): WlrViewporter {
            return WlrViewporter(
                wlrRequire(
                    wlr_viewporter_create(display.handle),
                    "failed to create viewporter",
                ),
            )
        }
    }
}

class WlrFractionalScaleManager private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_fractional_scale_manager_v1>,
) {
    companion object {
        private const val INTERFACE_VERSION = 1u

        fun create(display: WlDisplay): WlrFractionalScaleManager {
            return WlrFractionalScaleManager(
                wlrRequire(
                    wlr_fractional_scale_manager_v1_create(display.handle, INTERFACE_VERSION),
                    "failed to create fractional scale manager",
                ),
            )
        }
    }
}

class WlrXdgOutputManager private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_output_manager_v1>,
) {
    companion object {
        fun create(
            display: WlDisplay,
            outputLayout: WlrOutputLayout,
        ): WlrXdgOutputManager {
            return WlrXdgOutputManager(
                wlrRequire(
                    wlr_xdg_output_manager_v1_create(display.handle, outputLayout.handle),
                    "failed to create xdg output manager",
                ),
            )
        }
    }
}
