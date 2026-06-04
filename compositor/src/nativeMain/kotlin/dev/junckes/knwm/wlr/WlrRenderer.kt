package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_renderer_autocreate
import dev.junckes.knwm.bindings.wlroots.wlr_renderer_init_wl_shm
import kotlinx.cinterop.CPointer

class WlrRenderer private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_renderer>,
) {
    var alive: Boolean = true
        private set

    fun initDisplay(display: WlDisplay): WlrLinuxDmabuf {
        checkAlive()
        wlrCheck(
            wlr_renderer_init_wl_shm(handle, display.handle),
            "failed to initialize wl_shm",
        )
        return WlrLinuxDmabuf.createWithRenderer(display, this, 5u)
    }

    private fun checkAlive() {
        check(alive) { "WlrRenderer used after destroy" }
    }

    companion object {
        fun autocreate(backend: WlrBackend): WlrRenderer {
            return WlrRenderer(
                wlrRequire(
                    wlr_renderer_autocreate(backend.handle),
                    "failed to create wlroots renderer",
                ),
            )
        }
    }
}
