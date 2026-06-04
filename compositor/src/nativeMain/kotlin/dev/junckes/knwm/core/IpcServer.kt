package dev.junckes.knwm.core

import cnames.structs.wl_event_loop
import dev.junckes.knwm.bindings.wlroots.knwm_ipc_accept
import dev.junckes.knwm.bindings.wlroots.knwm_ipc_bind
import dev.junckes.knwm.wlr.WlFdEventSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.close
import platform.posix.read
import platform.posix.unlink
import platform.posix.write

internal class IpcServer private constructor(
    private val listenFd: Int,
    private val socketPath: String,
    private val source: WlFdEventSource,
    private val eventLoop: CPointer<wl_event_loop>,
    private val perform: (Action) -> Unit,
    private val reloadConfig: () -> Unit,
    private val quit: () -> Unit,
) {
    private val clients = mutableListOf<IpcClientConnection>()

    fun emit(
        name: String,
        message: String? = null,
    ) {
        val event = IpcEnvelope(
            type = "event",
            event = IpcEvent(
                name = name,
                message = message,
            ),
        )
        clients
            .filter { client -> client.subscribed }
            .forEach { client -> client.writeEnvelope(event) }
        clients.removeAll { client -> client.closed }
    }

    fun destroy() {
        clients.forEach { client -> client.destroy() }
        clients.clear()
        source.destroy()
        close(listenFd)
        unlink(socketPath)
    }

    private fun acceptClients() {
        while (true) {
            val clientFd = knwm_ipc_accept(listenFd)
            if (clientFd < 0) return

            val client = IpcClientConnection(
                fd = clientFd,
                eventLoop = eventLoop,
                handleRequest = ::handleRequest,
            )
            if (client.closed) continue

            clients += client
            emit(
                name = "client_connected",
                message = "IPC client connected",
            )
        }
    }

    private fun handleRequest(
        client: IpcClientConnection,
        request: IpcRequest,
    ) {
        when (request.method) {
            "dispatch" -> {
                val response = dispatch(request)
                client.writeResponse(response)
                client.closeAfterWrite()
            }
            "subscribe" -> {
                val response = dispatch(request)
                client.writeResponse(response)
                if (response.ok) {
                    client.subscribed = true
                    client.writeEnvelope(
                        IpcEnvelope(
                            type = "event",
                            event = IpcEvent(
                                name = "connected",
                                message = "connected to knwm IPC",
                            ),
                        ),
                    )
                } else {
                    client.closeAfterWrite()
                }
            }
            else -> {
                client.writeResponse(
                    IpcResponse(
                        ok = false,
                        message = "unknown IPC method '${request.method}'",
                    ),
                )
                client.closeAfterWrite()
            }
        }
    }

    private fun dispatch(request: IpcRequest): IpcResponse {
        val dispatch = KnwmIpc.dispatchFromRequest(request)
            ?: return IpcResponse(false, "missing or unknown action '${request.action}'")

        when (dispatch.action) {
            IpcAction.ReloadConfig -> {
                reloadConfig()
                emit("config_reloaded", "Lua config reloaded")
                return IpcResponse(true, "config reloaded", socketPath)
            }
            IpcAction.Quit -> {
                quit()
                return IpcResponse(true, "quit requested", socketPath)
            }
            IpcAction.Ping -> {
                return IpcResponse(true, "pong", socketPath)
            }
            else -> {
                val action = KnwmIpc.toCoreAction(dispatch)
                    ?: return IpcResponse(false, "action '${dispatch.action.wireName}' is missing required arguments")
                perform(action)
                emit("action_dispatched", dispatch.action.wireName)
                return IpcResponse(true, "dispatched ${dispatch.action.wireName}", socketPath)
            }
        }
    }

    companion object {
        fun create(
            eventLoop: CPointer<wl_event_loop>,
            waylandDisplay: String,
            perform: (Action) -> Unit,
            reloadConfig: () -> Unit,
            quit: () -> Unit,
        ): IpcServer? {
            KnwmIpc.ensureRuntimeDirectory()
            val socketPath = KnwmIpc.socketPathForWaylandDisplay(waylandDisplay)
            val listenFd = knwm_ipc_bind(socketPath)
            if (listenFd < 0) {
                println("knwm: failed to bind IPC socket at $socketPath")
                return null
            }

            var server: IpcServer? = null
            val source = WlFdEventSource.add(
                loop = eventLoop,
                fd = listenFd,
                mask = WL_EVENT_READABLE,
            ) { _, _ ->
                server?.acceptClients()
            }
            if (source == null) {
                close(listenFd)
                unlink(socketPath)
                println("knwm: failed to attach IPC socket to event loop")
                return null
            }

            server = IpcServer(
                listenFd = listenFd,
                socketPath = socketPath,
                source = source,
                eventLoop = eventLoop,
                perform = perform,
                reloadConfig = reloadConfig,
                quit = quit,
            )
            println("knwm: IPC socket at $socketPath")
            return server
        }
    }
}

private class IpcClientConnection(
    private val fd: Int,
    eventLoop: CPointer<wl_event_loop>,
    private val handleRequest: (IpcClientConnection, IpcRequest) -> Unit,
) {
    private val source = WlFdEventSource.add(
        loop = eventLoop,
        fd = fd,
        mask = WL_EVENT_READABLE,
    ) { _, _ ->
        readAvailable()
    }
    private var pending = ""
    var subscribed: Boolean = false
    var closed: Boolean = false
        private set

    init {
        if (source == null) {
            destroy()
        }
    }

    fun readAvailable() {
        if (closed) return

        val buffer = ByteArray(4096)
        while (true) {
            val bytesRead = buffer.usePinned { pinned ->
                read(fd, pinned.addressOf(0), buffer.size.toULong())
            }
            if (bytesRead <= 0) {
                if (bytesRead == 0L) destroy()
                return
            }

            pending += buffer.decodeToString(0, bytesRead.toInt())
            while (true) {
                val newline = pending.indexOf('\n')
                if (newline < 0) break

                val line = pending.substring(0, newline)
                pending = pending.substring(newline + 1)
                if (line.isBlank()) continue

                try {
                    handleRequest(
                        this,
                        KnwmIpc.json.decodeFromString(IpcRequest.serializer(), line),
                    )
                } catch (error: Throwable) {
                    writeResponse(
                        IpcResponse(
                            ok = false,
                            message = error.message ?: "invalid IPC request",
                        ),
                    )
                    closeAfterWrite()
                }
            }
        }
    }

    fun writeResponse(response: IpcResponse) {
        writeEnvelope(
            IpcEnvelope(
                type = "response",
                response = response,
            ),
        )
    }

    fun writeEnvelope(envelope: IpcEnvelope) {
        writeLine(
            KnwmIpc.json.encodeToString(
                IpcEnvelope.serializer(),
                envelope,
            ),
        )
    }

    fun closeAfterWrite() {
        if (!subscribed) destroy()
    }

    fun destroy() {
        if (closed) return
        closed = true
        source?.destroy()
        close(fd)
    }

    private fun writeLine(line: String) {
        if (closed) return

        val bytes = (line + "\n").encodeToByteArray()
        var written = 0
        while (written < bytes.size) {
            val result = bytes.usePinned { pinned ->
                write(fd, pinned.addressOf(written), (bytes.size - written).toULong())
            }
            if (result <= 0) {
                destroy()
                return
            }
            written += result.toInt()
        }
    }
}

private const val WL_EVENT_READABLE = 0x01u
