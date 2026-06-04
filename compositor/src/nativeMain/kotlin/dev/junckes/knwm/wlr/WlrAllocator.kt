package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_allocator_autocreate
import kotlinx.cinterop.CPointer

class WlrAllocator private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_allocator>,
) {
    companion object {
        fun autocreate(
            backend: WlrBackend,
            renderer: WlrRenderer,
        ): WlrAllocator {
            return WlrAllocator(
                wlrRequire(
                    wlr_allocator_autocreate(backend.handle, renderer.handle),
                    "failed to create wlroots allocator",
                ),
            )
        }
    }
}