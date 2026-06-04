package dev.junckes.knwm.core

import dev.junckes.knwm.bindings.wlroots.WLR_DEBUG
import dev.junckes.knwm.bindings.wlroots.wlr_compositor_create
import dev.junckes.knwm.bindings.wlroots.wlr_data_device_manager_create
import dev.junckes.knwm.bindings.wlroots.wlr_log_init
import dev.junckes.knwm.bindings.wlroots.wlr_subcompositor_create
import dev.junckes.knwm.wlr.WlDisplay
import dev.junckes.knwm.wlr.WlrAllocator
import dev.junckes.knwm.wlr.WlrBackend
import dev.junckes.knwm.wlr.WlrCursor
import dev.junckes.knwm.wlr.WlrInputDevice
import dev.junckes.knwm.wlr.WlrFractionalScaleManager
import dev.junckes.knwm.wlr.WlrLayerShell
import dev.junckes.knwm.wlr.WlrListener
import dev.junckes.knwm.wlr.WlrLinuxDmabuf
import dev.junckes.knwm.wlr.WlrOutput
import dev.junckes.knwm.wlr.WlrOutputLayout
import dev.junckes.knwm.wlr.WlrRenderer
import dev.junckes.knwm.wlr.WlrScene
import dev.junckes.knwm.wlr.WlrSeat
import dev.junckes.knwm.wlr.WlrViewporter
import dev.junckes.knwm.wlr.WlrXCursorManager
import dev.junckes.knwm.wlr.WlrXdgDecorationManager
import dev.junckes.knwm.wlr.WlrXdgOutputManager
import dev.junckes.knwm.wlr.WlrXdgToplevelDecoration
import dev.junckes.knwm.wlr.WlrXdgToplevelIconManager
import dev.junckes.knwm.wlr.WlrXdgShell
import dev.junckes.knwm.wlr.wlrRequire
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import platform.posix.setenv

class Server private constructor(
    val display: WlDisplay,
    val backend: WlrBackend,
    val renderer: WlrRenderer,
    val linuxDmabuf: WlrLinuxDmabuf,
    val allocator: WlrAllocator,
    val outputLayout: WlrOutputLayout,
    val scene: WlrScene,
    val xdgShell: WlrXdgShell,
    val xdgDecorationManager: WlrXdgDecorationManager,
    val xdgToplevelIconManager: WlrXdgToplevelIconManager,
    val layerShell: WlrLayerShell,
    val viewporter: WlrViewporter,
    val fractionalScaleManager: WlrFractionalScaleManager,
    val xdgOutputManager: WlrXdgOutputManager,
    val seat: WlrSeat,
    val cursor: WlrCursor,
    val xcursorManager: WlrXCursorManager,
    val socketName: String,
    private val outputs: OutputManager,
    private val input: SeatInputManager,
    private val layers: LayerShellManager,
    private val windows: WindowManager,
    private val decorations: XdgDecorationTracker,
    private val runtimeConfig: RuntimeConfigManager,
    private val configWatcher: ConfigWatcher?,
    private val ipcServer: IpcServer?,
) {
    private val listeners = mutableListOf<WlrListener>()

    fun start() {
        println("knwm: WAYLAND_DISPLAY=$socketName")
        backend.start()
        if (outputs.isEmpty) {
            backend.createNestedOutputIfNeeded()
        }
        runtimeConfig.emitStartOnce()
    }

    fun run() {
        println("knwm: running")
        display.run()
    }

    fun destroy() {
        listeners.asReversed().forEach { listener ->
            listener.remove()
            listener.destroy()
        }
        listeners.clear()
        decorations.destroy()

        ipcServer?.destroy()
        configWatcher?.destroy()
        runtimeConfig.destroy()
        layers.destroy()
        windows.destroy()
        input.destroy()
        outputs.destroy()

        display.destroyClients()
        xcursorManager.destroy()
        cursor.destroy()
        seat.destroy()
        backend.destroy()
        display.destroy()
    }

    private fun installListeners() {
        listeners += WlrListener.add(
            backend.handle.pointed.events.new_output.ptr,
        ) { data ->
            val outputPtr = data
                ?.reinterpret<dev.junckes.knwm.bindings.wlroots.wlr_output>()
                ?: return@add

            outputs.handleNewOutput(WlrOutput(outputPtr))
        }

        listeners += WlrListener.add(
            backend.handle.pointed.events.new_input.ptr,
        ) { data ->
            val inputDevicePtr = data
                ?.reinterpret<dev.junckes.knwm.bindings.wlroots.wlr_input_device>()
                ?: return@add

            input.handleNewInput(
                inputDevice = WlrInputDevice(inputDevicePtr),
                shortcutHandler = windows::handleKeyboardShortcut,
                focusChanged = windows::refocusFocusedView,
                modifierReleased = windows::handleKeyboardModifiersChanged,
            )
        }

        listeners += xdgShell.listenNewToplevel(windows::handleNewToplevel)
        listeners += xdgDecorationManager.listenNewToplevelDecoration(decorations::handleNewDecoration)
        listeners += xdgToplevelIconManager.listenSetIcon(windows::handleToplevelIconChanged)
        listeners += layerShell.listenNewSurface(layers::handleNewSurface)

        listeners += cursor.listenMotion { event ->
            cursor.move(event)
            windows.handleCursorMotion(event.timeMsec)
        }

        listeners += cursor.listenMotionAbsolute { event ->
            cursor.warpAbsolute(event)
            windows.handleCursorMotion(event.timeMsec)
        }

        listeners += cursor.listenButton { event ->
            windows.handleCursorButton(event)
        }

        listeners += cursor.listenAxis { event ->
            input.pointerAxis(event)
        }

        listeners += cursor.listenFrame {
            input.pointerFrame()
        }
    }

    companion object {
        fun create(options: CompositorOptions = CompositorOptions()): Server {
            val configProvider = options.configPath
                ?.let(::LuaConfigProvider)
                ?: DefaultConfigProvider
            return create(configProvider)
        }

        private fun create(configProvider: ConfigProvider): Server {
            wlr_log_init(WLR_DEBUG, null)

            val display = WlDisplay.create()
            val backend = WlrBackend.autocreate(display)
            val renderer = WlrRenderer.autocreate(backend)
            val linuxDmabuf = renderer.initDisplay(display)

            val allocator = WlrAllocator.autocreate(backend, renderer)

            wlrRequire(
                wlr_compositor_create(display.handle, 6u, renderer.handle),
                "failed to create wlr_compositor",
            )

            wlrRequire(
                wlr_subcompositor_create(display.handle),
                "failed to create wlr_subcompositor",
            )

            wlrRequire(
                wlr_data_device_manager_create(display.handle),
                "failed to create data device manager",
            )

            val xdgShell = WlrXdgShell.create(display)
            val xdgDecorationManager = WlrXdgDecorationManager.create(display)
            val xdgToplevelIconManager = WlrXdgToplevelIconManager.create(display)
            xdgToplevelIconManager.setSize(18)
            val layerShell = WlrLayerShell.create(display)
            val seat = WlrSeat.create(display)

            val outputLayout = WlrOutputLayout.create(display)
            val viewporter = WlrViewporter.create(display)
            val fractionalScaleManager = WlrFractionalScaleManager.create(display)
            val xdgOutputManager = WlrXdgOutputManager.create(display, outputLayout)
            val scene = WlrScene.create()
            scene.attachOutputLayout(outputLayout)
            scene.setLinuxDmabuf(linuxDmabuf)
            val sceneLayers = SceneLayers(
                background = scene.createTree(),
                bottom = scene.createTree(),
                windows = scene.createTree(),
                top = scene.createTree(),
                overlay = scene.createTree(),
            )
            val cursor = WlrCursor.create(outputLayout)
            val xcursorManager = WlrXCursorManager.create()
            if (xcursorManager.load(1f)) {
                cursor.setXCursor(xcursorManager, "default")
            }

            val config = configProvider.load()
            val tags = TagRegistry.from(config)
            val keyMap = KeyMap(config.keyBindings)
            val decorations = XdgDecorationTracker()
            val outputs = OutputManager(
                allocator = allocator,
                renderer = renderer,
                outputLayout = outputLayout,
                scene = scene,
                tags = tags,
            )
            val input = SeatInputManager(
                seat = seat,
                cursor = cursor,
            )
            val layers = LayerShellManager(
                outputs = outputs,
                input = input,
                sceneLayers = sceneLayers,
            )
            val windows = WindowManager(
                scene = scene,
                windowTree = sceneLayers.windows,
                cursor = cursor,
                input = input,
                outputs = outputs,
                tags = tags,
                keyMap = keyMap,
                luaRuntime = config.luaRuntime,
                decorationsChanged = decorations::applyInitialized,
                isLayerSurface = layers::ownsSurface,
                focusLayerSurface = layers::handleSurfaceClicked,
            )
            decorations.changed = windows::handleDecorationChanged
            layers.changed = windows::refreshLayout
            layers.keyboardFocusReleased = windows::refocusFocusedView
            outputs.changed = layers::refreshLayout
            val runtimeConfig = RuntimeConfigManager(
                provider = configProvider,
                initialConfig = config,
                tags = tags,
                outputs = outputs,
                windows = windows,
                layers = layers,
            )
            val configWatcher = ConfigWatcher.create(
                eventLoop = display.eventLoop,
                path = runtimeConfig.configPath,
                reload = runtimeConfig::reload,
            )

            val socketName = display.addSocketAuto()
            setenv("WAYLAND_DISPLAY", socketName, 1)
            val ipcServer = IpcServer.create(
                eventLoop = display.eventLoop,
                waylandDisplay = socketName,
                perform = windows::perform,
                reloadConfig = runtimeConfig::reload,
                quit = display::terminate,
            )

            val server = Server(
                display = display,
                backend = backend,
                renderer = renderer,
                linuxDmabuf = linuxDmabuf,
                allocator = allocator,
                outputLayout = outputLayout,
                scene = scene,
                xdgShell = xdgShell,
                xdgDecorationManager = xdgDecorationManager,
                xdgToplevelIconManager = xdgToplevelIconManager,
                layerShell = layerShell,
                viewporter = viewporter,
                fractionalScaleManager = fractionalScaleManager,
                xdgOutputManager = xdgOutputManager,
                seat = seat,
                cursor = cursor,
                xcursorManager = xcursorManager,
                socketName = socketName,
                outputs = outputs,
                input = input,
                layers = layers,
                windows = windows,
                decorations = decorations,
                runtimeConfig = runtimeConfig,
                configWatcher = configWatcher,
                ipcServer = ipcServer,
            )

            server.installListeners()

            return server
        }
    }
}

private class RuntimeConfigManager(
    private val provider: ConfigProvider,
    initialConfig: KnwmConfig,
    private val tags: TagRegistry,
    private val outputs: OutputManager,
    private val windows: WindowManager,
    private val layers: LayerShellManager,
) {
    private var config = initialConfig
    private var startEmitted = false

    val configPath: String?
        get() = config.path

    fun emitStartOnce() {
        if (startEmitted) return
        startEmitted = true
        runImmediateActions()
        emit("start")
    }

    fun reload() {
        val next = provider.load()
        if (next.loadFailed) {
            next.close()
            println("knwm: keeping previous Lua config after reload failure")
            return
        }
        val previous = config

        config = next
        tags.replaceFrom(next)
        outputs.refreshTags()
        windows.applyConfig(next)
        layers.refreshLayout()
        windows.refreshLayout()
        runImmediateActions()

        previous.close()
        println("knwm: Lua config reloaded")
    }

    fun destroy() {
        config.close()
    }

    private fun emit(event: String) {
        val refs = config.events[event] ?: return
        config.luaRuntime?.emit(event, refs)
    }

    private fun runImmediateActions() {
        config.immediateActions.forEach(windows::perform)
    }
}

private class XdgDecorationTracker {
    private val decorations = mutableListOf<TrackedDecoration>()
    var changed: (Long, Boolean) -> Unit = { _, _ -> }

    fun handleNewDecoration(decoration: WlrXdgToplevelDecoration) {
        lateinit var tracked: TrackedDecoration
        val toplevelId = decoration.toplevel.pointerId
        val requestModeListener = decoration.listenRequestMode {
            applyDecoration(decoration)
        }
        val destroyListener = decoration.listenDestroy {
            changed(toplevelId, false)
            tracked.destroy()
            decorations -= tracked
        }
        tracked = TrackedDecoration(
            decoration = decoration,
            requestModeListener = requestModeListener,
            destroyListener = destroyListener,
        )
        decorations += tracked
        applyDecoration(decoration)
    }

    fun applyInitialized() {
        decorations.forEach { tracked ->
            applyDecoration(tracked.decoration)
        }
    }

    private fun applyDecoration(decoration: WlrXdgToplevelDecoration) {
        if (decoration.setRequestedModeIfInitialized()) {
            changed(decoration.toplevel.pointerId, decoration.requestedServerSide)
        }
    }

    fun destroy() {
        decorations.asReversed().forEach { tracked ->
            tracked.destroy()
        }
        decorations.clear()
    }
}

private class TrackedDecoration(
    val decoration: WlrXdgToplevelDecoration,
    private val requestModeListener: WlrListener,
    private val destroyListener: WlrListener,
) {
    fun destroy() {
        requestModeListener.remove()
        requestModeListener.destroy()
        destroyListener.remove()
        destroyListener.destroy()
    }
}
