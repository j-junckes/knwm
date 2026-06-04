package dev.junckes.knwm.core

import dev.junckes.knwm.wlr.LayerSurfaceKeyboardInteractivity
import dev.junckes.knwm.wlr.LayerSurfaceLayer
import dev.junckes.knwm.wlr.WlrLayerSurface
import dev.junckes.knwm.wlr.WlrListener
import dev.junckes.knwm.wlr.WlrBox
import dev.junckes.knwm.wlr.WlrSceneLayerSurface
import dev.junckes.knwm.wlr.WlrSceneTree
import dev.junckes.knwm.wlr.WlrSurface
import dev.junckes.knwm.wlr.WlrXdgPopup

internal class LayerShellManager(
    private val outputs: OutputManager,
    private val input: SeatInputManager,
    private val sceneLayers: SceneLayers,
) {
    private val surfaces = mutableListOf<ManagedLayerSurface>()
    private var focusedSurface: ManagedLayerSurface? = null
    var changed: (() -> Unit)? = null
    var keyboardFocusReleased: (() -> Unit)? = null

    fun handleNewSurface(surface: WlrLayerSurface) {
        val output = outputs.managedFor(surface.output) ?: outputs.currentManagedOutput()
        if (output != null && surface.output == null) {
            surface.setOutput(output.output)
        }

        println(
            "knwm: new layer surface namespace=${surface.namespace} " +
                "layer=${surface.pendingLayer} output=${output != null}",
        )

        val managed = ManagedLayerSurface(
            layerSurface = surface,
            sceneLayer = createSceneLayerSurface(surface),
            output = output,
        )
        managed.sceneLayer.setEnabled(false)

        managed.destroyListener = surface.listenDestroy {
            remove(managed, destroyScene = false)
            println("knwm: layer surface destroyed")
        }
        managed.newPopupListener = surface.listenNewPopup { popup ->
            handleNewPopup(managed, popup)
        }
        managed.mapListener = surface.surface.listenMap {
            managed.mapped = true
            managed.sceneLayer.setEnabled(true)
            arrange()
            focusIfInteractive(managed, force = managed.wantsExclusiveKeyboard)
            println("knwm: layer surface mapped ${surface.namespace}")
        }
        managed.unmapListener = surface.surface.listenUnmap {
            managed.mapped = false
            managed.sceneLayer.setEnabled(false)
            if (focusedSurface == managed) {
                focusedSurface = null
                input.clearKeyboardFocus()
                keyboardFocusReleased?.invoke()
            }
            arrange()
            println("knwm: layer surface unmapped ${surface.namespace}")
        }
        managed.commitListener = surface.surface.listenCommit {
            managed.output = outputs.managedFor(surface.output) ?: managed.output ?: outputs.currentManagedOutput()
            migrateIfLayerChanged(managed)
            arrange()
            if (managed.mapped) {
                focusIfInteractive(managed, force = managed.wantsExclusiveKeyboard)
            }
        }

        surfaces += managed
    }

    fun handleSurfaceClicked(surface: WlrSurface): Boolean {
        val layerSurface = surfaceFor(surface) ?: return false
        if (!layerSurface.wantsKeyboard) return false

        focus(layerSurface)
        return true
    }

    fun ownsSurface(surface: WlrSurface): Boolean {
        return surfaceFor(surface) != null
    }

    fun refreshLayout() {
        arrange()
    }

    fun destroy() {
        surfaces.asReversed().forEach { surface ->
            surface.destroy(destroyScene = true)
        }
        surfaces.clear()
        focusedSurface = null
    }

    private fun arrange() {
        assignFallbackOutputs()

        outputs.allOutputs.forEach { output ->
            val fullArea = outputs.fullGeometry(output) ?: run {
                outputs.resetUsableGeometry(output)
                return@forEach
            }

            var usableArea = fullArea
            layerOrder.forEach { layer ->
                surfaces
                    .filter { surface ->
                        surface.output?.output?.handle == output.output.handle &&
                            surface.layerSurface.initialized &&
                            surface.layer == layer
                    }
                    .forEach { surface ->
                        val nextUsableArea = surface.sceneLayer.configure(
                            fullArea = fullArea,
                            usableArea = usableArea,
                        )
                        if (surface.mapped) {
                            usableArea = nextUsableArea
                        }
                    }
            }
            outputs.setUsableGeometry(output, usableArea)
        }

        outputs.scheduleFrames()
        changed?.invoke()
    }

    private fun assignFallbackOutputs() {
        val liveOutputs = outputs.allOutputs
        val fallback = outputs.currentManagedOutput() ?: liveOutputs.firstOrNull() ?: return
        surfaces.forEach { surface ->
            if (surface.output !in liveOutputs) {
                surface.output = fallback
                surface.layerSurface.setOutput(fallback.output)
            }
        }
    }

    private fun remove(
        surface: ManagedLayerSurface,
        destroyScene: Boolean,
    ) {
        val wasFocused = focusedSurface == surface
        surface.destroy(destroyScene)
        surfaces -= surface
        if (wasFocused) {
            focusedSurface = null
            input.clearKeyboardFocus()
            keyboardFocusReleased?.invoke()
        }
        arrange()
    }

    private fun focusIfInteractive(
        surface: ManagedLayerSurface,
        force: Boolean,
    ) {
        if (!surface.wantsKeyboard) return
        if (force || focusedSurface == null) {
            focus(surface)
        }
    }

    private fun focus(surface: ManagedLayerSurface) {
        if (!surface.mapped) return

        focusedSurface = surface
        input.focusKeyboard(surface.layerSurface.surface)
    }

    private fun surfaceFor(surface: WlrSurface): ManagedLayerSurface? {
        val root = surface.root
        return surfaces.asReversed().firstOrNull { candidate ->
            candidate.mapped &&
                (
                    candidate.layerSurface.surface.handle == root.handle ||
                        candidate.popups.any { popup -> popup.ownsSurface(root) }
                    )
        }
    }

    private fun migrateIfLayerChanged(surface: ManagedLayerSurface) {
        val currentLayer = surface.layerSurface.currentLayer
        if (surface.layer == currentLayer) return

        surface.sceneLayer.tree.destroy()
        surface.sceneLayer = createSceneLayerSurface(surface.layerSurface, currentLayer)
        surface.sceneLayer.setEnabled(surface.mapped)
        surface.layer = currentLayer
        surface.popups.forEach { popup ->
            popup.reparent(surface.sceneLayer.tree)
            layoutPopup(surface, popup)
        }
    }

    private fun handleNewPopup(
        owner: ManagedLayerSurface,
        popup: WlrXdgPopup,
    ) {
        val tracked = ManagedLayerPopup(
            popup = popup,
            sceneTree = owner.sceneLayer.tree.createXdgSurface(popup.base),
        )
        tracked.sceneTree.setEnabled(false)

        tracked.destroyListener = popup.listenDestroy {
            tracked.destroy(destroyScene = true)
            owner.popups -= tracked
        }
        tracked.repositionListener = popup.listenReposition {
            configurePopupIfReady(owner, tracked, force = true)
        }
        tracked.commitListener = popup.base.surface.listenCommit {
            configurePopupIfReady(owner, tracked, force = false)
        }
        tracked.newPopupListener = popup.base.listenNewPopup { child ->
            handleNewPopup(owner, child)
        }

        owner.popups += tracked
    }

    private fun configurePopupIfReady(
        owner: ManagedLayerSurface,
        popup: ManagedLayerPopup,
        force: Boolean,
    ) {
        if (!popup.popup.base.initialized) return
        if (!force && popup.configured) {
            layoutPopup(owner, popup)
            return
        }

        layoutPopup(owner, popup)
        popup.sceneTree.setEnabled(true)
        popup.popup.base.scheduleConfigure()
        popup.configured = true
    }

    private fun layoutPopup(
        owner: ManagedLayerSurface,
        popup: ManagedLayerPopup,
    ) {
        val output = owner.output ?: return
        val fullArea = outputs.fullGeometry(output) ?: return
        val layerPosition = owner.sceneLayer.tree.layoutPosition()

        popup.popup.unconstrainFromBox(
            WlrBox(
                x = fullArea.x - (layerPosition?.x ?: fullArea.x),
                y = fullArea.y - (layerPosition?.y ?: fullArea.y),
                width = fullArea.width,
                height = fullArea.height,
            ),
        )

        val position = popup.popup.geometryPosition
        popup.sceneTree.setPosition(position.x, position.y)
        outputs.scheduleFrames()
    }

    private fun createSceneLayerSurface(
        surface: WlrLayerSurface,
        layer: LayerSurfaceLayer = surface.pendingLayer,
    ): WlrSceneLayerSurface {
        return sceneLayers.treeFor(layer).createLayerSurface(surface)
    }

    private companion object {
        val layerOrder = listOf(
            LayerSurfaceLayer.Background,
            LayerSurfaceLayer.Bottom,
            LayerSurfaceLayer.Top,
            LayerSurfaceLayer.Overlay,
        )
    }
}

internal class SceneLayers(
    val background: WlrSceneTree,
    val bottom: WlrSceneTree,
    val windows: WlrSceneTree,
    val top: WlrSceneTree,
    val overlay: WlrSceneTree,
) {
    fun treeFor(layer: LayerSurfaceLayer): WlrSceneTree {
        return when (layer) {
            LayerSurfaceLayer.Background -> background
            LayerSurfaceLayer.Bottom -> bottom
            LayerSurfaceLayer.Top -> top
            LayerSurfaceLayer.Overlay -> overlay
        }
    }
}

private class ManagedLayerSurface(
    val layerSurface: WlrLayerSurface,
    var sceneLayer: WlrSceneLayerSurface,
    var output: ManagedOutput?,
) {
    var layer: LayerSurfaceLayer = layerSurface.pendingLayer
    var mapped: Boolean = false
    var destroyListener: WlrListener? = null
    var newPopupListener: WlrListener? = null
    var mapListener: WlrListener? = null
    var unmapListener: WlrListener? = null
    var commitListener: WlrListener? = null
    val popups = mutableListOf<ManagedLayerPopup>()

    val wantsKeyboard: Boolean
        get() = layerSurface.keyboardInteractivity != LayerSurfaceKeyboardInteractivity.None

    val wantsExclusiveKeyboard: Boolean
        get() = layerSurface.keyboardInteractivity == LayerSurfaceKeyboardInteractivity.Exclusive &&
            (layer == LayerSurfaceLayer.Top || layer == LayerSurfaceLayer.Overlay)

    fun destroy(destroyScene: Boolean) {
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
        newPopupListener?.remove()
        newPopupListener?.destroy()
        newPopupListener = null
        mapListener?.remove()
        mapListener?.destroy()
        mapListener = null
        unmapListener?.remove()
        unmapListener?.destroy()
        unmapListener = null
        commitListener?.remove()
        commitListener?.destroy()
        commitListener = null
        popups.asReversed().forEach { popup ->
            popup.destroy(destroyScene = destroyScene)
        }
        popups.clear()
        if (destroyScene) {
            sceneLayer.tree.destroy()
        }
    }
}

private class ManagedLayerPopup(
    val popup: WlrXdgPopup,
    var sceneTree: WlrSceneTree,
) {
    var configured: Boolean = false
    var destroyListener: WlrListener? = null
    var repositionListener: WlrListener? = null
    var commitListener: WlrListener? = null
    var newPopupListener: WlrListener? = null

    fun ownsSurface(root: WlrSurface): Boolean {
        return popup.base.surface.handle == root.handle
    }

    fun reparent(parent: WlrSceneTree) {
        sceneTree.destroy()
        sceneTree = parent.createXdgSurface(popup.base)
    }

    fun destroy(destroyScene: Boolean) {
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
        repositionListener?.remove()
        repositionListener?.destroy()
        repositionListener = null
        commitListener?.remove()
        commitListener?.destroy()
        commitListener = null
        newPopupListener?.remove()
        newPopupListener?.destroy()
        newPopupListener = null
        if (destroyScene) {
            sceneTree.destroy()
        }
    }
}
