package dev.junckes.knwm.wlr

import cnames.structs.wl_display
import cnames.structs.wl_event_loop
import dev.junckes.knwm.bindings.wlroots.wl_display_add_socket_auto
import dev.junckes.knwm.bindings.wlroots.wl_display_create
import dev.junckes.knwm.bindings.wlroots.wl_display_destroy
import dev.junckes.knwm.bindings.wlroots.wl_display_destroy_clients
import dev.junckes.knwm.bindings.wlroots.wl_display_get_event_loop
import dev.junckes.knwm.bindings.wlroots.wl_display_run
import dev.junckes.knwm.bindings.wlroots.wl_display_terminate
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.toKString

class WlDisplay private constructor(
    internal val handle: CPointer<wl_display>,
) {
    var alive: Boolean = true
        private set

    val eventLoop: CPointer<wl_event_loop>
        get() {
            checkAlive()
            return wlrRequire(
                wl_display_get_event_loop(handle),
                "failed to get Wayland event loop",
            )
        }

    fun addSocketAuto(): String {
        checkAlive()

        val socket = wlrRequire(
            wl_display_add_socket_auto(handle),
            "failed to add Wayland socket",
        )

        return socket.toKString()
    }

    fun run() {
        checkAlive()
        wl_display_run(handle)
    }

    fun terminate() {
        if (!alive) return
        wl_display_terminate(handle)
    }

    fun destroyClients() {
        if (!alive) return
        wl_display_destroy_clients(handle)
    }

    fun destroy() {
        if (!alive) return
        alive = false
        wl_display_destroy(handle)
    }

    private fun checkAlive() {
        check(alive) { "WlDisplay used after destroy" }
    }

    companion object {
        fun create(): WlDisplay {
            return WlDisplay(
                wlrRequire(
                    wl_display_create(),
                    "failed to create Wayland display",
                ),
            )
        }
    }
}
