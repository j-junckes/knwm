package dev.junckes.knwm

import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.CoreCliktCommand
import com.github.ajalt.clikt.core.CoreNoOpCliktCommand
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import dev.junckes.knwm.core.Compositor
import dev.junckes.knwm.core.CompositorOptions
import dev.junckes.knwm.core.IpcAction
import dev.junckes.knwm.core.IpcClient
import dev.junckes.knwm.core.IpcDispatch
import dev.junckes.knwm.core.IpcException
import dev.junckes.knwm.core.IpcResponse
import dev.junckes.knwm.core.KnwmIpc
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val root = KnwmCommand()
    root
        .subcommands(RunCommand(root), IpcCommand())
        .main(defaultToRun(args))
}

private class KnwmCommand : CoreNoOpCliktCommand(
    name = "knwm",
) {
    val configPath by option(
        "-c",
        "--config",
        help = "Path to the Lua config file to load instead of \$XDG_CONFIG_HOME/knwm/main.lua.",
    )

    override fun help(context: Context): String {
        return "Start a new knwm Wayland session, or use a subcommand."
    }
}

private class RunCommand(
    private val root: KnwmCommand,
) : CoreCliktCommand(
    name = "run",
) {
    private val runConfigPath by option(
        "-c",
        "--config",
        help = "Path to the Lua config file to load instead of \$XDG_CONFIG_HOME/knwm/main.lua.",
    )

    override fun help(context: Context): String {
        return "Start a new knwm Wayland session."
    }

    override fun run() {
        Compositor(
            CompositorOptions(
                configPath = runConfigPath ?: root.configPath,
            ),
        ).run()
    }
}

private class IpcCommand : CoreCliktCommand(
    name = "ipc",
) {
    private val socketPath by option(
        "--socket",
        help = "Path to the IPC socket. Defaults to \$KNWM_IPC_SOCKET or \$XDG_RUNTIME_DIR/knwm/\$WAYLAND_DISPLAY.sock.",
    )
    private val subscribe by option(
        "--subscribe",
        help = "Keep the connection open and print events after the response.",
    ).flag(default = false)
    private val actionName by argument(
        name = "action",
        help = "Action to call. Run 'knwm ipc --help' to list actions.",
    )
    private val value by argument(
        name = "value",
        help = "Tag for tag actions, command for spawn, or optional window id for close_window.",
    ).optional()
    private val window by option(
        "--window",
        help = "Window id for close_window or move_to_tag. Defaults to the focused window.",
    )

    override fun help(context: Context): String {
        return buildString {
            appendLine("Call a dispatcher/action on the running compositor.")
            appendLine()
            appendLine("Actions:")
            IpcAction.entries.forEach { action ->
                appendLine("  ${action.wireName.padEnd(13)} ${action.description}")
            }
            appendLine()
            appendLine("Examples:")
            appendLine("  knwm ipc ping")
            appendLine("  knwm ipc focus_next")
            appendLine("  knwm ipc view_tag 2")
            appendLine("  knwm ipc move_to_tag 3 --window 7")
            appendLine("  knwm ipc spawn 'foot --working-directory ~'")
            appendLine("  knwm ipc --subscribe ping")
        }
    }

    override fun run() {
        val dispatch = parseDispatch()

        try {
            val client = socketPath?.let(::IpcClient) ?: IpcClient()
            if (subscribe) {
                client.subscribe(
                    dispatch = dispatch,
                    responseHandler = ::printResponse,
                ) { event ->
                    println("event ${event.name}${event.message?.let { ": $it" } ?: ""}")
                }
            } else {
                printResponse(client.request(dispatch))
            }
        } catch (error: IpcException) {
            println(error.message ?: "IPC request failed")
            exitProcess(1)
        }
    }

    private fun printResponse(response: IpcResponse) {
        println(response.message)
        if (!response.ok) exitProcess(1)
    }

    private fun parseDispatch(): IpcDispatch {
        val action = IpcAction.fromWireName(actionName)
            ?: throw UsageError("unknown IPC action '$actionName'")

        return when (action) {
            IpcAction.FocusNext,
            IpcAction.ReloadConfig,
            IpcAction.Quit,
            IpcAction.Ping,
            -> IpcDispatch(action)
            IpcAction.CloseWindow -> IpcDispatch(
                action = action,
                window = window ?: value,
            )
            IpcAction.ViewTag,
            IpcAction.ToggleTag,
            -> IpcDispatch(
                action = action,
                tag = value ?: throw UsageError("${action.wireName} requires a tag value"),
            )
            IpcAction.MoveToTag -> IpcDispatch(
                action = action,
                tag = value ?: throw UsageError("move_to_tag requires a tag value"),
                window = window,
            )
            IpcAction.Spawn -> IpcDispatch(
                action = action,
                command = value ?: throw UsageError("spawn requires a command value"),
            )
        }
    }
}

private fun defaultToRun(args: Array<String>): Array<String> {
    if (args.isEmpty()) return arrayOf("run")

    if (args.any { arg -> arg == "run" || arg == "ipc" || arg == "-h" || arg == "--help" }) {
        return args
    }

    return arrayOf(*args, "run")
}
