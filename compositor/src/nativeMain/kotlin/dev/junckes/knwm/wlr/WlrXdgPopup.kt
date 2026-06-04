package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_box
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_popup_get_toplevel_coords
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_popup_unconstrain_from_box
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr

class WlrXdgPopup(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_xdg_popup>,
) {
    val base: WlrXdgSurface
        get() = WlrXdgSurface(
            wlrRequire(
                handle.pointed.base,
                "xdg popup missing base surface",
            ),
        )

    val geometryPosition: WlrPoint
        get() = WlrPoint(
            x = handle.pointed.current.geometry.x,
            y = handle.pointed.current.geometry.y,
        )

    fun toplevelPosition(): WlrPoint = memScoped {
        val x = allocArray<IntVar>(1)
        val y = allocArray<IntVar>(1)
        wlr_xdg_popup_get_toplevel_coords(handle, 0, 0, x, y)
        WlrPoint(
            x = x[0],
            y = y[0],
        )
    }

    fun unconstrainFromBox(box: WlrBox) = memScoped {
        val wlrBox = alloc<wlr_box>()
        wlrBox.x = box.x
        wlrBox.y = box.y
        wlrBox.width = box.width
        wlrBox.height = box.height
        wlr_xdg_popup_unconstrain_from_box(handle, wlrBox.ptr)
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }

    fun listenReposition(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.reposition.ptr,
        ) {
            callback()
        }
    }
}

data class WlrPoint(
    val x: Int,
    val y: Int,
)
