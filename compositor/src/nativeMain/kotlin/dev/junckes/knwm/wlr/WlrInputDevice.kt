package dev.junckes.knwm.wlr

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr

class WlrInputDevice(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_input_device>,
) {
    val isKeyboard: Boolean
        get() = handle.pointed.type.value == 0u

    val isPointer: Boolean
        get() = handle.pointed.type.value == 1u

    fun asKeyboard(): WlrKeyboard {
        return WlrKeyboard.fromInputDevice(this)
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }
}
