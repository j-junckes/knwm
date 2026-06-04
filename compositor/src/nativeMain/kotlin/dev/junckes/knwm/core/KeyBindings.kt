package dev.junckes.knwm.core

import dev.junckes.knwm.wlr.WlrKeyboard
import dev.junckes.knwm.wlr.WlrKeyboardKeyEvent

internal class KeyMap(
    bindings: List<KeyBindingConfig>,
) {
    private val bindings = bindings.mapNotNull { binding ->
        val keyBinding = KeyBinding.parse(binding.spec)
        if (keyBinding == null) {
            println("knwm: ignoring invalid key binding '${binding.spec}'")
            null
        } else {
            keyBinding to binding.action
        }
    }

    fun actionFor(
        keyboard: WlrKeyboard,
        event: WlrKeyboardKeyEvent,
    ): Action? {
        if (event.state != WL_KEYBOARD_KEY_PRESSED) return null

        return bindings.firstOrNull { (binding, _) ->
            binding.matches(keyboard.modifiers, event.keycode)
        }?.second
    }
}

private data class KeyBinding(
    val modifiers: Set<KeyModifier>,
    val keyCode: UInt,
) {
    fun matches(
        activeModifiers: UInt,
        activeKeyCode: UInt,
    ): Boolean {
        if (activeKeyCode != keyCode) return false

        val requiredModifiers = modifiers.fold(0u) { mask, modifier ->
            mask or modifier.mask
        }
        return (activeModifiers and significantModifierMask) == requiredModifiers
    }

    companion object {
        fun parse(spec: String): KeyBinding? {
            val parts = spec
                .lowercase()
                .split('+')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null

            val keyCode = keyCodes[parts.last()] ?: return null
            val modifiers = parts
                .dropLast(1)
                .map { modifier -> keyModifiers[modifier] ?: return null }
                .toSet()

            return KeyBinding(
                modifiers = modifiers,
                keyCode = keyCode,
            )
        }
    }
}

private data class KeyModifier(
    val mask: UInt,
)

private val keyModifiers = mapOf(
    "shift" to KeyModifier(1u shl 0),
    "ctrl" to KeyModifier(1u shl 2),
    "control" to KeyModifier(1u shl 2),
    "alt" to KeyModifier(1u shl 3),
    "super" to KeyModifier(1u shl 6),
    "logo" to KeyModifier(1u shl 6),
    "mod" to KeyModifier(1u shl 6),
)

private val significantModifierMask = keyModifiers.values.fold(0u) { mask, modifier ->
    mask or modifier.mask
}

private val keyCodes = mapOf(
    "1" to 2u,
    "2" to 3u,
    "3" to 4u,
    "4" to 5u,
    "5" to 6u,
    "6" to 7u,
    "7" to 8u,
    "8" to 9u,
    "9" to 10u,
    "0" to 11u,
    "enter" to 28u,
    "return" to 28u,
    "tab" to 15u,
    "a" to 30u,
    "b" to 48u,
    "c" to 46u,
    "d" to 32u,
    "e" to 18u,
    "f" to 33u,
    "g" to 34u,
    "h" to 35u,
    "i" to 23u,
    "j" to 36u,
    "k" to 37u,
    "l" to 38u,
    "m" to 50u,
    "n" to 49u,
    "o" to 24u,
    "p" to 25u,
    "q" to 16u,
    "r" to 19u,
    "s" to 31u,
    "t" to 20u,
    "u" to 22u,
    "v" to 47u,
    "w" to 17u,
    "x" to 45u,
    "y" to 21u,
    "z" to 44u,
)

private const val WL_KEYBOARD_KEY_PRESSED = 1u
