package dev.junckes.knwm.core

import dev.junckes.knwm.wlr.WlrCursor
import dev.junckes.knwm.wlr.WlrInputDevice
import dev.junckes.knwm.wlr.WlrKeyboard
import dev.junckes.knwm.wlr.WlrKeyboardKeyEvent
import dev.junckes.knwm.wlr.WlrListener
import dev.junckes.knwm.wlr.WlrPointerAxisEvent
import dev.junckes.knwm.wlr.WlrPointerButtonEvent
import dev.junckes.knwm.wlr.WlrSeat
import dev.junckes.knwm.wlr.WlrSurface

internal class SeatInputManager(
    private val seat: WlrSeat,
    private val cursor: WlrCursor,
) {
    private val keyboards = mutableListOf<KeyboardDevice>()
    private val pointers = mutableListOf<PointerDevice>()

    fun handleNewInput(
        inputDevice: WlrInputDevice,
        shortcutHandler: (WlrKeyboard, WlrKeyboardKeyEvent) -> Boolean,
        focusChanged: () -> Unit,
        modifierReleased: (WlrKeyboard) -> Unit,
    ) {
        when {
            inputDevice.isKeyboard -> handleNewKeyboard(
                inputDevice = inputDevice,
                shortcutHandler = shortcutHandler,
                focusChanged = focusChanged,
                modifierReleased = modifierReleased,
            )
            inputDevice.isPointer -> handleNewPointer(inputDevice)
        }
    }

    fun focusKeyboard(surface: WlrSurface) {
        seat.focusKeyboard(surface, activeKeyboard())
    }

    fun clearKeyboardFocus() {
        seat.clearKeyboardFocus()
    }

    fun pointerClearFocus() {
        seat.pointerClearFocus()
    }

    fun pointerEnter(surface: WlrSurface, sx: Double, sy: Double) {
        seat.pointerEnter(surface, sx, sy)
    }

    fun pointerMotion(timeMsec: UInt, sx: Double, sy: Double) {
        seat.pointerMotion(timeMsec, sx, sy)
    }

    fun pointerButton(event: WlrPointerButtonEvent): UInt {
        return seat.pointerButton(event)
    }

    fun pointerAxis(event: WlrPointerAxisEvent) {
        seat.pointerAxis(event)
        seat.pointerFrame()
    }

    fun pointerFrame() {
        seat.pointerFrame()
    }

    fun destroy() {
        keyboards.asReversed().forEach { keyboard ->
            keyboard.destroy()
        }
        keyboards.clear()
        pointers.asReversed().forEach { pointer ->
            pointer.destroy()
        }
        pointers.clear()
    }

    private fun handleNewKeyboard(
        inputDevice: WlrInputDevice,
        shortcutHandler: (WlrKeyboard, WlrKeyboardKeyEvent) -> Boolean,
        focusChanged: () -> Unit,
        modifierReleased: (WlrKeyboard) -> Unit,
    ) {
        val keyboard = inputDevice.asKeyboard()
        if (!keyboard.installDefaultKeymap()) {
            println("knwm: failed to install keyboard keymap")
            return
        }
        keyboard.setRepeatInfo(rateHz = 25, delayMs = 600)

        val keyboardDevice = KeyboardDevice(
            inputDevice = inputDevice,
            keyboard = keyboard,
        )

        keyboardDevice.keyListener = keyboard.listenKey { event ->
            seat.setKeyboard(keyboard)
            if (shortcutHandler(keyboard, event)) {
                return@listenKey
            }
            seat.notifyKey(event)
        }
        keyboardDevice.modifiersListener = keyboard.listenModifiers {
            seat.setKeyboard(keyboard)
            seat.notifyModifiers(keyboard)
            modifierReleased(keyboard)
        }
        keyboardDevice.destroyListener = inputDevice.listenDestroy {
            keyboardDevice.destroy()
            keyboards -= keyboardDevice
            updateSeatCapabilities()
            focusChanged()
            println("knwm: keyboard destroyed")
        }

        keyboards += keyboardDevice
        updateSeatCapabilities()
        focusChanged()
        println("knwm: keyboard ready")
    }

    private fun handleNewPointer(inputDevice: WlrInputDevice) {
        cursor.attachInputDevice(inputDevice)

        val pointerDevice = PointerDevice(inputDevice)
        pointerDevice.destroyListener = inputDevice.listenDestroy {
            pointerDevice.destroy()
            pointers -= pointerDevice
            updateSeatCapabilities()
            println("knwm: pointer destroyed")
        }

        pointers += pointerDevice
        updateSeatCapabilities()
        println("knwm: pointer ready")
    }

    private fun activeKeyboard(): WlrKeyboard? {
        return keyboards.lastOrNull()?.keyboard
    }

    private fun updateSeatCapabilities() {
        seat.setCapabilities(
            keyboard = keyboards.isNotEmpty(),
            pointer = pointers.isNotEmpty(),
        )
    }
}

private class KeyboardDevice(
    val inputDevice: WlrInputDevice,
    val keyboard: WlrKeyboard,
) {
    var keyListener: WlrListener? = null
    var modifiersListener: WlrListener? = null
    var destroyListener: WlrListener? = null

    fun destroy() {
        keyListener?.remove()
        keyListener?.destroy()
        keyListener = null
        modifiersListener?.remove()
        modifiersListener?.destroy()
        modifiersListener = null
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
    }
}

private class PointerDevice(
    val inputDevice: WlrInputDevice,
) {
    var destroyListener: WlrListener? = null

    fun destroy() {
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
    }
}
