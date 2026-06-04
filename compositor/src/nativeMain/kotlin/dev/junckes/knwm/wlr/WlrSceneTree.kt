package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_box
import dev.junckes.knwm.bindings.wlroots.wlr_scene_node_destroy
import dev.junckes.knwm.bindings.wlroots.wlr_scene_node_coords
import dev.junckes.knwm.bindings.wlroots.wlr_scene_node_raise_to_top
import dev.junckes.knwm.bindings.wlroots.wlr_scene_node_set_enabled
import dev.junckes.knwm.bindings.wlroots.wlr_scene_node_set_position
import dev.junckes.knwm.bindings.wlroots.wlr_scene_buffer_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_buffer_set_buffer
import dev.junckes.knwm.bindings.wlroots.wlr_scene_buffer_set_dest_size
import dev.junckes.knwm.bindings.wlroots.wlr_scene_layer_surface_v1_configure
import dev.junckes.knwm.bindings.wlroots.wlr_scene_layer_surface_v1_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_rect_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_rect_set_color
import dev.junckes.knwm.bindings.wlroots.wlr_scene_rect_set_size
import dev.junckes.knwm.bindings.wlroots.wlr_scene_subsurface_tree_set_clip
import dev.junckes.knwm.bindings.wlroots.wlr_scene_tree_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_xdg_surface_create
import dev.junckes.knwm.core.Rect
import dev.junckes.knwm.core.Point
import kotlinx.cinterop.CArrayPointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set

class WlrSceneTree(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene_tree>,
) {
    private var alive: Boolean = true

    fun setEnabled(enabled: Boolean) {
        if (!alive) return
        wlr_scene_node_set_enabled(handle.pointed.node.ptr, enabled)
    }

    fun setPosition(x: Int, y: Int) {
        if (!alive) return
        wlr_scene_node_set_position(handle.pointed.node.ptr, x, y)
    }

    fun raiseToTop() {
        if (!alive) return
        wlr_scene_node_raise_to_top(handle.pointed.node.ptr)
    }

    internal fun layoutPosition(): Point? = memScoped {
        if (!alive) return@memScoped null
        val x = allocArray<IntVar>(1)
        val y = allocArray<IntVar>(1)
        if (!wlr_scene_node_coords(handle.pointed.node.ptr, x, y)) return@memScoped null
        Point(
            x = x[0],
            y = y[0],
        )
    }

    fun setSubsurfaceTreeClip(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) = memScoped {
        if (!alive) return@memScoped
        val box = alloc<wlr_box>()
        box.x = x
        box.y = y
        box.width = width
        box.height = height
        wlr_scene_subsurface_tree_set_clip(handle.pointed.node.ptr, box.ptr)
    }

    fun clearSubsurfaceTreeClip() {
        if (!alive) return
        wlr_scene_subsurface_tree_set_clip(handle.pointed.node.ptr, null)
    }

    fun createTree(): WlrSceneTree {
        return WlrSceneTree(
            wlrRequire(
                wlr_scene_tree_create(handle),
                "failed to create scene tree",
            ),
        )
    }

    fun createXdgSurface(surface: WlrXdgSurface): WlrSceneTree {
        return WlrSceneTree(
            wlrRequire(
                wlr_scene_xdg_surface_create(handle, surface.handle),
                "failed to create xdg surface scene node",
            ),
        )
    }

    fun createLayerSurface(surface: WlrLayerSurface): WlrSceneLayerSurface {
        return WlrSceneLayerSurface(
            wlrRequire(
                wlr_scene_layer_surface_v1_create(handle, surface.handle),
                "failed to create layer surface scene node",
            ),
        )
    }

    fun createRect(width: Int, height: Int, color: WlrColor): WlrSceneRect = memScoped {
        val colorPtr = allocArray<FloatVar>(4)
        color.writeTo(colorPtr)

        WlrSceneRect(
            wlrRequire(
                wlr_scene_rect_create(handle, width, height, colorPtr),
                "failed to create scene rect",
            ),
        )
    }

    fun createBuffer(buffer: WlrBuffer?): WlrSceneBuffer {
        return WlrSceneBuffer(
            wlrRequire(
                wlr_scene_buffer_create(handle, buffer?.handle),
                "failed to create scene buffer",
            ),
        )
    }

    fun destroy() {
        if (!alive) return
        alive = false
        wlr_scene_node_destroy(handle.pointed.node.ptr)
    }
}

class WlrSceneLayerSurface(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene_layer_surface_v1>,
) {
    val tree: WlrSceneTree
        get() = WlrSceneTree(
            wlrRequire(
                handle.pointed.tree,
                "layer surface scene node missing tree",
            ),
        )

    fun setEnabled(enabled: Boolean) {
        tree.setEnabled(enabled)
    }

    internal fun configure(fullArea: Rect, usableArea: Rect): Rect = memScoped {
        val fullBox = alloc<wlr_box>()
        fullBox.x = fullArea.x
        fullBox.y = fullArea.y
        fullBox.width = fullArea.width
        fullBox.height = fullArea.height

        val usableBox = alloc<wlr_box>()
        usableBox.x = usableArea.x
        usableBox.y = usableArea.y
        usableBox.width = usableArea.width
        usableBox.height = usableArea.height

        wlr_scene_layer_surface_v1_configure(handle, fullBox.ptr, usableBox.ptr)

        Rect(
            x = usableBox.x,
            y = usableBox.y,
            width = usableBox.width,
            height = usableBox.height,
        )
    }
}

class WlrSceneRect(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene_rect>,
) {
    fun setPosition(x: Int, y: Int) {
        wlr_scene_node_set_position(handle.pointed.node.ptr, x, y)
    }

    fun setSize(width: Int, height: Int) {
        wlr_scene_rect_set_size(handle, width, height)
    }

    fun setColor(color: WlrColor) = memScoped {
        val colorPtr = allocArray<FloatVar>(4)
        color.writeTo(colorPtr)
        wlr_scene_rect_set_color(handle, colorPtr)
    }
}

class WlrSceneBuffer(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene_buffer>,
) {
    fun setPosition(x: Int, y: Int) {
        wlr_scene_node_set_position(handle.pointed.node.ptr, x, y)
    }

    fun setBuffer(buffer: WlrBuffer?) {
        if (buffer != null) {
            wlr_scene_buffer_set_buffer(handle, null)
        }
        wlr_scene_buffer_set_buffer(handle, buffer?.handle)
    }

    fun setDestSize(width: Int, height: Int) {
        wlr_scene_buffer_set_dest_size(handle, width, height)
    }

    fun setEnabled(enabled: Boolean) {
        wlr_scene_node_set_enabled(handle.pointed.node.ptr, enabled)
    }
}

class WlrBuffer(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_buffer>,
)

data class WlrColor(
    val red: Float,
    val green: Float,
    val blue: Float,
    val alpha: Float,
) {
    fun writeTo(color: CArrayPointer<FloatVar>) {
        color.set(0, red * alpha)
        color.set(1, green * alpha)
        color.set(2, blue * alpha)
        color.set(3, alpha)
    }
}
