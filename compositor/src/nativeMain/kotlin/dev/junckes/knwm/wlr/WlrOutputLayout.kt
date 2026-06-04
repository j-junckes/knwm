package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_box
import dev.junckes.knwm.bindings.wlroots.wlr_output_layout_add_auto
import dev.junckes.knwm.bindings.wlroots.wlr_output_layout_create
import dev.junckes.knwm.bindings.wlroots.wlr_output_layout_get_box
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr

class WlrOutputLayout private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_output_layout>,
) {
    fun addAuto(output: WlrOutput) {
        wlr_output_layout_add_auto(handle, output.handle)
    }

    fun getBox(output: WlrOutput): WlrBox = memScoped {
        val box = alloc<wlr_box>()
        wlr_output_layout_get_box(handle, output.handle, box.ptr)
        WlrBox(
            x = box.x,
            y = box.y,
            width = box.width,
            height = box.height,
        )
    }

    companion object {
        fun create(display: WlDisplay): WlrOutputLayout {
            return WlrOutputLayout(
                wlrRequire(
                    wlr_output_layout_create(display.handle),
                    "failed to create output layout",
                ),
            )
        }
    }
}

data class WlrBox(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)
