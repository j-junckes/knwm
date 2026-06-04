package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_set_activated
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_set_resizing
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_set_size
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_resize_event
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel_send_close
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.rawValue
import kotlinx.cinterop.toKString

class WlrXdgToplevel(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_toplevel>,
) {
    val pointerId: Long
        get() = handle.rawValue.toLong()

    val surface: WlrXdgSurface
        get() = WlrXdgSurface(
            wlrRequire(
                handle.pointed.base,
                "xdg toplevel missing base surface",
            ),
        )

    val width: Int
        get() = handle.pointed.current.width

    val height: Int
        get() = handle.pointed.current.height

    val minWidth: Int
        get() = handle.pointed.current.min_width

    val minHeight: Int
        get() = handle.pointed.current.min_height

    val title: String
        get() = handle.pointed.title?.toKString() ?: ""

    val appId: String
        get() = handle.pointed.app_id?.toKString() ?: ""

    val initialized: Boolean
        get() = surface.initialized

    fun configureInitial() {
        wlr_xdg_toplevel_set_size(handle, 0, 0)
    }

    val configureSerial: UInt
        get() = surface.configureSerial

    fun setSize(width: Int, height: Int): UInt {
        return wlr_xdg_toplevel_set_size(handle, width, height)
    }

    fun setActivated(activated: Boolean) {
        wlr_xdg_toplevel_set_activated(handle, activated)
    }

    fun setResizing(resizing: Boolean) {
        wlr_xdg_toplevel_set_resizing(handle, resizing)
    }

    fun close() {
        wlr_xdg_toplevel_send_close(handle)
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }

    fun listenRequestMove(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.request_move.ptr,
        ) {
            callback()
        }
    }

    fun listenRequestResize(callback: (WlrXdgToplevelResizeEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.request_resize.ptr,
        ) { data ->
            val event = data
                ?.reinterpret<wlr_xdg_toplevel_resize_event>()
                ?: return@add

            callback(WlrXdgToplevelResizeEvent(event))
        }
    }

    fun listenSetTitle(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.set_title.ptr,
        ) {
            callback()
        }
    }

    fun listenSetAppId(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.set_app_id.ptr,
        ) {
            callback()
        }
    }
}

class WlrXdgToplevelResizeEvent(
    internal val handle: CPointer<wlr_xdg_toplevel_resize_event>,
) {
    val edges: UInt
        get() = handle.pointed.edges
}
