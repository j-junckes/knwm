package dev.junckes.knwm.wlr

import cnames.structs.wl_event_loop
import cnames.structs.knwm_fd_event_source
import dev.junckes.knwm.bindings.wlroots.knwm_event_loop_add_fd
import dev.junckes.knwm.bindings.wlroots.knwm_fd_event_source_destroy
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.staticCFunction

internal class WlFdEventSource private constructor(
    private val handle: CPointer<knwm_fd_event_source>,
    private val callbackRef: StableRef<(Int, UInt) -> Unit>,
) {
    fun destroy() {
        knwm_fd_event_source_destroy(handle)
        callbackRef.dispose()
    }

    companion object {
        fun add(
            loop: CPointer<wl_event_loop>,
            fd: Int,
            mask: UInt,
            callback: (Int, UInt) -> Unit,
        ): WlFdEventSource? {
            val callbackRef = StableRef.create(callback)
            val source = knwm_event_loop_add_fd(
                loop,
                fd,
                mask,
                callbackRef.asCPointer(),
                staticCFunction { eventFd, eventMask, userdata ->
                    userdata
                        ?.asStableRef<(Int, UInt) -> Unit>()
                        ?.get()
                        ?.invoke(eventFd, eventMask)
                },
            )
            if (source == null) {
                callbackRef.dispose()
                return null
            }

            return WlFdEventSource(source, callbackRef)
        }
    }
}
