package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_manager_v1_create
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_manager_v1_set_icon_event
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_manager_v1_set_sizes
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_v1_ref
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_v1_unref
import dev.junckes.knwm.bindings.wlroots.knwm_xdg_toplevel_icon_first_buffer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value

class WlrXdgToplevelIconManager private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_manager_v1>,
) {
    fun setSize(size: Int) = memScoped {
        val value = alloc<IntVar>()
        value.value = size
        wlr_xdg_toplevel_icon_manager_v1_set_sizes(handle, value.ptr, 1u)
    }

    fun listenSetIcon(callback: (WlrXdgToplevelIconEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.set_icon.ptr,
        ) { data ->
            val event = data
                ?.reinterpret<wlr_xdg_toplevel_icon_manager_v1_set_icon_event>()
                ?: return@add

            callback(WlrXdgToplevelIconEvent(event))
        }
    }

    companion object {
        fun create(display: WlDisplay): WlrXdgToplevelIconManager {
            return WlrXdgToplevelIconManager(
                wlrRequire(
                    wlr_xdg_toplevel_icon_manager_v1_create(display.handle, XDG_TOPLEVEL_ICON_VERSION),
                    "failed to create xdg toplevel icon manager",
                ),
            )
        }
    }
}

class WlrXdgToplevelIconEvent(
    private val handle: CPointer<wlr_xdg_toplevel_icon_manager_v1_set_icon_event>,
) {
    val toplevel: WlrXdgToplevel
        get() = WlrXdgToplevel(
            wlrRequire(
                handle.pointed.toplevel,
                "xdg toplevel icon event missing toplevel",
            ),
        )

    val icon: WlrXdgToplevelIcon?
        get() {
            val icon = handle.pointed.icon ?: return null
            return WlrXdgToplevelIcon(
                wlrRequire(
                    wlr_xdg_toplevel_icon_v1_ref(icon),
                    "failed to reference xdg toplevel icon",
                ),
            )
        }
}

class WlrXdgToplevelIcon(
    private val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_icon_v1>,
) {
    val buffer: WlrBuffer?
        get() {
            val buffer = knwm_xdg_toplevel_icon_first_buffer(handle) ?: return null
            return WlrBuffer(buffer)
        }

    fun destroy() {
        wlr_xdg_toplevel_icon_v1_unref(handle)
    }
}

private const val XDG_TOPLEVEL_ICON_VERSION: UInt = 1u
