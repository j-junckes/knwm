package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_surface_get_root_surface
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr

class WlrSurface(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_surface>,
) {
    val width: Int
        get() = handle.pointed.current.width

    val height: Int
        get() = handle.pointed.current.height

    val root: WlrSurface
        get() = WlrSurface(
            wlrRequire(
                wlr_surface_get_root_surface(handle),
                "surface missing root surface",
            ),
        )

    fun listenMap(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.map.ptr,
        ) {
            callback()
        }
    }

    fun listenUnmap(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.unmap.ptr,
        ) {
            callback()
        }
    }

    fun listenCommit(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.commit.ptr,
        ) {
            callback()
        }
    }
}
