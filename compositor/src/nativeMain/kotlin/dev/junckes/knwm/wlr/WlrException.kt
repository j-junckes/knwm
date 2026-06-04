package dev.junckes.knwm.wlr

class WlrException(message: String) : RuntimeException(message)

internal fun wlrCheck(condition: Boolean, message: String) {
    if (!condition) throw WlrException(message)
}

internal fun wlrCheck(condition: Int, message: String) {
    if (condition == 0) throw WlrException(message)
}

internal fun <T : Any> wlrRequire(value: T?, message: String): T {
    return value ?: throw WlrException(message)
}