package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.knwm_keyboard_set_default_keymap
import dev.junckes.knwm.bindings.wlroots.WLR_MODIFIER_ALT
import dev.junckes.knwm.bindings.wlroots.wlr_keyboard_from_input_device
import dev.junckes.knwm.bindings.wlroots.wlr_keyboard_get_modifiers
import dev.junckes.knwm.bindings.wlroots.wlr_keyboard_key_event
import dev.junckes.knwm.bindings.wlroots.wlr_keyboard_set_repeat_info
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret

class WlrKeyboard private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_keyboard>,
) {
    fun installDefaultKeymap(): Boolean {
        return knwm_keyboard_set_default_keymap(handle) != 0
    }

    fun setRepeatInfo(rateHz: Int, delayMs: Int) {
        wlr_keyboard_set_repeat_info(handle, rateHz, delayMs)
    }

    val hasAltModifier: Boolean
        get() = (wlr_keyboard_get_modifiers(handle) and WLR_MODIFIER_ALT) != 0u

    val modifiers: UInt
        get() = wlr_keyboard_get_modifiers(handle)

    fun listenKey(callback: (WlrKeyboardKeyEvent) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.key.ptr,
        ) { data ->
            val event = data
                ?.reinterpret<wlr_keyboard_key_event>()
                ?: return@add

            callback(WlrKeyboardKeyEvent(event))
        }
    }

    fun listenModifiers(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.modifiers.ptr,
        ) {
            callback()
        }
    }

    companion object {
        fun fromInputDevice(inputDevice: WlrInputDevice): WlrKeyboard {
            return WlrKeyboard(
                wlrRequire(
                    wlr_keyboard_from_input_device(inputDevice.handle),
                    "failed to get keyboard from input device",
                ),
            )
        }
    }
}

class WlrKeyboardKeyEvent(
    internal val handle: CPointer<wlr_keyboard_key_event>,
) {
    val timeMsec: UInt
        get() = handle.pointed.time_msec

    val keycode: UInt
        get() = handle.pointed.keycode

    val state: UInt
        get() = handle.pointed.state
}
