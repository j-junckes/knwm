package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.knwm_listener_add
import dev.junckes.knwm.bindings.wlroots.knwm_listener_create
import dev.junckes.knwm.bindings.wlroots.knwm_listener_destroy
import dev.junckes.knwm.bindings.wlroots.knwm_listener_remove
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.staticCFunction

class WlrListener private constructor(
    private val stableRef: StableRef<(COpaquePointer?) -> Unit>,
    private val handle: CPointer<dev.junckes.knwm.bindings.wlroots.knwm_listener>,
) {
    fun remove() {
        knwm_listener_remove(handle)
    }

    fun destroy() {
        stableRef.dispose()
        knwm_listener_destroy(handle)
    }

    companion object {
        fun add(
            signal: CPointer<dev.junckes.knwm.bindings.wlroots.wl_signal>,
            callback: (COpaquePointer?) -> Unit,
        ): WlrListener {
            val stableRef = StableRef.create(callback)

            val handle = wlrRequire(
                knwm_listener_create(
                    stableRef.asCPointer(),
                    staticCFunction { _, data, userdata ->
                        userdata
                            ?.asStableRef<(COpaquePointer?) -> Unit>()
                            ?.get()
                            ?.invoke(data)
                    },
                ),
                "failed to create wlroots listener",
            )

            knwm_listener_add(signal, handle)

            return WlrListener(stableRef, handle)
        }
    }
}
