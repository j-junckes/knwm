package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.WL_SEAT_CAPABILITY_KEYBOARD
import dev.junckes.knwm.bindings.wlroots.WL_SEAT_CAPABILITY_POINTER
import dev.junckes.knwm.bindings.wlroots.wlr_seat_create
import dev.junckes.knwm.bindings.wlroots.wlr_seat_destroy
import dev.junckes.knwm.bindings.wlroots.wlr_seat_keyboard_notify_clear_focus
import dev.junckes.knwm.bindings.wlroots.wlr_seat_keyboard_notify_enter
import dev.junckes.knwm.bindings.wlroots.wlr_seat_keyboard_notify_key
import dev.junckes.knwm.bindings.wlroots.wlr_seat_keyboard_notify_modifiers
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_axis
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_button
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_clear_focus
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_enter
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_frame
import dev.junckes.knwm.bindings.wlroots.wlr_seat_pointer_notify_motion
import dev.junckes.knwm.bindings.wlroots.wlr_seat_set_capabilities
import dev.junckes.knwm.bindings.wlroots.wlr_seat_set_keyboard
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr

class WlrSeat private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_seat>,
) {
    private var alive: Boolean = true

    fun setCapabilities(
        keyboard: Boolean,
        pointer: Boolean,
    ) {
        checkAlive()
        var capabilities = 0u
        if (keyboard) capabilities = capabilities or WL_SEAT_CAPABILITY_KEYBOARD
        if (pointer) capabilities = capabilities or WL_SEAT_CAPABILITY_POINTER
        wlr_seat_set_capabilities(handle, capabilities)
    }

    fun setKeyboard(keyboard: WlrKeyboard) {
        checkAlive()
        wlr_seat_set_keyboard(handle, keyboard.handle)
    }

    fun notifyKey(event: WlrKeyboardKeyEvent) {
        checkAlive()
        wlr_seat_keyboard_notify_key(
            handle,
            event.timeMsec,
            event.keycode,
            event.state,
        )
    }

    fun notifyModifiers(keyboard: WlrKeyboard) {
        checkAlive()
        wlr_seat_keyboard_notify_modifiers(
            handle,
            keyboard.handle.pointed.modifiers.ptr,
        )
    }

    fun focusKeyboard(surface: WlrSurface, keyboard: WlrKeyboard?) {
        checkAlive()

        if (keyboard == null) {
            wlr_seat_keyboard_notify_enter(handle, surface.handle, null, 0u, null)
            return
        }

        wlr_seat_keyboard_notify_enter(
            handle,
            surface.handle,
            keyboard.handle.pointed.keycodes,
            keyboard.handle.pointed.num_keycodes,
            keyboard.handle.pointed.modifiers.ptr,
        )
    }

    fun clearKeyboardFocus() {
        checkAlive()
        wlr_seat_keyboard_notify_clear_focus(handle)
    }

    fun pointerEnter(surface: WlrSurface, sx: Double, sy: Double) {
        checkAlive()
        wlr_seat_pointer_notify_enter(handle, surface.handle, sx, sy)
    }

    fun pointerClearFocus() {
        checkAlive()
        wlr_seat_pointer_notify_clear_focus(handle)
    }

    fun pointerMotion(timeMsec: UInt, sx: Double, sy: Double) {
        checkAlive()
        wlr_seat_pointer_notify_motion(handle, timeMsec, sx, sy)
    }

    fun pointerButton(event: WlrPointerButtonEvent): UInt {
        checkAlive()
        return wlr_seat_pointer_notify_button(
            handle,
            event.timeMsec,
            event.button,
            event.state,
        )
    }

    fun pointerAxis(event: WlrPointerAxisEvent) {
        checkAlive()
        wlr_seat_pointer_notify_axis(
            handle,
            event.timeMsec,
            event.orientation,
            event.delta,
            event.deltaDiscrete,
            event.source,
            event.relativeDirection,
        )
    }

    fun pointerFrame() {
        checkAlive()
        wlr_seat_pointer_notify_frame(handle)
    }

    fun destroy() {
        if (!alive) return
        alive = false
        wlr_seat_destroy(handle)
    }

    private fun checkAlive() {
        check(alive) { "WlrSeat used after destroy" }
    }

    companion object {
        fun create(display: WlDisplay): WlrSeat {
            return WlrSeat(
                wlrRequire(
                    wlr_seat_create(display.handle, "seat0"),
                    "failed to create wlroots seat",
                ),
            )
        }
    }
}
