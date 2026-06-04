package dev.junckes.knwm.core

import kotlinx.cinterop.toKString
import platform.posix.X_OK
import platform.posix._exit
import platform.posix.access
import platform.posix.chdir
import platform.posix.execlp
import platform.posix.fork
import platform.posix.getenv
import platform.posix.setsid

internal object ProcessLauncher {
    fun launch(command: String) {
        if (command.isBlank()) return

        val pid = fork()
        if (pid < 0) {
            println("knwm: failed to fork for command: $command")
            return
        }
        if (pid == 0) {
            setsid()
            homeDirectory()?.let { chdir(it) }
            execlp("sh", "sh", "-c", command, null)
            _exit(127)
        }
    }
}

internal fun firstAvailableProgram(candidates: List<String>): String? {
    return candidates.firstOrNull(::programExists)
}

internal fun programExists(program: String): Boolean {
    if (program.isBlank()) return false
    if (program.contains('/')) {
        return access(program, X_OK) == 0
    }

    return pathDirectories().any { directory ->
        access("$directory/$program", X_OK) == 0
    }
}

private fun pathDirectories(): List<String> {
    return getenv("PATH")
        ?.toKString()
        ?.split(':')
        ?.filter { it.isNotEmpty() }
        ?: emptyList()
}

private fun homeDirectory(): String? {
    return getenv("HOME")
        ?.toKString()
        ?.takeIf { it.isNotBlank() }
}
