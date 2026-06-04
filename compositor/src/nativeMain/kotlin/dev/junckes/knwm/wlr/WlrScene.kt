package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.knwm_scene_surface_at
import dev.junckes.knwm.bindings.wlroots.knwm_scene_surface_at_result
import dev.junckes.knwm.bindings.wlroots.wlr_scene_attach_output_layout
import dev.junckes.knwm.bindings.wlroots.wlr_scene_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_output_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_set_linux_dmabuf_v1
import dev.junckes.knwm.bindings.wlroots.wlr_scene_tree_create
import dev.junckes.knwm.bindings.wlroots.wlr_scene_xdg_surface_create
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr

class WlrScene private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene>,
) {
    fun attachOutputLayout(layout: WlrOutputLayout) {
        wlr_scene_attach_output_layout(handle, layout.handle)
    }

    fun setLinuxDmabuf(linuxDmabuf: WlrLinuxDmabuf) {
        wlr_scene_set_linux_dmabuf_v1(handle, linuxDmabuf.handle)
    }

    fun createTree(): WlrSceneTree {
        return WlrSceneTree(
            wlrRequire(
                wlr_scene_tree_create(handle.pointed.tree.ptr),
                "failed to create scene tree",
            ),
        )
    }

    fun createOutput(output: WlrOutput): WlrSceneOutput {
        return WlrSceneOutput(
            wlrRequire(
                wlr_scene_output_create(handle, output.handle),
                "failed to create scene output",
            ),
        )
    }

    fun createXdgSurface(surface: WlrXdgSurface): WlrSceneTree {
        return WlrSceneTree(
            wlrRequire(
                wlr_scene_xdg_surface_create(handle.pointed.tree.ptr, surface.handle),
                "failed to create xdg surface scene node",
            ),
        )
    }

    fun surfaceAt(lx: Double, ly: Double): WlrSceneSurfaceAt? = memScoped {
        val result = alloc<knwm_scene_surface_at_result>()
        if (knwm_scene_surface_at(handle, lx, ly, result.ptr) == 0) {
            return@memScoped null
        }

        WlrSceneSurfaceAt(
            surface = WlrSurface(
                wlrRequire(
                    result.surface,
                    "scene hit-test result missing surface",
                ),
            ),
            sx = result.sx,
            sy = result.sy,
        )
    }

    companion object {
        fun create(): WlrScene {
            return WlrScene(
                wlrRequire(
                    wlr_scene_create(),
                    "failed to create scene graph",
                ),
            )
        }
    }
}

data class WlrSceneSurfaceAt(
    val surface: WlrSurface,
    val sx: Double,
    val sy: Double,
)
