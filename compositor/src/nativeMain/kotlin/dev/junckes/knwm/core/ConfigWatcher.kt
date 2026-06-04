package dev.junckes.knwm.core

import cnames.structs.wl_event_loop
import dev.junckes.knwm.wlr.WlFdEventSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.linux.IN_ATTRIB
import platform.linux.IN_CLOSE_WRITE
import platform.linux.IN_CREATE
import platform.linux.IN_DELETE_SELF
import platform.linux.IN_MODIFY
import platform.linux.IN_MOVE_SELF
import platform.linux.IN_MOVED_TO
import platform.linux.inotify_add_watch
import platform.linux.inotify_init1
import platform.posix.O_CLOEXEC
import platform.posix.O_NONBLOCK
import platform.posix.close
import platform.posix.read

internal class ConfigWatcher private constructor(
    private val fd: Int,
    private val source: WlFdEventSource,
) {
    fun destroy() {
        source.destroy()
        close(fd)
    }

    companion object {
        fun create(
            eventLoop: CPointer<wl_event_loop>,
            path: String?,
            reload: () -> Unit,
        ): ConfigWatcher? {
            if (path == null) return null

            val fd = inotify_init1(O_NONBLOCK or O_CLOEXEC)
            if (fd < 0) {
                println("knwm: failed to create config watcher")
                return null
            }

            val fileWatch = inotify_add_watch(fd, path, CONFIG_FILE_WATCH_MASK)
            val directoryWatch = inotify_add_watch(fd, configDirectory(path), CONFIG_DIRECTORY_WATCH_MASK)
            if (fileWatch < 0 && directoryWatch < 0) {
                println("knwm: failed to watch Lua config at $path")
                close(fd)
                return null
            }

            val source = WlFdEventSource.add(
                loop = eventLoop,
                fd = fd,
                mask = WL_EVENT_READABLE,
            ) { eventFd, _ ->
                drainInotify(eventFd)
                reload()
            }
            if (source == null) {
                println("knwm: failed to attach config watcher to event loop")
                close(fd)
                return null
            }

            println("knwm: watching Lua config at $path")
            return ConfigWatcher(fd, source)
        }

        private fun drainInotify(fd: Int) {
            val buffer = ByteArray(4096)
            while (true) {
                val bytesRead = buffer.usePinned { pinned ->
                    read(fd, pinned.addressOf(0), buffer.size.toULong())
                }
                if (bytesRead <= 0) return
            }
        }
    }
}

private const val WL_EVENT_READABLE = 0x01u
private val CONFIG_FILE_WATCH_MASK = (IN_CLOSE_WRITE or
    IN_MODIFY or
    IN_ATTRIB or
    IN_DELETE_SELF or
    IN_MOVE_SELF).toUInt()
private val CONFIG_DIRECTORY_WATCH_MASK = (IN_CLOSE_WRITE or
    IN_MODIFY or
    IN_ATTRIB or
    IN_CREATE or
    IN_MOVED_TO).toUInt()

private fun configDirectory(path: String): String {
    return path.substringBeforeLast('/', ".")
}
