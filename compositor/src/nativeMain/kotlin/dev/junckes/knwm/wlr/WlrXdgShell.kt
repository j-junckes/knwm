package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_xdg_shell_create
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrXdgShell private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_shell>,
) {
    fun listenNewToplevel(callback: (WlrXdgToplevel) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.new_toplevel.ptr,
        ) { data ->
            val toplevelPtr = data
                ?.reinterpret<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel>()
                ?: return@add

            callback(WlrXdgToplevel(toplevelPtr))
        }
    }

    companion object {
        fun create(display: WlDisplay): WlrXdgShell {
            return WlrXdgShell(
                wlrRequire(
                    wlr_xdg_shell_create(display.handle, 7u),
                    "failed to create xdg shell",
                ),
            )
        }
    }
}
