package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_cursor_attach_input_device
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_attach_output_layout
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_create
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_destroy
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_move
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_set_xcursor
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_warp
import dev.junckes.knwm.bindings.wlroots.wlr_cursor_warp_absolute
import dev.junckes.knwm.bindings.wlroots.wlr_pointer_axis_event
import dev.junckes.knwm.bindings.wlroots.wlr_pointer_button_event
import dev.junckes.knwm.bindings.wlroots.wlr_pointer_motion_absolute_event
import dev.junckes.knwm.bindings.wlroots.wlr_pointer_motion_event
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrCursor private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_cursor>,
) {
    val x: Double
        get() = handle.pointed.x

    val y: Double
        get() = handle.pointed.y

    fun attachOutputLayout(layout: WlrOutputLayout) {
        wlr_cursor_attach_output_layout(handle, layout.handle)
    }

    fun attachInputDevice(inputDevice: WlrInputDevice) {
        wlr_cursor_attach_input_device(handle, inputDevice.handle)
    }

    fun warp(x: Double, y: Double) {
        wlr_cursor_warp(handle, null, x, y)
    }

    fun move(event: WlrPointerMotionEvent) {
        wlr_cursor_move(handle, event.pointer.handle, event.deltaX, event.deltaY)
    }

    fun warpAbsolute(event: WlrPointerMotionAbsoluteEvent) {
        wlr_cursor_warp_absolute(handle, event.pointer.handle, event.x, event.y)
    }

    fun setXCursor(manager: WlrXCursorManager, name: String) {
        wlr_cursor_set_xcursor(handle, manager.handle, name)
    }

    fun listenMotion(callback: (WlrPointerMotionEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.motion.ptr,
        ) { data ->
            val event = data?.reinterpret<wlr_pointer_motion_event>() ?: return@add
            callback(WlrPointerMotionEvent(event))
        }
    }

    fun listenMotionAbsolute(callback: (WlrPointerMotionAbsoluteEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.motion_absolute.ptr,
        ) { data ->
            val event = data?.reinterpret<wlr_pointer_motion_absolute_event>() ?: return@add
            callback(WlrPointerMotionAbsoluteEvent(event))
        }
    }

    fun listenButton(callback: (WlrPointerButtonEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.button.ptr,
        ) { data ->
            val event = data?.reinterpret<wlr_pointer_button_event>() ?: return@add
            callback(WlrPointerButtonEvent(event))
        }
    }

    fun listenAxis(callback: (WlrPointerAxisEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.axis.ptr,
        ) { data ->
            val event = data?.reinterpret<wlr_pointer_axis_event>() ?: return@add
            callback(WlrPointerAxisEvent(event))
        }
    }

    fun listenFrame(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.frame.ptr,
        ) {
            callback()
        }
    }

    fun destroy() {
        wlr_cursor_destroy(handle)
    }

    companion object {
        fun create(layout: WlrOutputLayout): WlrCursor {
            val cursor = WlrCursor(
                wlrRequire(
                    wlr_cursor_create(),
                    "failed to create cursor",
                ),
            )
            cursor.attachOutputLayout(layout)
            return cursor
        }
    }
}

class WlrPointer(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_input_device>,
)

class WlrPointerMotionEvent(
    internal val handle: CPointer<wlr_pointer_motion_event>,
) {
    val pointer: WlrPointer
        get() = WlrPointer(
            wlrRequire(
                handle.pointed.pointer,
                "pointer motion event missing pointer",
            ).pointed.base.ptr,
        )

    val timeMsec: UInt
        get() = handle.pointed.time_msec

    val deltaX: Double
        get() = handle.pointed.delta_x

    val deltaY: Double
        get() = handle.pointed.delta_y
}

class WlrPointerMotionAbsoluteEvent(
    internal val handle: CPointer<wlr_pointer_motion_absolute_event>,
) {
    val pointer: WlrPointer
        get() = WlrPointer(
            wlrRequire(
                handle.pointed.pointer,
                "absolute pointer motion event missing pointer",
            ).pointed.base.ptr,
        )

    val timeMsec: UInt
        get() = handle.pointed.time_msec

    val x: Double
        get() = handle.pointed.x

    val y: Double
        get() = handle.pointed.y
}

class WlrPointerButtonEvent(
    internal val handle: CPointer<wlr_pointer_button_event>,
) {
    val timeMsec: UInt
        get() = handle.pointed.time_msec

    val button: UInt
        get() = handle.pointed.button

    val state: UInt
        get() = handle.pointed.state
}

class WlrPointerAxisEvent(
    internal val handle: CPointer<wlr_pointer_axis_event>,
) {
    val timeMsec: UInt
        get() = handle.pointed.time_msec

    val orientation: UInt
        get() = handle.pointed.orientation

    val delta: Double
        get() = handle.pointed.delta

    val deltaDiscrete: Int
        get() = handle.pointed.delta_discrete

    val source: UInt
        get() = handle.pointed.source

    val relativeDirection: UInt
        get() = handle.pointed.relative_direction
}
