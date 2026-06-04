package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.WLR_XDG_TOPLEVEL_DECORATION_V1_MODE_SERVER_SIDE
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_decoration_manager_v1_create
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_decoration_v1_set_mode
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrXdgDecorationManager private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_decoration_manager_v1>,
) {
    fun listenNewToplevelDecoration(callback: (WlrXdgToplevelDecoration) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.new_toplevel_decoration.ptr,
        ) { data ->
            val decoration = data
                ?.reinterpret<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_decoration_v1>()
                ?: return@add

            callback(WlrXdgToplevelDecoration(decoration))
        }
    }

    companion object {
        fun create(display: WlDisplay): WlrXdgDecorationManager {
            return WlrXdgDecorationManager(
                wlrRequire(
                    wlr_xdg_decoration_manager_v1_create(display.handle),
                    "failed to create xdg decoration manager",
                ),
            )
        }
    }
}

class WlrXdgToplevelDecoration(
    private val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_decoration_v1>,
) {
    val toplevel: WlrXdgToplevel
        get() = WlrXdgToplevel(
            wlrRequire(
                handle.pointed.toplevel,
                "xdg decoration missing toplevel",
            ),
        )

    fun setServerSide() {
        wlr_xdg_toplevel_decoration_v1_set_mode(
            handle,
            WLR_XDG_TOPLEVEL_DECORATION_V1_MODE_SERVER_SIDE,
        )
    }

    fun setServerSideIfInitialized(): Boolean {
        if (!toplevel.initialized) return false

        setServerSide()
        return true
    }

    fun listenRequestMode(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.request_mode.ptr,
        ) {
            callback()
        }
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }
}
