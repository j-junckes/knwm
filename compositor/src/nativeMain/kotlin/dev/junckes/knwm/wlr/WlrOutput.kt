package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wl_list_empty
import dev.junckes.knwm.bindings.wlroots.wlr_output_commit_state
import dev.junckes.knwm.bindings.wlroots.wlr_output_event_request_state
import dev.junckes.knwm.bindings.wlroots.wlr_output_init_render
import dev.junckes.knwm.bindings.wlroots.wlr_output_preferred_mode
import dev.junckes.knwm.bindings.wlroots.wlr_output_schedule_frame
import dev.junckes.knwm.bindings.wlroots.wlr_output_state
import dev.junckes.knwm.bindings.wlroots.wlr_output_state_finish
import dev.junckes.knwm.bindings.wlroots.wlr_output_state_init
import dev.junckes.knwm.bindings.wlroots.wlr_output_state_set_enabled
import dev.junckes.knwm.bindings.wlroots.wlr_output_state_set_mode
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrOutput(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_output>,
) {
    fun initRender(
        allocator: WlrAllocator,
        renderer: WlrRenderer,
    ): Boolean {
        return wlr_output_init_render(handle, allocator.handle, renderer.handle)
    }

    fun enablePreferredModeIfAny(): Boolean = memScoped {
        val modes = handle.pointed.modes.ptr
        val state = alloc<wlr_output_state>()

        wlr_output_state_init(state.ptr)

        try {
            if (wl_list_empty(modes) == 0) {
                val mode = wlr_output_preferred_mode(handle)
                    ?: return@memScoped false

                wlr_output_state_set_mode(state.ptr, mode)
            }

            wlr_output_state_set_enabled(state.ptr, true)
            wlr_output_commit_state(handle, state.ptr)
        } finally {
            wlr_output_state_finish(state.ptr)
        }
    }

    fun scheduleFrame() {
        wlr_output_schedule_frame(handle)
    }

    fun commitRequestedState(event: WlrOutputRequestStateEvent): Boolean {
        return wlr_output_commit_state(handle, event.state)
    }

    fun listenFrame(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.frame.ptr,
        ) {
            callback()
        }
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }

    fun listenRequestState(callback: (WlrOutputRequestStateEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.request_state.ptr,
        ) { data ->
            val event = data
                ?.reinterpret<wlr_output_event_request_state>()
                ?: return@add

            callback(WlrOutputRequestStateEvent(event))
        }
    }
}

class WlrOutputRequestStateEvent(
    private val handle: CPointer<wlr_output_event_request_state>,
) {
    internal val state
        get() = handle.pointed.state
}
