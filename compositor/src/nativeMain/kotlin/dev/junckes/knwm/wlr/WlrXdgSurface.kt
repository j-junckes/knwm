package dev.junckes.knwm.wlr

import dev.junckes.knwm.core.Rect
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_surface_schedule_configure
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_popup
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrXdgSurface(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_surface>,
) {
    val initialCommit: Boolean
        get() = handle.pointed.initial_commit

    val initialized: Boolean
        get() = handle.pointed.initialized

    val configureSerial: UInt
        get() = handle.pointed.current.configure_serial

    internal val geometry: Rect
        get() = Rect(
            x = handle.pointed.current.geometry.x,
            y = handle.pointed.current.geometry.y,
            width = handle.pointed.current.geometry.width,
            height = handle.pointed.current.geometry.height,
        )

    val surface: WlrSurface
        get() = WlrSurface(
            wlrRequire(
                handle.pointed.surface,
                "xdg surface missing base wl surface",
            ),
        )

    fun scheduleConfigure(): UInt {
        return wlr_xdg_surface_schedule_configure(handle)
    }

    fun listenNewPopup(callback: (WlrXdgPopup) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.new_popup.ptr,
        ) { data ->
            val popup = data
                ?.reinterpret<wlr_xdg_popup>()
                ?: return@add

            callback(WlrXdgPopup(popup))
        }
    }
}
