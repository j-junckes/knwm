package dev.junckes.knwm.core

import cnames.structs.lua_State
import dev.junckes.knwm.bindings.lua.luaL_loadbufferx
import dev.junckes.knwm.bindings.lua.luaL_loadfilex
import dev.junckes.knwm.bindings.lua.luaL_newstate
import dev.junckes.knwm.bindings.lua.luaL_openselectedlibs
import dev.junckes.knwm.bindings.lua.lua_close
import dev.junckes.knwm.bindings.lua.lua_createtable
import dev.junckes.knwm.bindings.lua.lua_getfield
import dev.junckes.knwm.bindings.lua.lua_getglobal
import dev.junckes.knwm.bindings.lua.lua_gettop
import dev.junckes.knwm.bindings.lua.lua_pcallk
import dev.junckes.knwm.bindings.lua.lua_pushboolean
import dev.junckes.knwm.bindings.lua.lua_pushcclosure
import dev.junckes.knwm.bindings.lua.lua_pushvalue
import dev.junckes.knwm.bindings.lua.lua_pushstring
import dev.junckes.knwm.bindings.lua.lua_setfield
import dev.junckes.knwm.bindings.lua.lua_setglobal
import dev.junckes.knwm.bindings.lua.lua_settop
import dev.junckes.knwm.bindings.lua.lua_tolstring
import dev.junckes.knwm.bindings.lua.lua_type
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import platform.posix.access
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.getenv
import platform.posix.mkdir

internal data class KnwmConfig(
    val tags: List<TagConfig> = defaultTagConfigs(),
    val keyBindings: List<KeyBindingConfig> = defaultKeyBindings(),
    val events: Map<String, List<String>> = emptyMap(),
    val immediateActions: List<Action> = emptyList(),
    val path: String? = null,
    val loadFailed: Boolean = false,
) {
    var luaRuntime: LuaRuntime? = null
        private set

    fun withLuaRuntime(runtime: LuaRuntime): KnwmConfig {
        luaRuntime = runtime
        return this
    }

    fun close() {
        luaRuntime?.close()
        luaRuntime = null
    }
}

internal data class TagConfig(
    val name: String,
    val layout: LayoutKind = LayoutKind.Floating,
    val focus: FocusMode = FocusMode.Click,
)

internal data class KeyBindingConfig(
    val spec: String,
    val action: Action,
)

internal sealed class Action {
    data object FocusNext : Action()
    data class CloseWindow(val window: String? = null) : Action()
    data class ViewTag(val tag: TagId) : Action()
    data class ToggleTag(val tag: TagId) : Action()
    data class MoveToTag(val tag: TagId, val window: String? = null) : Action()
    data class Spawn(val command: String) : Action()
    data class LuaCallback(val ref: String) : Action()
}

internal class LuaRuntime(
    private val state: CPointer<lua_State>,
) {
    private var closed = false
    var actionExecutor: ((Action) -> Unit)? = null

    fun call(ref: String): Action? {
        if (closed) return null

        val top = lua_gettop(state)
        if (!pushCallback(ref)) return null
        val previousExecutor = activeLuaActionExecutor
        activeLuaActionExecutor = actionExecutor
        val status = lua_pcallk(state, 0, 1, 0, 0, null)
        activeLuaActionExecutor = previousExecutor
        if (status != LUA_OK) {
            println("knwm: Lua key binding failed: ${luaString(state, -1) ?: "unknown error"}")
            lua_settop(state, top)
            return null
        }

        val action = parseActionValue(state, -1, allowFunction = false)
        lua_settop(state, top)
        return action
    }

    fun emit(event: String, refs: List<String>) {
        if (closed) return

        refs.forEach { ref ->
            val top = lua_gettop(state)
            if (!pushCallback(ref)) return@forEach

            val previousExecutor = activeLuaActionExecutor
            activeLuaActionExecutor = actionExecutor
            val status = lua_pcallk(state, 0, 0, 0, 0, null)
            activeLuaActionExecutor = previousExecutor
            if (status != LUA_OK) {
                println("knwm: Lua '$event' event failed: ${luaString(state, -1) ?: "unknown error"}")
            }
            lua_settop(state, top)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        lua_close(state)
    }

    private fun pushCallback(ref: String): Boolean {
        lua_getglobal(state, LUA_CALLBACKS_TABLE)
        if (lua_type(state, -1) != LUA_TTABLE) {
            lua_settop(state, -2)
            return false
        }
        lua_getfield(state, -1, ref)
        if (lua_type(state, -1) != LUA_TFUNCTION) {
            lua_settop(state, -3)
            return false
        }
        return true
    }
}

internal interface ConfigProvider {
    fun load(): KnwmConfig
}

internal object DefaultConfigProvider : ConfigProvider {
    override fun load(): KnwmConfig {
        return XdgLuaConfigProvider().load()
    }
}

internal class LuaConfigProvider(
    private val path: String,
    private val packageDirectory: String? = path.substringBeforeLast('/', missingDelimiterValue = "."),
) : ConfigProvider {
    override fun load(): KnwmConfig {
        return loadLuaConfig(
            configPath = path,
            packageDirectory = packageDirectory,
        )
    }
}

internal class XdgLuaConfigProvider : ConfigProvider {
    override fun load(): KnwmConfig {
        val configPath = ensureMainConfig()
        return loadLuaConfig(
            configPath = configPath,
            packageDirectory = configDirectory(),
        )
    }

    private fun ensureMainConfig(): String? {
        val directory = configDirectory() ?: return null
        mkdir(configHome(), DEFAULT_DIR_MODE)
        mkdir(directory, DEFAULT_DIR_MODE)

        val path = "$directory/main.lua"
        if (access(path, F_OK) == 0) return path

        val file = fopen(path, "w") ?: return null
        try {
            fputs(DEFAULT_LUA_CONFIG, file)
        } finally {
            fclose(file)
        }
        return path
    }

    private fun configDirectory(): String? {
        return "${configHome()}/knwm"
    }

    private fun configHome(): String {
        return getenv("XDG_CONFIG_HOME")?.toKString()
            ?: "${getenv("HOME")?.toKString() ?: "."}/.config"
    }
}

private fun loadLuaConfig(
    configPath: String?,
    packageDirectory: String?,
): KnwmConfig {
    val builder = LuaConfigBuilder()
    val state = luaL_newstate()
    if (state == null) {
        println("knwm: failed to create Lua state; using built-in defaults")
        return builder.config(configPath)
    }

    var keepState = false
    return try {
        activeLuaBuilder = builder
        luaL_openselectedlibs(state, -1, 0)
        registerKnwmApi(state)
        prependPackagePath(state, packageDirectory)

        val loadStatus = if (configPath != null) {
            luaL_loadfilex(state, configPath, null)
        } else {
            luaL_loadbufferx(
                state,
                DEFAULT_LUA_CONFIG,
                DEFAULT_LUA_CONFIG.length.toULong(),
                "knwm-default-config",
                null,
            )
        }
        if (loadStatus == LUA_OK && lua_pcallk(state, 0, 0, 0, 0, null) == LUA_OK) {
            keepState = true
            builder.config(configPath).withLuaRuntime(LuaRuntime(state))
        } else {
            println("knwm: failed to load Lua config: ${luaString(state, -1) ?: "unknown error"}")
            builder.resetToDefaults()
            builder.config(configPath, loadFailed = true)
        }
    } finally {
        activeLuaBuilder = null
        if (!keepState) {
            lua_close(state)
        }
    }
}

private class LuaConfigBuilder {
    private val tags = mutableListOf<TagConfig>()
    private val keyBindings = mutableListOf<KeyBindingConfig>()
    private val eventRegistrations = linkedMapOf<String, MutableList<String>>()
    private val immediateActions = mutableListOf<Action>()
    private var nextCallbackId = 0

    fun addTag(
        name: String,
        layout: LayoutKind,
        focus: FocusMode,
    ) {
        if (tags.none { it.name == name }) {
            tags += TagConfig(
                name = name,
                layout = layout,
                focus = focus,
            )
        }
    }

    fun addKeyBinding(spec: String, action: Action) {
        keyBindings += KeyBindingConfig(
            spec = spec,
            action = action,
        )
    }

    fun addEventRegistration(name: String, callbackRef: String) {
        eventRegistrations.getOrPut(name) { mutableListOf() } += callbackRef
    }

    fun addImmediateAction(action: Action) {
        immediateActions += action
    }

    fun nextCallbackRef(): String {
        nextCallbackId += 1
        return "callback_$nextCallbackId"
    }

    fun resetToDefaults() {
        tags.clear()
        keyBindings.clear()
        eventRegistrations.clear()
        immediateActions.clear()
        nextCallbackId = 0
    }

    fun config(
        path: String? = null,
        loadFailed: Boolean = false,
    ): KnwmConfig {
        return KnwmConfig(
            tags = tags.ifEmpty { defaultTagConfigs() }.toList(),
            keyBindings = keyBindings.ifEmpty { defaultKeyBindings() }.toList(),
            events = eventRegistrations.mapValues { (_, refs) -> refs.toList() },
            immediateActions = immediateActions.toList(),
            path = path,
            loadFailed = loadFailed,
        )
    }
}

private var activeLuaBuilder: LuaConfigBuilder? = null
private var activeLuaActionExecutor: ((Action) -> Unit)? = null

private fun registerKnwmApi(state: CPointer<lua_State>) {
    lua_createtable(state, 0, 0)
    lua_setglobal(state, LUA_CALLBACKS_TABLE)

    lua_createtable(state, 0, 11)

    lua_pushcclosure(state, staticCFunction(::luaKnwmOn), 0)
    lua_setfield(state, -2, "on")

    lua_pushcclosure(state, staticCFunction(::luaKnwmRunFocusNext), 0)
    lua_setfield(state, -2, "focus_next")
    lua_pushcclosure(state, staticCFunction(::luaKnwmRunCloseWindow), 0)
    lua_setfield(state, -2, "close_window")
    lua_pushcclosure(state, staticCFunction(::luaKnwmRunViewTag), 0)
    lua_setfield(state, -2, "view_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmRunToggleTag), 0)
    lua_setfield(state, -2, "toggle_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmRunMoveToTag), 0)
    lua_setfield(state, -2, "move_to_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmRunSpawn), 0)
    lua_setfield(state, -2, "spawn")

    lua_createtable(state, 0, 1)
    lua_pushcclosure(state, staticCFunction(::luaKnwmTagAdd), 0)
    lua_setfield(state, -2, "add")
    lua_setfield(state, -2, "tag")

    lua_createtable(state, 0, 1)
    lua_pushcclosure(state, staticCFunction(::luaKnwmKeyBind), 0)
    lua_setfield(state, -2, "bind")
    lua_setfield(state, -2, "key")

    lua_createtable(state, 0, 1)
    lua_pushcclosure(state, staticCFunction(::luaKnwmProgramExists), 0)
    lua_setfield(state, -2, "exists")
    lua_setfield(state, -2, "program")

    lua_createtable(state, 0, 6)
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchFocusNext), 0)
    lua_setfield(state, -2, "focus_next")
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchCloseWindow), 0)
    lua_setfield(state, -2, "close_window")
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchViewTag), 0)
    lua_setfield(state, -2, "view_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchToggleTag), 0)
    lua_setfield(state, -2, "toggle_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchMoveToTag), 0)
    lua_setfield(state, -2, "move_to_tag")
    lua_pushcclosure(state, staticCFunction(::luaKnwmDispatchSpawn), 0)
    lua_setfield(state, -2, "spawn")
    lua_setfield(state, -2, "d")

    lua_setglobal(state, "knwm")
}

private fun prependPackagePath(state: CPointer<lua_State>, configDirectory: String?) {
    if (configDirectory == null) return

    lua_getglobal(state, "package")
    if (lua_type(state, -1) != LUA_TTABLE) {
        lua_settop(state, -2)
        return
    }

    lua_getfield(state, -1, "path")
    val currentPath = luaString(state, -1) ?: ""
    lua_settop(state, -2)

    lua_pushstring(
        state,
        "$configDirectory/?.lua;$configDirectory/?/init.lua;$currentPath",
    )
    lua_setfield(state, -2, "path")
    lua_settop(state, -2)
}

private fun luaKnwmTagAdd(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    val name = luaString(lua, 1) ?: return 0
    val layout = luaTableString(lua, 2, "layout")
        ?.let(::parseLayoutKind)
        ?: LayoutKind.Floating
    val focus = (
        luaTableString(lua, 2, "focus")
            ?: luaTableString(lua, 2, "focus_mode")
    )
        ?.let(::parseFocusMode)
        ?: FocusMode.Click

    activeLuaBuilder?.addTag(name, layout, focus)

    lua_createtable(lua, 0, 1)
    lua_pushstring(lua, name)
    lua_setfield(lua, -2, "name")
    return 1
}

private fun luaKnwmKeyBind(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    val spec = luaString(lua, 1) ?: return 0
    val action = parseActionValue(lua, 2, allowFunction = true)
    if (action == null) {
        println("knwm: key binding '$spec' must use a knwm.d dispatcher or Lua function")
        return 0
    }
    activeLuaBuilder?.addKeyBinding(spec, action)
    return 0
}

private fun luaKnwmOn(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    val event = luaString(lua, 1) ?: return 0
    val callback = storeLuaCallback(lua, 2) ?: return 0
    activeLuaBuilder?.addEventRegistration(event, callback)
    return 0
}

private fun luaKnwmProgramExists(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    val program = luaString(lua, 1)
    lua_pushboolean(lua, if (program != null && programExists(program)) 1 else 0)
    return 1
}

private fun luaKnwmDispatchFocusNext(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, Action.FocusNext)
    return 1
}

private fun luaKnwmDispatchCloseWindow(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, actionCloseWindow(lua))
    return 1
}

private fun luaKnwmDispatchViewTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, actionViewTag(lua) ?: return 0)
    return 1
}

private fun luaKnwmDispatchToggleTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, actionToggleTag(lua) ?: return 0)
    return 1
}

private fun luaKnwmDispatchMoveToTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, actionMoveToTag(lua) ?: return 0)
    return 1
}

private fun luaKnwmDispatchSpawn(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    pushActionTable(lua, actionSpawn(lua) ?: return 0)
    return 1
}

private fun luaKnwmRunFocusNext(state: CPointer<lua_State>?): Int {
    runLuaAction(Action.FocusNext)
    return 0
}

private fun luaKnwmRunCloseWindow(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    runLuaAction(actionCloseWindow(lua))
    return 0
}

private fun luaKnwmRunViewTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    runLuaAction(actionViewTag(lua) ?: return 0)
    return 0
}

private fun luaKnwmRunToggleTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    runLuaAction(actionToggleTag(lua) ?: return 0)
    return 0
}

private fun luaKnwmRunMoveToTag(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    runLuaAction(actionMoveToTag(lua) ?: return 0)
    return 0
}

private fun luaKnwmRunSpawn(state: CPointer<lua_State>?): Int {
    val lua = state ?: return 0
    runLuaAction(actionSpawn(lua) ?: return 0)
    return 0
}

private fun runLuaAction(action: Action) {
    activeLuaActionExecutor?.invoke(action)
        ?: activeLuaBuilder?.addImmediateAction(action)
}

private fun actionCloseWindow(state: CPointer<lua_State>): Action.CloseWindow {
    return Action.CloseWindow(
        window = luaTableString(state, 1, "window"),
    )
}

private fun actionViewTag(state: CPointer<lua_State>): Action.ViewTag? {
    return luaString(state, 1)?.let { Action.ViewTag(TagId(it)) }
}

private fun actionToggleTag(state: CPointer<lua_State>): Action.ToggleTag? {
    return luaString(state, 1)?.let { Action.ToggleTag(TagId(it)) }
}

private fun actionMoveToTag(state: CPointer<lua_State>): Action.MoveToTag? {
    return luaTableString(state, 1, "tag")?.let { tag ->
        Action.MoveToTag(
            tag = TagId(tag),
            window = luaTableString(state, 1, "window"),
        )
    }
}

private fun actionSpawn(state: CPointer<lua_State>): Action.Spawn? {
    return luaString(state, 1)?.let(Action::Spawn)
}

private fun pushActionTable(state: CPointer<lua_State>, action: Action) {
    val fields = when (action) {
        Action.FocusNext -> listOf("type" to "focus_next")
        is Action.CloseWindow -> listOf("type" to "close_window", "window" to action.window)
        is Action.ViewTag -> listOf("type" to "view_tag", "tag" to action.tag.value)
        is Action.ToggleTag -> listOf("type" to "toggle_tag", "tag" to action.tag.value)
        is Action.MoveToTag -> listOf("type" to "move_to_tag", "tag" to action.tag.value, "window" to action.window)
        is Action.Spawn -> listOf("type" to "spawn", "command" to action.command)
        is Action.LuaCallback -> return
    }.filter { (_, value) -> value != null }

    lua_createtable(state, 0, fields.size)
    fields.forEach { (name, value) ->
        lua_pushstring(state, value)
        lua_setfield(state, -2, name)
    }
}

private fun luaTableString(
    state: CPointer<lua_State>,
    index: Int,
    field: String,
): String? {
    if (lua_type(state, index) != LUA_TTABLE) return null

    lua_getfield(state, index, field)
    val value = luaString(state, -1)
    lua_settop(state, -2)
    return value
}

private fun luaString(state: CPointer<lua_State>, index: Int): String? {
    return lua_tolstring(state, index, null)?.toKString()
}

private fun parseLayoutKind(value: String): LayoutKind {
    return when (value.lowercase()) {
        "bsp" -> LayoutKind.Bsp
        else -> LayoutKind.Floating
    }
}

private fun parseFocusMode(value: String): FocusMode {
    return when (value.lowercase()) {
        "hover", "mouse", "focus_follows_mouse" -> FocusMode.Hover
        else -> FocusMode.Click
    }
}

private fun parseActionValue(
    state: CPointer<lua_State>,
    index: Int,
    allowFunction: Boolean,
): Action? {
    val absoluteIndex = luaAbsoluteIndex(state, index)
    return when (lua_type(state, absoluteIndex)) {
        LUA_TTABLE -> parseActionTable(state, absoluteIndex)
        LUA_TFUNCTION -> {
            if (!allowFunction) return null

            storeLuaCallback(state, absoluteIndex)?.let(Action::LuaCallback)
        }
        else -> null
    }
}

private fun storeLuaCallback(
    state: CPointer<lua_State>,
    index: Int,
): String? {
    val absoluteIndex = luaAbsoluteIndex(state, index)
    if (lua_type(state, absoluteIndex) != LUA_TFUNCTION) return null

    val ref = activeLuaBuilder?.nextCallbackRef() ?: return null
    lua_getglobal(state, LUA_CALLBACKS_TABLE)
    if (lua_type(state, -1) != LUA_TTABLE) {
        lua_settop(state, -2)
        return null
    }
    lua_pushvalue(state, absoluteIndex)
    lua_setfield(state, -2, ref)
    lua_settop(state, -2)
    return ref
}

private fun parseActionTable(
    state: CPointer<lua_State>,
    index: Int,
): Action? {
    return when (luaTableString(state, index, "type")?.lowercase()) {
        "focus_next" -> Action.FocusNext
        "close_window" -> Action.CloseWindow(
            window = luaTableString(state, index, "window"),
        )
        "view_tag" -> luaTableString(state, index, "tag")?.let { Action.ViewTag(TagId(it)) }
        "toggle_tag" -> luaTableString(state, index, "tag")?.let { Action.ToggleTag(TagId(it)) }
        "move_to_tag" -> luaTableString(state, index, "tag")?.let { tag ->
            Action.MoveToTag(
                tag = TagId(tag),
                window = luaTableString(state, index, "window"),
            )
        }
        "spawn" -> luaTableString(state, index, "command")?.let { Action.Spawn(it) }
        else -> null
    }
}

private fun luaAbsoluteIndex(state: CPointer<lua_State>, index: Int): Int {
    return if (index < 0) {
        lua_gettop(state) + index + 1
    } else {
        index
    }
}

private fun defaultTagConfigs(): List<TagConfig> {
    return DEFAULT_TAG_NAMES.map { name ->
        TagConfig(
            name = name,
            layout = LayoutKind.Bsp,
            focus = FocusMode.Hover,
        )
    }
}

private fun defaultKeyBindings(): List<KeyBindingConfig> {
    val terminal = firstAvailableProgram(DEFAULT_TERMINALS)
    return listOf(
        KeyBindingConfig("alt+tab", Action.FocusNext),
        KeyBindingConfig("alt+q", Action.CloseWindow()),
    ) + listOfNotNull(
        terminal?.let { KeyBindingConfig("alt+enter", Action.Spawn(it)) },
    ) + DEFAULT_TAG_NAMES.flatMap { name ->
        listOf(
            KeyBindingConfig("alt+$name", Action.ViewTag(TagId(name))),
            KeyBindingConfig("alt+shift+$name", Action.MoveToTag(TagId(name))),
        )
    }
}

private val DEFAULT_TAG_NAMES = (1..9).map { it.toString() } + "0"
private val DEFAULT_TERMINALS = listOf("kitty", "alacritty", "ghostty", "xterm")

private const val DEFAULT_LUA_CONFIG = """
-- knwm default configuration

local terminals = { "kitty", "alacritty", "ghostty", "xterm" }
terminal = "kitty"

for _, candidate in ipairs(terminals) do
    if knwm.program.exists(candidate) then
        terminal = candidate
        break
    end
end

for _, name in ipairs({ "1", "2", "3", "4", "5", "6", "7", "8", "9", "0" }) do
    knwm.tag.add(name, { layout = "bsp", focus = "hover" })
    knwm.key.bind("alt+" .. name, knwm.d.view_tag(name))
    knwm.key.bind("alt+shift+" .. name, knwm.d.move_to_tag({ tag = name }))
end

knwm.key.bind("alt+tab", knwm.d.focus_next())
knwm.key.bind("alt+q", knwm.d.close_window())
knwm.key.bind("alt+enter", knwm.d.spawn(terminal))
"""

private const val LUA_OK = 0
private const val LUA_TTABLE = 5
private const val LUA_TFUNCTION = 6
private const val F_OK = 0
private const val DEFAULT_DIR_MODE = 493u
private const val LUA_CALLBACKS_TABLE = "__knwm_key_callbacks"
