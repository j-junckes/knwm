package dev.junckes.knwm.wlr

import dev.junckes.knwm.bindings.wlroots.timespec as WlrTimespec
import dev.junckes.knwm.bindings.wlroots.wlr_scene_output_commit
import dev.junckes.knwm.bindings.wlroots.wlr_scene_output_send_frame_done
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime

class WlrSceneOutput(
    internal val handle: CPointer<dev.junckes.knwm.bindings.wlroots.wlr_scene_output>,
) {
    fun commit(): Boolean {
        return wlr_scene_output_commit(handle, null)
    }

    fun sendFrameDoneNow() = memScoped {
        val now = alloc<WlrTimespec>()
        clock_gettime(CLOCK_MONOTONIC, now.ptr.reinterpret())
        wlr_scene_output_send_frame_done(handle, now.ptr)
    }
}
