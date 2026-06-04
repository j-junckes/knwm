package dev.junckes.knwm.core

import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_BOTTOM
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_LEFT
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_NONE
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_RIGHT
import dev.junckes.knwm.bindings.wlroots.WLR_EDGE_TOP
import dev.junckes.knwm.wlr.WlrCursor
import dev.junckes.knwm.wlr.WlrKeyboard
import dev.junckes.knwm.wlr.WlrKeyboardKeyEvent
import dev.junckes.knwm.wlr.WlrPointerButtonEvent
import dev.junckes.knwm.wlr.WlrScene
import dev.junckes.knwm.wlr.WlrSceneTree
import dev.junckes.knwm.wlr.WlrSurface
import dev.junckes.knwm.wlr.WlrBox
import dev.junckes.knwm.wlr.WlrXdgPopup
import dev.junckes.knwm.wlr.WlrXdgToplevel
import dev.junckes.knwm.wlr.WlrXdgToplevelIconEvent
import kotlin.math.roundToInt

internal class WindowManager(
    private val scene: WlrScene,
    private val windowTree: WlrSceneTree,
    private val cursor: WlrCursor,
    private val input: SeatInputManager,
    private val outputs: OutputManager,
    private val tags: TagRegistry,
    private var keyMap: KeyMap,
    private var luaRuntime: LuaRuntime? = null,
    private val decorationsChanged: () -> Unit = {},
    private val isLayerSurface: (WlrSurface) -> Boolean = { false },
    private val focusLayerSurface: (WlrSurface) -> Boolean = { false },
) {
    private val views = mutableListOf<View>()
    private val bspTrees = mutableMapOf<TagId, BspLayoutTree>()
    private var focusedView: View? = null
    private var focusCycle: FocusCycle? = null
    private var activeMove: InteractiveMove? = null
    private var activeResize: InteractiveResize? = null
    private var leftButtonDown: Boolean = false
    private var nextViewId = 0

    init {
        luaRuntime?.actionExecutor = ::perform
    }

    fun handleNewToplevel(toplevel: WlrXdgToplevel) {
        println("knwm: new xdg toplevel")

        val sceneTree = windowTree.createTree()
        val surfaceTree = sceneTree.createXdgSurface(toplevel.surface)
        nextViewId += 1
        val view = View(
            id = nextViewId.toString(),
            toplevel = toplevel,
            sceneTree = sceneTree,
            surfaceTree = surfaceTree,
            borders = WindowBorders.create(sceneTree),
            initialTags = mutableSetOf(outputs.primaryActiveTag),
        )
        view.sceneTree.setEnabled(false)
        view.moveTo(100, 100)

        view.destroyListener = toplevel.listenDestroy {
            removeView(view)
            println("knwm: xdg toplevel destroyed")
        }
        view.newPopupListener = toplevel.surface.listenNewPopup { popup ->
            handleNewPopup(view, popup, parentPopup = null)
        }
        view.mapListener = toplevel.surface.surface.listenMap {
            val visible = isVisible(view)
            val needsTiledLayout = visible && activeLayoutKind() != LayoutKind.Floating
            view.map(visible && !needsTiledLayout)
            registerViewForActiveLayout(view)
            applyLayout()
            focusMappedView(view)
            scheduleFrames()
            println("knwm: xdg toplevel mapped")
        }
        view.unmapListener = toplevel.surface.surface.listenUnmap {
            val wasFocused = focusedView == view
            cancelMoveFor(view)
            cancelResizeFor(view)
            removeFromBspTrees(view)
            view.unmap()
            if (wasFocused) {
                focusedView = null
                input.clearKeyboardFocus()
                focusVisibleFallback(excluding = view)
            }
            applyLayout()
            focusHoveredViewIfNeeded()
            scheduleFrames()
            println("knwm: xdg toplevel unmapped")
        }
        view.commitListener = toplevel.surface.surface.listenCommit {
            if (toplevel.surface.initialCommit) {
                toplevel.configureInitial()
                decorationsChanged()
                println("knwm: xdg toplevel configured")
            }
            view.updateCommittedSize()
            if (view.mapped && isVisible(view) && activeLayoutKind() != LayoutKind.Floating) {
                applyLayout()
                focusHoveredViewIfNeeded()
            } else {
                scheduleFrames()
            }
        }
        view.requestMoveListener = toplevel.listenRequestMove {
            beginMove(view)
        }
        view.requestResizeListener = toplevel.listenRequestResize { event ->
            beginResize(view, event.edges)
        }
        view.setTitleListener = toplevel.listenSetTitle {
            view.updateTitle()
            scheduleFrames()
        }
        view.setAppIdListener = toplevel.listenSetAppId {
            view.updateAppId()
            scheduleFrames()
        }

        views += view
    }

    fun handleKeyboardShortcut(
        keyboard: WlrKeyboard,
        event: WlrKeyboardKeyEvent,
    ): Boolean {
        val action = keyMap.actionFor(keyboard, event) ?: return false
        perform(action)
        return true
    }

    fun handleKeyboardModifiersChanged(keyboard: WlrKeyboard) {
        if (!keyboard.hasAltModifier) {
            focusCycle = null
        }
    }

    fun refocusFocusedView() {
        focusedView?.let { focusView(it) }
    }

    fun handleDecorationChanged(
        toplevelId: Long,
        serverSide: Boolean,
    ) {
        val view = views.firstOrNull { it.toplevelId == toplevelId } ?: return
        view.setServerSideDecorated(serverSide)
        view.updateFloatingDecorations(activeLayoutIsFloating())
        applyLayout()
        scheduleFrames()
    }

    fun handleToplevelIconChanged(event: WlrXdgToplevelIconEvent) {
        val view = views.firstOrNull { it.toplevelId == event.toplevel.pointerId } ?: run {
            event.icon?.destroy()
            return
        }
        view.setIcon(event.icon)
        scheduleFrames()
    }

    fun refreshLayout() {
        refreshVisibleViews()
    }

    fun applyConfig(config: KnwmConfig) {
        keyMap = KeyMap(config.keyBindings)
        luaRuntime = config.luaRuntime
        luaRuntime?.actionExecutor = ::perform
        focusCycle = null
        activeMove = null
        activeResize?.view?.setResizing(false)
        activeResize = null
        bspTrees.clear()

        views.forEach { view ->
            view.tags.removeAll { tag -> !tags.contains(tag) }
            if (view.tags.isEmpty()) {
                view.tags += outputs.primaryActiveTag
            }
        }
        refreshVisibleViews()
    }

    fun handleCursorMotion(timeMsec: UInt) {
        val move = activeMove
        if (move != null) {
            if (!leftButtonDown) {
                activeMove = null
                return
            }
            move.view.moveTo(
                x = (cursor.x - move.offsetX).roundToInt(),
                y = (cursor.y - move.offsetY).roundToInt(),
            )
            scheduleFrames()
            return
        }

        val resize = activeResize
        if (resize != null) {
            if (!leftButtonDown) {
                endResize()
                return
            }
            resize.update(cursor.x, cursor.y)
            scheduleFrames()
            return
        }

        val surfaceAt = scene.surfaceAt(cursor.x, cursor.y)
        if (surfaceAt == null) {
            focusHoveredViewIfNeeded()
            input.pointerClearFocus()
            return
        }

        input.pointerEnter(surfaceAt.surface, surfaceAt.sx, surfaceAt.sy)
        input.pointerMotion(timeMsec, surfaceAt.sx, surfaceAt.sy)
        if (isLayerSurface(surfaceAt.surface)) {
            return
        }
        focusHoveredViewIfNeeded()
    }

    fun handleCursorButton(event: WlrPointerButtonEvent) {
        if (event.button == BTN_LEFT) {
            leftButtonDown = event.state == WL_POINTER_BUTTON_PRESSED
            if (!leftButtonDown) {
                activeMove = null
                endResize()
            }
        }

        if (event.state == WL_POINTER_BUTTON_PRESSED) {
            val surfaceAt = scene.surfaceAt(cursor.x, cursor.y)
            if (surfaceAt != null && isLayerSurface(surfaceAt.surface)) {
                focusLayerSurface(surfaceAt.surface)
                input.pointerButton(event)
                return
            }

            val view = surfaceAt?.surface?.let(::viewForSurface)
            if (view != null) {
                if (activeFocusIsClick()) focusView(view)
            } else {
                val borderHit = borderHitAt(cursor.x, cursor.y)
                if (event.button == BTN_LEFT && borderHit != null) {
                    if (activeFocusIsClick()) {
                        focusView(borderHit.view)
                    }
                    beginResize(borderHit.view, borderHit.edges)
                    return
                }

                val titlebarButtonHit = titlebarButtonHitAt(cursor.x, cursor.y)
                if (event.button == BTN_LEFT && titlebarButtonHit != null) {
                    handleTitlebarButton(titlebarButtonHit)
                    return
                }

                val titlebarHit = titlebarHitAt(cursor.x, cursor.y)
                if (event.button == BTN_LEFT && titlebarHit != null) {
                    if (activeFocusIsClick()) {
                        focusView(titlebarHit)
                    }
                    beginMove(titlebarHit)
                    return
                }
            }
        }

        input.pointerButton(event)
    }

    fun destroy() {
        views.asReversed().forEach { view ->
            view.destroy()
        }
        views.clear()
        focusedView = null
        focusCycle = null
        activeMove = null
        activeResize = null
    }

    private fun removeView(view: View) {
        val wasFocused = focusedView == view
        focusCycle = focusCycle?.without(view)
        if (wasFocused) {
            focusedView = null
            input.clearKeyboardFocus()
        }
        cancelMoveFor(view)
        cancelResizeFor(view)
        removeFromBspTrees(view)
        view.destroy()
        views -= view
        if (wasFocused) {
            focusVisibleFallback(excluding = view)
        }
        applyLayout()
        focusHoveredViewIfNeeded()
    }

    private fun focusView(view: View) {
        if (!isVisible(view)) return

        focusedView?.setActivated(false)
        focusedView = view
        view.setActivated(true)
        if (activeLayoutIsFloating()) {
            view.raiseToTop()
            views -= view
            views += view
        }
        input.focusKeyboard(view.surface)
        updateBorderColors()
    }

    private fun handleNewPopup(
        owner: View,
        popup: WlrXdgPopup,
        parentPopup: ManagedViewPopup?,
    ) {
        val parentTree = parentPopup?.sceneTree ?: owner.surfaceTree
        val tracked = ManagedViewPopup(
            popup = popup,
            parentTree = parentTree,
            sceneTree = parentTree.createXdgSurface(popup.base),
            parentPopup = parentPopup,
        )
        tracked.sceneTree.setEnabled(false)

        tracked.destroyListener = popup.listenDestroy {
            tracked.parentPopup?.children?.remove(tracked)
            removeTrackedPopup(owner, tracked)
            tracked.destroy(destroyScene = true)
        }
        tracked.repositionListener = popup.listenReposition {
            configurePopupIfReady(owner, tracked, force = true)
        }
        tracked.commitListener = popup.base.surface.listenCommit {
            configurePopupIfReady(owner, tracked, force = false)
        }
        tracked.newPopupListener = popup.base.listenNewPopup { child ->
            handleNewPopup(owner, child, parentPopup = tracked)
        }

        parentPopup?.children?.add(tracked)
        owner.popups += tracked
    }

    private fun removeTrackedPopup(
        owner: View,
        popup: ManagedViewPopup,
    ) {
        popup.children.forEach { child ->
            removeTrackedPopup(owner, child)
        }
        owner.popups -= popup
    }

    private fun configurePopupIfReady(
        owner: View,
        popup: ManagedViewPopup,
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
        if (isVisible(owner)) {
            owner.raiseToTop()
        }
    }

    private fun layoutPopup(
        owner: View,
        popup: ManagedViewPopup,
    ) {
        val fullArea = outputs.fullGeometryAt(
            Point(
                x = owner.x + owner.clientOffsetX + owner.width / 2,
                y = owner.y + owner.clientOffsetY + owner.height / 2,
            ),
        ) ?: outputs.currentGeometry ?: return
        popup.popup.unconstrainFromBox(
            WlrBox(
                x = fullArea.x - owner.x - owner.clientOffsetX,
                y = fullArea.y - owner.y - owner.clientOffsetY,
                width = fullArea.width,
                height = fullArea.height,
            ),
        )

        val position = popup.popup.geometryPosition
        popup.sceneTree.setPosition(position.x, position.y)
        scheduleFrames()
    }

    private fun beginMove(view: View) {
        if (!view.mapped || !leftButtonDown || !activeLayoutIsFloating()) return

        focusView(view)
        activeResize = null
        activeMove = InteractiveMove(
            view = view,
            offsetX = cursor.x - view.x,
            offsetY = cursor.y - view.y,
        )
    }

    private fun cancelMoveFor(view: View) {
        if (activeMove?.view == view) {
            activeMove = null
        }
    }

    private fun beginResize(view: View, edges: UInt) {
        if (!view.mapped || !leftButtonDown || edges == WLR_EDGE_NONE || !activeLayoutIsFloating()) return

        focusView(view)
        activeMove = null
        activeResize = InteractiveResize(
            view = view,
            edges = edges,
            grabX = cursor.x,
            grabY = cursor.y,
            startX = view.x,
            startY = view.y,
            startWidth = view.width,
            startHeight = view.height,
        )
        view.setResizing(true)
    }

    private fun endResize() {
        activeResize?.view?.setResizing(false)
        activeResize = null
        scheduleFrames()
    }

    private fun cancelResizeFor(view: View) {
        if (activeResize?.view == view) {
            endResize()
        }
    }

    private fun borderHitAt(lx: Double, ly: Double): BorderHit? {
        val x = lx.roundToInt()
        val y = ly.roundToInt()

        views.asReversed().forEach { view ->
            if (!isVisible(view)) return@forEach

            val edges = view.resizeEdgesAt(x, y)
            if (edges != WLR_EDGE_NONE) {
                return BorderHit(view, edges)
            }
        }

        return null
    }

    private fun titlebarHitAt(lx: Double, ly: Double): View? {
        val x = lx.roundToInt()
        val y = ly.roundToInt()

        return views.asReversed().firstOrNull { view ->
            isVisible(view) && view.titlebarContains(x, y)
        }
    }

    private fun titlebarButtonHitAt(lx: Double, ly: Double): TitlebarButtonHit? {
        val x = lx.roundToInt()
        val y = ly.roundToInt()

        views.asReversed().forEach { view ->
            if (!isVisible(view)) return@forEach

            val button = view.titlebarButtonAt(x, y)
            if (button != null) {
                return TitlebarButtonHit(view, button)
            }
        }

        return null
    }

    private fun handleTitlebarButton(hit: TitlebarButtonHit) {
        if (activeFocusIsClick()) {
            focusView(hit.view)
        }

        when (hit.button) {
            TitlebarButton.Close -> hit.view.close()
            TitlebarButton.Maximize -> maximizeFloatingView(hit.view)
            TitlebarButton.Minimize -> minimizeView(hit.view)
        }
        scheduleFrames()
    }

    private fun minimizeView(view: View) {
        val wasFocused = focusedView == view
        view.setMinimized(true)
        view.setVisible(false)
        if (wasFocused) {
            focusedView = null
            input.clearKeyboardFocus()
            focusVisibleFallback(excluding = view)
        }
    }

    private fun maximizeFloatingView(view: View) {
        if (!activeLayoutIsFloating()) return

        val area = outputs.currentUsableGeometry ?: outputs.currentGeometry ?: return
        view.toggleMaximizedTo(area)
    }

    private fun focusNextView() {
        val candidates = views.filter { view ->
            view.mapped && tags.isVisible(view, outputs.activeTags)
        }
        val cycle = focusCycle
            ?.takeIf { it.views.any { view -> view.mapped && tags.isVisible(view, outputs.activeTags) } }
            ?: FocusCycle.from(
                views = candidates,
                focusedView = focusedView,
            )
        if (cycle == null) return

        val nextCycle = cycle.next()
        focusCycle = nextCycle
        nextCycle.currentView.setMinimized(false)
        focusView(nextCycle.currentView)
        scheduleFrames()
    }

    private fun updateBorderColors() {
        views.forEach { view ->
            view.setFocused(view == focusedView)
            view.setVisible(isVisible(view))
        }
        scheduleFrames()
    }

    fun perform(action: Action) {
        when (action) {
            Action.FocusNext -> focusNextView()
            is Action.CloseWindow -> closeWindow(action.window)
            is Action.ViewTag -> {
                if (outputs.viewTag(action.tag)) {
                    focusCycle = null
                    refreshVisibleViews()
                }
            }
            is Action.ToggleTag -> {
                if (outputs.toggleTag(action.tag)) {
                    focusCycle = null
                    refreshVisibleViews()
                }
            }
            is Action.MoveToTag -> {
                moveToTag(action.tag, action.window)
            }
            is Action.Spawn -> {
                ProcessLauncher.launch(action.command)
            }
            is Action.LuaCallback -> {
                luaRuntime?.call(action.ref)?.let(::perform)
            }
        }
    }

    private fun moveToTag(tagId: TagId, windowId: String?) {
        if (!tags.contains(tagId)) return

        val view = windowId?.let(::viewById) ?: focusedView ?: return
        focusCycle = null
        removeFromBspTrees(view)
        view.tags.clear()
        view.tags += tagId
        registerViewForActiveLayout(view)
        refreshVisibleViews()
    }

    private fun closeWindow(windowId: String?) {
        focusCycle = null
        val view = windowId?.let(::viewById) ?: focusedView ?: return
        view.close()
    }

    private fun viewById(id: String): View? {
        return views.firstOrNull { view -> view.id == id }
    }

    private fun refreshVisibleViews() {
        if (focusedView != null && focusedView?.let(::isVisible) != true) {
            focusedView?.setActivated(false)
            focusedView = null
            input.clearKeyboardFocus()
        }

        updateBorderColors()
        if (focusedView == null) {
            views.lastOrNull { view -> view.mapped && isVisible(view) }?.let(::focusView)
        }
        applyLayout()
        focusHoveredViewIfNeeded()
    }

    private fun focusMappedView(view: View) {
        if (!view.mapped || !isVisible(view)) return

        if (activeFocusIsHover()) {
            val cursorPoint = cursorPoint()
            if (view.contains(cursorPoint)) {
                focusView(view)
            } else {
                focusHoveredViewIfNeeded()
            }
        } else {
            focusView(view)
        }
    }

    private fun applyLayout() {
        val layout = activeLayoutKind()
        if (layout == LayoutKind.Floating) {
            views.forEach { view ->
                view.updateFloatingDecorations(floating = true)
                view.clipToClientArea()
            }
            updateBorderColors()
            return
        }

        views.forEach { view ->
            view.updateFloatingDecorations(floating = false)
        }
        activeMove = null
        activeResize?.view?.setResizing(false)
        activeResize = null

        val area = outputs.currentUsableGeometry ?: return
        val tag = outputs.primaryActiveTag
        val visibleViews = views.filter { view -> view.mapped && isVisible(view) }
        val tree = bspTrees.getOrPut(tag, LayoutEngine::bsp)
        tree.reconcile(
            views = visibleViews,
            area = area,
            cursor = cursorPoint(),
            fallbackTarget = focusedView,
        )
        tree.arrange(area).forEach { placement ->
            placement.view.resizeOuterTo(placement.geometry)
            placement.view.clipToClientArea()
        }
        updateBorderColors()
    }

    private fun registerViewForActiveLayout(view: View) {
        if (!view.mapped || !isVisible(view) || activeLayoutKind() != LayoutKind.Bsp) return

        val area = outputs.currentUsableGeometry ?: return
        bspTrees.getOrPut(outputs.primaryActiveTag, LayoutEngine::bsp).add(
            view = view,
            area = area,
            cursor = cursorPoint(),
            fallbackTarget = focusedView,
        )
    }

    private fun removeFromBspTrees(view: View) {
        bspTrees.values.forEach { tree ->
            tree.remove(view)
        }
    }

    private fun focusVisibleFallback(excluding: View) {
        val fallback = views.asReversed().firstOrNull { view ->
            view != excluding && view.mapped && isVisible(view)
        }
        if (fallback != null) {
            focusView(fallback)
        } else {
            updateBorderColors()
        }
    }

    private fun focusHoveredViewIfNeeded() {
        if (!activeFocusIsHover()) return

        val view = viewUnderCursor() ?: return
        if (view != focusedView) {
            focusView(view)
        }
    }

    private fun viewUnderCursor(): View? {
        scene.surfaceAt(cursor.x, cursor.y)
            ?.surface
            ?.let(::viewForSurface)
            ?.takeIf { view -> view.mapped && isVisible(view) }
            ?.let { view ->
                return view
            }

        val cursorPoint = cursorPoint()
        views.asReversed().firstOrNull { view ->
            view.mapped && isVisible(view) && view.contains(cursorPoint)
        }?.let { view ->
            return view
        }

        val borderHit = borderHitAt(cursor.x, cursor.y)
        if (borderHit != null) return borderHit.view

        return null
    }

    private fun viewForSurface(surface: WlrSurface): View? {
        return views.lastOrNull { view ->
            view.ownsSurface(surface)
        }
    }

    private fun isVisible(view: View): Boolean {
        return !view.minimized && tags.isVisible(view, outputs.activeTags)
    }

    private fun activeLayoutKind(): LayoutKind {
        return tags.layoutFor(outputs.primaryActiveTag) ?: LayoutKind.Floating
    }

    private fun activeLayoutIsFloating(): Boolean {
        return activeLayoutKind() == LayoutKind.Floating
    }

    private fun activeFocusMode(): FocusMode {
        return tags.focusModeFor(outputs.primaryActiveTag) ?: FocusMode.Click
    }

    private fun activeFocusIsHover(): Boolean {
        return activeFocusMode() == FocusMode.Hover
    }

    private fun activeFocusIsClick(): Boolean {
        return activeFocusMode() == FocusMode.Click
    }

    private fun cursorPoint(): Point {
        return Point(
            x = cursor.x.roundToInt(),
            y = cursor.y.roundToInt(),
        )
    }

    private fun scheduleFrames() {
        if (!layoutFramesPending()) {
            outputs.scheduleFrames()
        }
    }

    private fun layoutFramesPending(): Boolean {
        if (activeLayoutKind() == LayoutKind.Floating) return false

        return views.any { view ->
            view.mapped &&
                isVisible(view) &&
                view.waitingForLayoutCommit
        }
    }
}

private data class InteractiveMove(
    val view: View,
    val offsetX: Double,
    val offsetY: Double,
)

private data class InteractiveResize(
    val view: View,
    val edges: UInt,
    val grabX: Double,
    val grabY: Double,
    val startX: Int,
    val startY: Int,
    val startWidth: Int,
    val startHeight: Int,
) {
    fun update(cursorX: Double, cursorY: Double) {
        val deltaX = (cursorX - grabX).roundToInt()
        val deltaY = (cursorY - grabY).roundToInt()
        val minWidth = maxOf(DEFAULT_MIN_WIDTH, view.minWidth)
        val minHeight = maxOf(DEFAULT_MIN_HEIGHT, view.minHeight)

        var x = startX
        var y = startY
        var width = startWidth
        var height = startHeight

        if (hasEdge(edges, WLR_EDGE_RIGHT)) {
            width = startWidth + deltaX
        }
        if (hasEdge(edges, WLR_EDGE_BOTTOM)) {
            height = startHeight + deltaY
        }
        if (hasEdge(edges, WLR_EDGE_LEFT)) {
            width = startWidth - deltaX
            x = startX + deltaX
        }
        if (hasEdge(edges, WLR_EDGE_TOP)) {
            height = startHeight - deltaY
            y = startY + deltaY
        }

        if (width < minWidth) {
            if (hasEdge(edges, WLR_EDGE_LEFT)) {
                x = startX + startWidth - minWidth
            }
            width = minWidth
        }
        if (height < minHeight) {
            if (hasEdge(edges, WLR_EDGE_TOP)) {
                y = startY + startHeight - minHeight
            }
            height = minHeight
        }

        view.resizeTo(x, y, width, height)
    }
}

private data class BorderHit(
    val view: View,
    val edges: UInt,
)

private data class TitlebarButtonHit(
    val view: View,
    val button: TitlebarButton,
)

private data class FocusCycle(
    val views: List<View>,
    val currentIndex: Int,
) {
    val currentView: View
        get() = views[currentIndex]

    fun next(): FocusCycle {
        val nextIndex = if (currentIndex <= 0) {
            views.lastIndex
        } else {
            currentIndex - 1
        }

        return copy(currentIndex = nextIndex)
    }

    fun without(view: View): FocusCycle? {
        val nextViews = views.filter { it != view }
        if (nextViews.isEmpty()) return null

        return FocusCycle(
            views = nextViews,
            currentIndex = currentIndex.coerceAtMost(nextViews.lastIndex),
        )
    }

    companion object {
        fun from(
            views: List<View>,
            focusedView: View?,
        ): FocusCycle? {
            if (views.isEmpty()) return null

            val focusedIndex = views.indexOf(focusedView).takeIf { it >= 0 } ?: 0
            return FocusCycle(
                views = views,
                currentIndex = focusedIndex,
            )
        }
    }
}

private fun hasEdge(edges: UInt, edge: UInt): Boolean = (edges and edge) != 0u

private const val BTN_LEFT = 0x110u
private const val WL_POINTER_BUTTON_PRESSED = 1u
