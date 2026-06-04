package dev.junckes.knwm.wlr

import cnames.structs.knwm_titlebar_buffer
import dev.junckes.knwm.bindings.wlroots.knwm_titlebar_buffer_create
import dev.junckes.knwm.bindings.wlroots.knwm_titlebar_buffer_destroy
import dev.junckes.knwm.bindings.wlroots.knwm_titlebar_buffer_get
import dev.junckes.knwm.bindings.wlroots.knwm_titlebar_buffer_update
import kotlinx.cinterop.CPointer

class WlrTitlebarBuffer private constructor(
    private val handle: CPointer<knwm_titlebar_buffer>,
) {
    val buffer: WlrBuffer
        get() = WlrBuffer(
            wlrRequire(
                knwm_titlebar_buffer_get(handle),
                "titlebar buffer missing wlr buffer",
            ),
        )

    fun update(
        width: Int,
        height: Int,
        title: String,
        appId: String,
        focused: Boolean,
    ): Boolean {
        return knwm_titlebar_buffer_update(
            handle,
            width,
            height,
            title,
            appId,
            if (focused) 1 else 0,
        ) != 0
    }

    fun destroy() {
        knwm_titlebar_buffer_destroy(handle)
    }

    companion object {
        fun create(): WlrTitlebarBuffer {
            return WlrTitlebarBuffer(
                wlrRequire(
                    knwm_titlebar_buffer_create(),
                    "failed to create titlebar buffer",
                ),
            )
        }
    }
}
