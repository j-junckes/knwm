package dev.junckes.knwm.core

import dev.junckes.knwm.bindings.wlroots.knwm_ipc_connect
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.posix.close
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.read
import platform.posix.write
import kotlinx.cinterop.toKString

enum class IpcAction(
    val wireName: String,
    val description: String,
) {
    FocusNext("focus_next", "Focus the next visible window."),
    CloseWindow("close_window", "Close the focused window, or a window by id."),
    ViewTag("view_tag", "Switch to a tag."),
    ToggleTag("toggle_tag", "Toggle a tag on the active output."),
    MoveToTag("move_to_tag", "Move the focused window, or a window by id, to a tag."),
    Spawn("spawn", "Launch a command through the compositor."),
    ReloadConfig("reload_config", "Reload the Lua configuration."),
    Quit("quit", "Stop the compositor."),
    Ping("ping", "Check that the compositor IPC server is reachable.");

    companion object {
        fun fromWireName(name: String): IpcAction? {
            return entries.firstOrNull { action -> action.wireName == name }
        }
    }
}

data class IpcDispatch(
    val action: IpcAction,
    val tag: String? = null,
    val window: String? = null,
    val command: String? = null,
)

class IpcException(message: String) : RuntimeException(message)

object KnwmIpc {
    const val ENV_SOCKET = "KNWM_IPC_SOCKET"
    const val DEFAULT_DIRECTORY = "knwm"

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun runtimeDirectory(): String {
        return getenv("XDG_RUNTIME_DIR")?.toKString()
            ?: "/tmp"
    }

    fun socketPathForWaylandDisplay(waylandDisplay: String): String {
        return "${runtimeDirectory()}/$DEFAULT_DIRECTORY/${sanitizeSocketName(waylandDisplay)}.sock"
    }

    fun defaultSocketPath(): String? {
        getenv(ENV_SOCKET)?.toKString()?.takeIf { it.isNotBlank() }?.let { path ->
            return path
        }
        return getenv("WAYLAND_DISPLAY")
            ?.toKString()
            ?.takeIf { it.isNotBlank() }
            ?.let(::socketPathForWaylandDisplay)
    }

    fun ensureRuntimeDirectory(): String? {
        val directory = "${runtimeDirectory()}/$DEFAULT_DIRECTORY"
        if (mkdir(directory, 448u) != 0) {
            // Existing directories are fine; bind will report path-specific failures later.
        }
        return directory
    }

    fun request(dispatch: IpcDispatch, subscribe: Boolean = false): IpcRequest {
        return IpcRequest(
            method = if (subscribe) "subscribe" else "dispatch",
            action = dispatch.action.wireName,
            tag = dispatch.tag,
            window = dispatch.window,
            command = dispatch.command,
        )
    }

    fun dispatchFromRequest(request: IpcRequest): IpcDispatch? {
        val action = request.action?.let(IpcAction::fromWireName) ?: return null
        return IpcDispatch(
            action = action,
            tag = request.tag,
            window = request.window,
            command = request.command,
        )
    }

    internal fun toCoreAction(dispatch: IpcDispatch): Action? {
        return when (dispatch.action) {
            IpcAction.FocusNext -> Action.FocusNext
            IpcAction.CloseWindow -> Action.CloseWindow(dispatch.window)
            IpcAction.ViewTag -> dispatch.tag?.let { Action.ViewTag(TagId(it)) }
            IpcAction.ToggleTag -> dispatch.tag?.let { Action.ToggleTag(TagId(it)) }
            IpcAction.MoveToTag -> dispatch.tag?.let { tag ->
                Action.MoveToTag(
                    tag = TagId(tag),
                    window = dispatch.window,
                )
            }
            IpcAction.Spawn -> dispatch.command?.let(Action::Spawn)
            IpcAction.ReloadConfig,
            IpcAction.Quit,
            IpcAction.Ping,
            -> null
        }
    }
}

class IpcClient(
    private val socketPath: String = KnwmIpc.defaultSocketPath()
        ?: throw IpcException("no IPC socket was provided and WAYLAND_DISPLAY is not set"),
) {
    fun request(
        dispatch: IpcDispatch,
    ): IpcResponse {
        val fd = connect()

        return try {
            writeRequest(fd, dispatch, subscribe = false)
            readOneResponse(fd)
        } finally {
            close(fd)
        }
    }

    fun subscribe(
        dispatch: IpcDispatch,
        responseHandler: (IpcResponse) -> Unit,
        eventHandler: (IpcEvent) -> Unit = {},
    ) {
        val fd = connect()

        try {
            writeRequest(fd, dispatch, subscribe = true)
            readStream(
                fd = fd,
                responseHandler = responseHandler,
                eventHandler = eventHandler,
            )
        } finally {
            close(fd)
        }
    }

    private fun connect(): Int {
        val fd = knwm_ipc_connect(socketPath)
        if (fd < 0) {
            throw IpcException("failed to connect to IPC socket at $socketPath")
        }
        return fd
    }

    private fun writeRequest(
        fd: Int,
        dispatch: IpcDispatch,
        subscribe: Boolean,
    ) {
        writeLine(
            fd = fd,
            line = KnwmIpc.json.encodeToString(
                IpcRequest.serializer(),
                KnwmIpc.request(dispatch, subscribe),
            ),
        )
    }

    private fun readOneResponse(fd: Int): IpcResponse {
        var response: IpcResponse? = null
        readStream(
            fd = fd,
            responseHandler = { next ->
                response = next
            },
            eventHandler = {},
            stopAfterResponse = true,
        )
        return response ?: throw IpcException("IPC server closed without a response")
    }

    private fun readStream(
        fd: Int,
        responseHandler: (IpcResponse) -> Unit,
        eventHandler: (IpcEvent) -> Unit,
        stopAfterResponse: Boolean = false,
    ) {
        val buffer = ByteArray(4096)
        var pending = ""

        while (true) {
            val bytesRead = buffer.usePinned { pinned ->
                read(fd, pinned.addressOf(0), buffer.size.toULong())
            }
            if (bytesRead <= 0) break

            pending += buffer.decodeToString(0, bytesRead.toInt())
            while (true) {
                val newline = pending.indexOf('\n')
                if (newline < 0) break

                val line = pending.substring(0, newline)
                pending = pending.substring(newline + 1)
                if (line.isBlank()) continue

                val envelope = KnwmIpc.json.decodeFromString(IpcEnvelope.serializer(), line)
                when (envelope.type) {
                    "response" -> {
                        envelope.response?.let(responseHandler)
                        if (stopAfterResponse) return
                    }
                    "event" -> envelope.event?.let(eventHandler)
                }
            }
        }
    }

    private fun writeLine(fd: Int, line: String) {
        val bytes = (line + "\n").encodeToByteArray()
        var written = 0
        while (written < bytes.size) {
            val result = bytes.usePinned { pinned ->
                write(fd, pinned.addressOf(written), (bytes.size - written).toULong())
            }
            if (result <= 0) {
                throw IpcException("failed to write IPC request")
            }
            written += result.toInt()
        }
    }
}

@Serializable
data class IpcRequest(
    val method: String,
    val action: String? = null,
    val tag: String? = null,
    val window: String? = null,
    val command: String? = null,
)

@Serializable
data class IpcResponse(
    val ok: Boolean,
    val message: String,
    val socket: String? = null,
)

@Serializable
data class IpcEvent(
    val name: String,
    val message: String? = null,
)

@Serializable
data class IpcEnvelope(
    val type: String,
    val response: IpcResponse? = null,
    val event: IpcEvent? = null,
)

private fun sanitizeSocketName(value: String): String {
    return value.map { character ->
        when {
            character.isLetterOrDigit() -> character
            character == '-' || character == '_' || character == '.' -> character
            else -> '_'
        }
    }.joinToString("")
}
