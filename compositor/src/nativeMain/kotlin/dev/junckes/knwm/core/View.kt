package dev.junckes.knwm.core

import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_BOTTOM
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_LEFT
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_NONE
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_RIGHT
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_TOP
import dev.junckes.knwm.wlr.WlrColor
import dev.junckes.knwm.wlr.WlrListener
import dev.junckes.knwm.wlr.WlrSceneRect
import dev.junckes.knwm.wlr.WlrSceneTree
import dev.junckes.knwm.wlr.WlrSurface
import dev.junckes.knwm.wlr.WlrXdgPopup
import dev.junckes.knwm.wlr.WlrXdgToplevel

internal class View(
    val id: String,
    private val toplevel: WlrXdgToplevel,
    val sceneTree: WlrSceneTree,
    val surfaceTree: WlrSceneTree,
    private val borders: WindowBorders,
    initialTags: Set<TagId>,
) {
    val surface = toplevel.surface.surface
    val tags = initialTags.toMutableSet()
    var x: Int = 0
        private set
    var y: Int = 0
        private set
    var width: Int = DEFAULT_MIN_WIDTH
        private set
    var height: Int = DEFAULT_MIN_HEIGHT
        private set
    val minWidth: Int
        get() = toplevel.minWidth.coerceAtLeast(0)
    val minHeight: Int
        get() = toplevel.minHeight.coerceAtLeast(0)
    var mapped: Boolean = false
        private set
    private var pendingLayoutConfigureSerial: UInt? = null
    var destroyListener: WlrListener? = null
    var mapListener: WlrListener? = null
    var unmapListener: WlrListener? = null
    var commitListener: WlrListener? = null
    var newPopupListener: WlrListener? = null
    var requestMoveListener: WlrListener? = null
    var requestResizeListener: WlrListener? = null
    val popups = mutableListOf<ManagedViewPopup>()

    init {
        surfaceTree.setPosition(BORDER_WIDTH, BORDER_WIDTH)
        updateBorders()
    }

    fun map(visible: Boolean) {
        mapped = true
        sceneTree.setEnabled(visible)
    }

    fun unmap() {
        mapped = false
        setActivated(false)
        sceneTree.setEnabled(false)
    }

    fun setVisible(visible: Boolean) {
        sceneTree.setEnabled(mapped && visible)
    }

    fun contains(point: Point): Boolean {
        return point.x >= x &&
            point.y >= y &&
            point.x < x + width + BORDER_WIDTH * 2 &&
            point.y < y + height + BORDER_WIDTH * 2
    }

    fun moveTo(x: Int, y: Int) {
        this.x = x
        this.y = y
        sceneTree.setPosition(x, y)
    }

    fun resizeTo(x: Int, y: Int, width: Int, height: Int) {
        moveTo(x, y)
        this.width = width
        this.height = height
        updateBorders()
        clipToClientArea()
        toplevel.setSize(width, height)
    }

    fun resizeOuterTo(rect: Rect): Boolean {
        val width = (rect.width - BORDER_WIDTH * 2).coerceAtLeast(1)
        val height = (rect.height - BORDER_WIDTH * 2).coerceAtLeast(1)
        val sizeChanged = this.width != width || this.height != height

        moveTo(rect.x, rect.y)
        this.width = width
        this.height = height
        updateBorders()
        clipToClientArea()

        if (!sizeChanged) return false

        val serial = toplevel.setSize(width, height)
        if (serial != 0u) {
            pendingLayoutConfigureSerial = serial
        }
        return serial != 0u
    }

    fun clipToClientArea() {
        val geometry = toplevel.surface.geometry
        surfaceTree.setSubsurfaceTreeClip(
            x = geometry.x,
            y = geometry.y,
            width = width,
            height = height,
        )
    }

    fun updateCommittedSize() {
        val geometry = toplevel.surface.geometry
        val committedWidth = geometry.width.takeIf { it > 0 }
            ?: toplevel.width.takeIf { it > 0 }
            ?: surface.width
        val committedHeight = geometry.height.takeIf { it > 0 }
            ?: toplevel.height.takeIf { it > 0 }
            ?: surface.height
        if (committedWidth <= 0 || committedHeight <= 0) return

        val pendingSerial = pendingLayoutConfigureSerial
        if (pendingSerial != null && toplevel.configureSerial >= pendingSerial) {
            pendingLayoutConfigureSerial = null
        }

        width = committedWidth
        height = committedHeight
        updateBorders()
        clipToClientArea()
    }

    val waitingForLayoutCommit: Boolean
        get() = pendingLayoutConfigureSerial != null

    fun resizeEdgesAt(lx: Int, ly: Int): UInt {
        if (!mapped) return WLR_EDGE_NONE
        if (
            lx < x ||
            ly < y ||
            lx >= x + width + BORDER_WIDTH * 2 ||
            ly >= y + height + BORDER_WIDTH * 2
        ) {
            return WLR_EDGE_NONE
        }

        var edges = WLR_EDGE_NONE
        val localX = lx - x
        val localY = ly - y
        if (localX < BORDER_WIDTH) edges = edges or WLR_EDGE_LEFT
        if (localX >= BORDER_WIDTH + width) edges = edges or WLR_EDGE_RIGHT
        if (localY < BORDER_WIDTH) edges = edges or WLR_EDGE_TOP
        if (localY >= BORDER_WIDTH + height) edges = edges or WLR_EDGE_BOTTOM
        return edges
    }

    fun raiseToTop() {
        sceneTree.raiseToTop()
    }

    fun setFocused(focused: Boolean) {
        borders.setColor(if (focused) FOCUSED_BORDER_COLOR else UNFOCUSED_BORDER_COLOR)
    }

    fun setResizing(resizing: Boolean) {
        toplevel.setResizing(resizing)
    }

    fun setActivated(activated: Boolean) {
        toplevel.setActivated(activated)
    }

    fun close() {
        toplevel.close()
    }

    fun ownsSurface(surface: WlrSurface): Boolean {
        return this.surface.handle == surface.handle ||
            popups.any { popup -> popup.ownsSurface(surface) }
    }

    fun destroy() {
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
        mapListener?.remove()
        mapListener?.destroy()
        mapListener = null
        unmapListener?.remove()
        unmapListener?.destroy()
        unmapListener = null
        commitListener?.remove()
        commitListener?.destroy()
        commitListener = null
        newPopupListener?.remove()
        newPopupListener?.destroy()
        newPopupListener = null
        requestMoveListener?.remove()
        requestMoveListener?.destroy()
        requestMoveListener = null
        requestResizeListener?.remove()
        requestResizeListener?.destroy()
        requestResizeListener = null
        popups.filter { popup -> popup.parentPopup == null }.asReversed().forEach { popup ->
            popup.destroy(destroyScene = false)
        }
        popups.clear()
        sceneTree.destroy()
    }

    private fun updateBorders() {
        borders.layout(width, height)
    }
}

internal class WindowBorders(
    private val top: WlrSceneRect,
    private val bottom: WlrSceneRect,
    private val left: WlrSceneRect,
    private val right: WlrSceneRect,
) {
    fun layout(clientWidth: Int, clientHeight: Int) {
        val outerWidth = clientWidth + BORDER_WIDTH * 2
        val bottomY = clientHeight + BORDER_WIDTH
        val rightX = clientWidth + BORDER_WIDTH

        top.setPosition(0, 0)
        top.setSize(outerWidth, BORDER_WIDTH)
        bottom.setPosition(0, bottomY)
        bottom.setSize(outerWidth, BORDER_WIDTH)
        left.setPosition(0, BORDER_WIDTH)
        left.setSize(BORDER_WIDTH, clientHeight)
        right.setPosition(rightX, BORDER_WIDTH)
        right.setSize(BORDER_WIDTH, clientHeight)
    }

    fun setColor(color: WlrColor) {
        top.setColor(color)
        bottom.setColor(color)
        left.setColor(color)
        right.setColor(color)
    }

    companion object {
        fun create(parent: WlrSceneTree): WindowBorders {
            return WindowBorders(
                top = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                bottom = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                left = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                right = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
            )
        }
    }
}

internal const val BORDER_WIDTH = 4
internal const val DEFAULT_MIN_WIDTH = 64
internal const val DEFAULT_MIN_HEIGHT = 48

private val FOCUSED_BORDER_COLOR = WlrColor(0.12f, 0.55f, 0.95f, 1.0f)
private val UNFOCUSED_BORDER_COLOR = WlrColor(0.18f, 0.20f, 0.22f, 1.0f)

internal class ManagedViewPopup(
    val popup: WlrXdgPopup,
    val parentTree: WlrSceneTree,
    val sceneTree: WlrSceneTree,
    val parentPopup: ManagedViewPopup?,
) {
    var configured: Boolean = false
    var destroyListener: WlrListener? = null
    var repositionListener: WlrListener? = null
    var commitListener: WlrListener? = null
    var newPopupListener: WlrListener? = null
    val children = mutableListOf<ManagedViewPopup>()

    fun ownsSurface(root: WlrSurface): Boolean {
        return popup.base.surface.handle == root.handle ||
            children.any { child -> child.ownsSurface(root) }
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
        children.asReversed().forEach { child ->
            child.destroy(destroyScene = destroyScene)
        }
        children.clear()
        if (destroyScene) {
            sceneTree.destroy()
        }
    }
}
