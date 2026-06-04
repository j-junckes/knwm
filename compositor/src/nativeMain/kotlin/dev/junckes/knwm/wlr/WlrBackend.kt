package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_backend_autocreate
import dev.junckes.knwm.bindings.wlroots.wlr_backend_destroy
import dev.junckes.knwm.bindings.wlroots.wlr_backend_is_multi
import dev.junckes.knwm.bindings.wlroots.wlr_backend_start
import dev.junckes.knwm.bindings.wlroots.wlr_backend_is_wl
import dev.junckes.knwm.bindings.wlroots.wlr_backend_is_x11
import dev.junckes.knwm.bindings.wlroots.wlr_multi_for_each_backend
import dev.junckes.knwm.bindings.wlroots.wlr_wl_output_create
import dev.junckes.knwm.bindings.wlroots.wlr_wl_output_set_app_id
import dev.junckes.knwm.bindings.wlroots.wlr_wl_output_set_title
import dev.junckes.knwm.bindings.wlroots.wlr_x11_output_create
import dev.junckes.knwm.bindings.wlroots.wlr_x11_output_set_title
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.staticCFunction

class WlrBackend private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_backend>,
) {
    var alive: Boolean = true
        private set

    fun start() {
        checkAlive()
        wlrCheck(
            wlr_backend_start(handle),
            "failed to start wlroots backend",
        )
    }

    fun createNestedOutputIfNeeded() {
        checkAlive()

        if (wlr_backend_is_multi(handle)) {
            wlr_multi_for_each_backend(
                handle,
                staticCFunction(::createNestedOutputForBackend),
                null,
            )
        } else {
            createNestedOutputForBackend(handle, null)
        }
    }

    fun destroy() {
        if (!alive) return
        alive = false
        wlr_backend_destroy(handle)
    }

    private fun checkAlive() {
        check(alive) { "WlrBackend used after destroy" }
    }

    companion object {
        fun autocreate(display: WlDisplay): WlrBackend {
            return WlrBackend(
                wlrRequire(
                    wlr_backend_autocreate(display.eventLoop, null),
                    "failed to create wlroots backend",
                ),
            )
        }
    }
}

private fun createNestedOutputForBackend(
    backend: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_backend>?,
    data: kotlinx.cinterop.COpaquePointer?,
) {
    if (backend == null) return

    when {
        wlr_backend_is_wl(backend) -> {
            val output = wlr_wl_output_create(backend) ?: return
            wlr_wl_output_set_title(output, "knwm")
            wlr_wl_output_set_app_id(output, "knwm")
        }
        wlr_backend_is_x11(backend) -> {
            val output = wlr_x11_output_create(backend) ?: return
            wlr_x11_output_set_title(output, "knwm")
        }
    }
}
