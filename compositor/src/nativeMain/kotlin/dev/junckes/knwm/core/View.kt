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
import dev.junckes.knwm.wlr.WlrTitlebarBuffer
import dev.junckes.knwm.wlr.WlrXdgToplevelIcon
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
    val toplevelId: Long = toplevel.pointerId
    var title: String = toplevel.title
        private set
    var appId: String = toplevel.appId
        private set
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
    var minimized: Boolean = false
        private set
    private var serverSideDecorated: Boolean = false
    private var floatingDecorationsEnabled: Boolean = false
    private var icon: WlrXdgToplevelIcon? = null
    private var restoreRect: Rect? = null
    private var pendingLayoutConfigureSerial: UInt? = null
    var destroyListener: WlrListener? = null
    var mapListener: WlrListener? = null
    var unmapListener: WlrListener? = null
    var commitListener: WlrListener? = null
    var newPopupListener: WlrListener? = null
    var requestMoveListener: WlrListener? = null
    var requestResizeListener: WlrListener? = null
    var setTitleListener: WlrListener? = null
    var setAppIdListener: WlrListener? = null
    val popups = mutableListOf<ManagedViewPopup>()

    init {
        updateSurfacePosition()
        updateBorders()
    }

    fun map(visible: Boolean) {
        mapped = true
        minimized = false
        sceneTree.setEnabled(visible)
    }

    fun unmap() {
        mapped = false
        minimized = false
        setActivated(false)
        sceneTree.setEnabled(false)
    }

    fun setVisible(visible: Boolean) {
        sceneTree.setEnabled(mapped && visible)
    }

    fun setMinimized(minimized: Boolean) {
        this.minimized = minimized
        if (minimized) {
            setActivated(false)
        }
    }

    fun contains(point: Point): Boolean {
        return point.x >= x &&
            point.y >= y &&
            point.x < x + outerWidth &&
            point.y < y + outerHeight
    }

    fun moveTo(x: Int, y: Int) {
        minimized = false
        this.x = x
        this.y = y
        sceneTree.setPosition(x, y)
    }

    fun resizeTo(x: Int, y: Int, width: Int, height: Int) {
        moveTo(x, y)
        this.width = width
        this.height = height
        updateBorders()
        updateTitlebar()
        clipToClientArea()
        toplevel.setSize(width, height)
    }

    fun resizeOuterTo(rect: Rect): Boolean {
        val width = (rect.width - BORDER_WIDTH * 2).coerceAtLeast(1)
        val height = (rect.height - frameTopHeight - BORDER_WIDTH).coerceAtLeast(1)
        val sizeChanged = this.width != width || this.height != height

        moveTo(rect.x, rect.y)
        this.width = width
        this.height = height
        updateBorders()
        updateTitlebar()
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
        updateTitlebar()
        clipToClientArea()
    }

    val waitingForLayoutCommit: Boolean
        get() = pendingLayoutConfigureSerial != null

    val clientOffsetX: Int
        get() = BORDER_WIDTH

    val clientOffsetY: Int
        get() = frameTopHeight

    fun resizeEdgesAt(lx: Int, ly: Int): UInt {
        if (!mapped) return WLR_EDGE_NONE
        if (
            lx < x ||
            ly < y ||
            lx >= x + outerWidth ||
            ly >= y + outerHeight
        ) {
            return WLR_EDGE_NONE
        }

        var edges = WLR_EDGE_NONE
        val localX = lx - x
        val localY = ly - y
        if (localX < BORDER_WIDTH) edges = edges or WLR_EDGE_LEFT
        if (localX >= BORDER_WIDTH + width) edges = edges or WLR_EDGE_RIGHT
        if (localY < BORDER_WIDTH) edges = edges or WLR_EDGE_TOP
        if (localY >= frameTopHeight + height) edges = edges or WLR_EDGE_BOTTOM
        return edges
    }

    fun titlebarContains(lx: Int, ly: Int): Boolean {
        if (!mapped || !floatingDecorationsEnabled) return false

        val localX = lx - x
        val localY = ly - y
        return localX >= BORDER_WIDTH &&
            localX < BORDER_WIDTH + width &&
            localY >= BORDER_WIDTH &&
            localY < frameTopHeight
    }

    fun titlebarButtonAt(lx: Int, ly: Int): TitlebarButton? {
        if (!mapped || !floatingDecorationsEnabled) return null

        val localX = lx - x
        val localY = ly - y
        if (
            localY < TITLEBAR_BUTTON_Y ||
            localY >= TITLEBAR_BUTTON_Y + TITLEBAR_BUTTON_SIZE
        ) {
            return null
        }

        val closeX = titlebarButtonCloseX()
        val maximizeX = closeX - TITLEBAR_BUTTON_GAP - TITLEBAR_BUTTON_SIZE
        val minimizeX = maximizeX - TITLEBAR_BUTTON_GAP - TITLEBAR_BUTTON_SIZE

        return when {
            localX >= closeX && localX < closeX + TITLEBAR_BUTTON_SIZE -> TitlebarButton.Close
            localX >= maximizeX && localX < maximizeX + TITLEBAR_BUTTON_SIZE -> TitlebarButton.Maximize
            localX >= minimizeX && localX < minimizeX + TITLEBAR_BUTTON_SIZE -> TitlebarButton.Minimize
            else -> null
        }
    }

    fun raiseToTop() {
        sceneTree.raiseToTop()
    }

    fun setFocused(focused: Boolean) {
        val changed = this.focused != focused
        this.focused = focused
        borders.setFocused(focused)
        if (changed) updateTitlebar()
    }

    fun setServerSideDecorated(decorated: Boolean): Boolean {
        if (serverSideDecorated == decorated) return false

        serverSideDecorated = decorated
        return true
    }

    fun updateFloatingDecorations(floating: Boolean): Boolean {
        val enabled = floating && serverSideDecorated
        if (floatingDecorationsEnabled == enabled) return false

        floatingDecorationsEnabled = enabled
        updateSurfacePosition()
        updateBorders()
        updateTitlebar()
        clipToClientArea()
        return true
    }

    fun updateTitle() {
        title = toplevel.title
        updateTitlebar()
    }

    fun updateAppId() {
        appId = toplevel.appId
        updateTitlebar()
    }

    fun setIcon(icon: WlrXdgToplevelIcon?) {
        this.icon?.destroy()
        this.icon = icon
        borders.setIcon(icon?.buffer, floatingDecorationsEnabled)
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

    fun toggleMaximizedTo(area: Rect) {
        minimized = false
        val restore = restoreRect
        if (restore != null) {
            restoreRect = null
            resizeOuterTo(restore)
            return
        }

        restoreRect = outerRect
        resizeOuterTo(area)
    }

    val outerRect: Rect
        get() = Rect(
            x = x,
            y = y,
            width = outerWidth,
            height = outerHeight,
        )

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
        setTitleListener?.remove()
        setTitleListener?.destroy()
        setTitleListener = null
        setAppIdListener?.remove()
        setAppIdListener?.destroy()
        setAppIdListener = null
        popups.filter { popup -> popup.parentPopup == null }.asReversed().forEach { popup ->
            popup.destroy(destroyScene = false)
        }
        popups.clear()
        icon?.destroy()
        icon = null
        borders.destroy()
        sceneTree.destroy()
    }

    private fun updateBorders() {
        borders.layout(
            clientWidth = width,
            clientHeight = height,
            topHeight = frameTopHeight,
            titlebar = floatingDecorationsEnabled,
        )
    }

    private fun updateSurfacePosition() {
        surfaceTree.setPosition(clientOffsetX, clientOffsetY)
    }

    private fun updateTitlebar() {
        borders.updateTitlebar(
            clientWidth = width,
            title = title,
            appId = appId,
            focused = focused,
            visible = floatingDecorationsEnabled,
        )
        borders.setIcon(icon?.buffer, floatingDecorationsEnabled)
    }

    private fun titlebarButtonCloseX(): Int {
        return width + BORDER_WIDTH - TITLEBAR_BUTTON_PADDING - TITLEBAR_BUTTON_SIZE
    }

    private var focused: Boolean = false

    private val frameTopHeight: Int
        get() = if (floatingDecorationsEnabled) TITLEBAR_HEIGHT else BORDER_WIDTH

    private val outerWidth: Int
        get() = width + BORDER_WIDTH * 2

    private val outerHeight: Int
        get() = height + frameTopHeight + BORDER_WIDTH
}

internal class WindowBorders(
    private val top: WlrSceneRect,
    private val bottom: WlrSceneRect,
    private val left: WlrSceneRect,
    private val right: WlrSceneRect,
    private val titlebarBuffer: WlrTitlebarBuffer,
    private val titlebarScene: dev.junckes.knwm.wlr.WlrSceneBuffer,
    private val iconScene: dev.junckes.knwm.wlr.WlrSceneBuffer,
) {
    fun layout(
        clientWidth: Int,
        clientHeight: Int,
        topHeight: Int,
        titlebar: Boolean,
    ) {
        val outerWidth = clientWidth + BORDER_WIDTH * 2
        val bottomY = clientHeight + topHeight
        val rightX = clientWidth + BORDER_WIDTH

        top.setPosition(0, 0)
        top.setSize(outerWidth, topHeight)
        bottom.setPosition(0, bottomY)
        bottom.setSize(outerWidth, BORDER_WIDTH)
        left.setPosition(0, topHeight)
        left.setSize(BORDER_WIDTH, clientHeight)
        right.setPosition(rightX, topHeight)
        right.setSize(BORDER_WIDTH, clientHeight)
        titlebarScene.setPosition(BORDER_WIDTH, BORDER_WIDTH)
        titlebarScene.setEnabled(titlebar)
    }

    fun setFocused(focused: Boolean) {
        val borderColor = if (focused) FOCUSED_BORDER_COLOR else UNFOCUSED_BORDER_COLOR

        top.setColor(borderColor)
        bottom.setColor(borderColor)
        left.setColor(borderColor)
        right.setColor(borderColor)
    }

    fun updateTitlebar(
        clientWidth: Int,
        title: String,
        appId: String,
        focused: Boolean,
        visible: Boolean,
    ) {
        if (!visible) {
            titlebarScene.setEnabled(false)
            iconScene.setEnabled(false)
            return
        }

        if (titlebarBuffer.update(clientWidth, TITLEBAR_CLIENT_HEIGHT, title, appId, focused)) {
            titlebarScene.setBuffer(titlebarBuffer.buffer)
            titlebarScene.setEnabled(true)
        }
    }

    fun setIcon(
        buffer: dev.junckes.knwm.wlr.WlrBuffer?,
        visible: Boolean,
    ) {
        if (buffer == null || !visible) {
            iconScene.setEnabled(false)
            iconScene.setBuffer(null)
            return
        }

        iconScene.setBuffer(buffer)
        iconScene.setDestSize(TITLEBAR_ICON_SIZE, TITLEBAR_ICON_SIZE)
        iconScene.setPosition(TITLEBAR_ICON_X, TITLEBAR_ICON_Y)
        iconScene.setEnabled(true)
    }

    fun destroy() {
        titlebarBuffer.destroy()
    }

    companion object {
        fun create(parent: WlrSceneTree): WindowBorders {
            val titlebarBuffer = WlrTitlebarBuffer.create()
            return WindowBorders(
                top = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                bottom = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                left = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                right = parent.createRect(1, 1, UNFOCUSED_BORDER_COLOR),
                titlebarBuffer = titlebarBuffer,
                titlebarScene = parent.createBuffer(null),
                iconScene = parent.createBuffer(null),
            )
        }
    }
}

internal const val BORDER_WIDTH = 4
internal const val TITLEBAR_HEIGHT = 28
internal const val TITLEBAR_CLIENT_HEIGHT = TITLEBAR_HEIGHT - BORDER_WIDTH
internal const val TITLEBAR_BUTTON_SIZE = 18
internal const val TITLEBAR_BUTTON_PADDING = 8
internal const val TITLEBAR_BUTTON_GAP = 8
internal const val TITLEBAR_BUTTON_Y = BORDER_WIDTH + (TITLEBAR_CLIENT_HEIGHT - TITLEBAR_BUTTON_SIZE) / 2
internal const val TITLEBAR_ICON_SIZE = 18
internal const val TITLEBAR_ICON_X = BORDER_WIDTH + 8
internal const val TITLEBAR_ICON_Y = BORDER_WIDTH + (TITLEBAR_CLIENT_HEIGHT - TITLEBAR_ICON_SIZE) / 2
internal const val DEFAULT_MIN_WIDTH = 64
internal const val DEFAULT_MIN_HEIGHT = 48

private val FOCUSED_BORDER_COLOR = WlrColor(0.12f, 0.55f, 0.95f, 1.0f)
private val UNFOCUSED_BORDER_COLOR = WlrColor(0.18f, 0.20f, 0.22f, 1.0f)

internal enum class TitlebarButton {
    Minimize,
    Maximize,
    Close,
}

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
