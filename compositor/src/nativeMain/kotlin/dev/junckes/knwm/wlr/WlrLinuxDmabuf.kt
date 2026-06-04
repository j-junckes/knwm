package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_linux_dmabuf_v1_create_with_renderer
import kotlinx.cinterop.CPointer

class WlrLinuxDmabuf(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_linux_dmabuf_v1>,
) {
    companion object {
        fun createWithRenderer(
            display: WlDisplay,
            renderer: WlrRenderer,
            version: UInt,
        ): WlrLinuxDmabuf {
            return WlrLinuxDmabuf(
                wlrRequire(
                    wlr_linux_dmabuf_v1_create_with_renderer(
                        display.handle,
                        version,
                        renderer.handle,
                    ),
                    "failed to create linux-dmabuf-v1",
                ),
            )
        }
    }
}
