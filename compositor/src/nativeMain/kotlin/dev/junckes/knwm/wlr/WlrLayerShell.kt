package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.wlr_layer_shell_v1_create
import dev.junckes.knwm.bindings.wlroots.wlr_xdg_popup
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString

class WlrLayerShell private constructor(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_layer_shell_v1>,
) {
    fun listenNewSurface(callback: (WlrLayerSurface) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.new_surface.ptr,
        ) { data ->
            val surface = data
                ?.reinterpret<dev.junckes.knwm.bindings.wlroots.wlr_layer_surface_v1>()
                ?: return@add

            callback(WlrLayerSurface(surface))
        }
    }

    companion object {
        private const val INTERFACE_VERSION = 5u

        fun create(display: WlDisplay): WlrLayerShell {
            return WlrLayerShell(
                wlrRequire(
                    wlr_layer_shell_v1_create(display.handle, INTERFACE_VERSION),
                    "failed to create layer shell",
                ),
            )
        }
    }
}

class WlrLayerSurface(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_layer_surface_v1>,
) {
    val surface: WlrSurface
        get() = WlrSurface(
            wlrRequire(
                handle.pointed.surface,
                "layer surface missing base wl surface",
            ),
        )

    val output: WlrOutput?
        get() = handle.pointed.output?.let(::WlrOutput)

    val namespace: String
        get() = handle.pointed.namespace?.toKString() ?: ""

    val currentLayer: LayerSurfaceLayer
        get() = LayerSurfaceLayer.from(handle.pointed.current.layer.toInt())

    val pendingLayer: LayerSurfaceLayer
        get() = LayerSurfaceLayer.from(handle.pointed.pending.layer.toInt())

    val keyboardInteractivity: LayerSurfaceKeyboardInteractivity
        get() = LayerSurfaceKeyboardInteractivity.from(handle.pointed.current.keyboard_interactive.toInt())

    val initialCommit: Boolean
        get() = handle.pointed.initial_commit

    val initialized: Boolean
        get() = handle.pointed.initialized

    fun setOutput(output: WlrOutput) {
        handle.pointed.output = output.handle
    }

    fun listenDestroy(callback: () -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.destroy.ptr,
        ) {
            callback()
        }
    }

    fun listenNewPopup(callback: (WlrXdgPopup) -> Unit): WlrListener {
        return WlrListener.add(
            handle.pointed.events.new_popup.ptr,
        ) { data ->
            val popup = data
                ?.reinterpret<wlr_xdg_popup>()
                ?: return@add

            callback(WlrXdgPopup(popup))
        }
    }
}

enum class LayerSurfaceLayer(
    val protocolValue: Int,
) {
    Background(0),
    Bottom(1),
    Top(2),
    Overlay(3);

    companion object {
        fun from(value: Int): LayerSurfaceLayer {
            return entries.firstOrNull { it.protocolValue == value } ?: Top
        }
    }
}

enum class LayerSurfaceKeyboardInteractivity(
    val protocolValue: Int,
) {
    None(0),
    Exclusive(1),
    OnDemand(2);

    companion object {
        fun from(value: Int): LayerSurfaceKeyboardInteractivity {
            return entries.firstOrNull { it.protocolValue == value } ?: None
        }
    }
}
