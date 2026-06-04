package dev.junckes.knwm.core

import dev.junckes.knwm.wlr.WlrAllocator
import dev.junckes.knwm.wlr.WlrListener
import dev.junckes.knwm.wlr.WlrOutput
import dev.junckes.knwm.wlr.WlrOutputLayout
import dev.junckes.knwm.wlr.WlrRenderer
import dev.junckes.knwm.wlr.WlrScene
import dev.junckes.knwm.wlr.WlrSceneOutput

internal class OutputManager(
    private val allocator: WlrAllocator,
    private val renderer: WlrRenderer,
    private val outputLayout: WlrOutputLayout,
    private val scene: WlrScene,
    private val tags: TagRegistry,
) {
    private val outputs = mutableListOf<ManagedOutput>()
    private var focusedOutput: ManagedOutput? = null
    private val fallbackActiveTags = linkedSetOf(tags.defaultTag.id)
    var changed: (() -> Unit)? = null

    val isEmpty: Boolean
        get() = outputs.isEmpty()

    val activeTags: Set<TagId>
        get() = currentOutput()?.activeTags?.toSet() ?: fallbackActiveTags.toSet()

    val primaryActiveTag: TagId
        get() = currentOutput()?.activeTags?.firstOrNull()
            ?: fallbackActiveTags.firstOrNull()
            ?: tags.defaultTag.id

    val currentGeometry: Rect?
        get() {
            val output = currentOutput() ?: return null
            return fullGeometry(output)
        }

    val currentUsableGeometry: Rect?
        get() {
            val output = currentOutput() ?: return null
            return output.usableGeometry ?: fullGeometry(output)
        }

    val allOutputs: List<ManagedOutput>
        get() = outputs.toList()

    fun currentManagedOutput(): ManagedOutput? {
        return currentOutput()
    }

    fun managedFor(output: WlrOutput?): ManagedOutput? {
        if (output == null) return currentOutput()
        return outputs.firstOrNull { managed ->
            managed.output.handle == output.handle
        }
    }

    fun fullGeometry(output: ManagedOutput): Rect? {
        val box = outputLayout.getBox(output.output)
        return Rect(
            x = box.x,
            y = box.y,
            width = box.width,
            height = box.height,
        ).takeIf { it.width > 0 && it.height > 0 }
    }

    fun fullGeometryAt(point: Point): Rect? {
        outputs.forEach { output ->
            val geometry = fullGeometry(output) ?: return@forEach
            if (geometry.contains(point)) return geometry
        }
        return null
    }

    fun setUsableGeometry(output: ManagedOutput, geometry: Rect) {
        output.usableGeometry = geometry
    }

    fun resetUsableGeometry(output: ManagedOutput) {
        output.usableGeometry = null
    }

    fun handleNewOutput(output: WlrOutput) {
        println("knwm: new output")

        if (!output.initRender(allocator, renderer)) {
            println("knwm: failed to initialize output rendering")
            return
        }

        if (!output.enablePreferredModeIfAny()) {
            println("knwm: failed to enable output")
            return
        }

        outputLayout.addAuto(output)
        val sceneOutput = scene.createOutput(output)
        val managedOutput = ManagedOutput(
            output = output,
            sceneOutput = sceneOutput,
            activeTags = linkedSetOf(tags.defaultTag.id),
        )

        managedOutput.frameListener = output.listenFrame {
            handleOutputFrame(managedOutput)
        }

        managedOutput.destroyListener = output.listenDestroy {
            managedOutput.destroy()
            outputs -= managedOutput
            if (focusedOutput == managedOutput) {
                focusedOutput = outputs.firstOrNull()
            }
            changed?.invoke()
            println("knwm: output destroyed")
        }
        managedOutput.requestStateListener = output.listenRequestState { event ->
            if (!output.commitRequestedState(event)) {
                println("knwm: failed to commit requested output state")
                return@listenRequestState
            }
            changed?.invoke()
            output.scheduleFrame()
        }

        outputs += managedOutput
        if (focusedOutput == null) {
            focusedOutput = managedOutput
        }
        changed?.invoke()
        output.scheduleFrame()

        println("knwm: output ready")
    }

    fun viewTag(tagId: TagId): Boolean {
        if (!tags.contains(tagId)) return false

        val activeTags = currentOutput()?.activeTags ?: fallbackActiveTags
        activeTags.clear()
        activeTags += tagId
        scheduleFrames()
        return true
    }

    fun toggleTag(tagId: TagId): Boolean {
        if (!tags.contains(tagId)) return false

        val activeTags = currentOutput()?.activeTags ?: fallbackActiveTags
        if (tagId in activeTags) {
            if (activeTags.size > 1) {
                activeTags -= tagId
            }
        } else {
            activeTags += tagId
        }
        scheduleFrames()
        return true
    }

    fun refreshTags() {
        normalizeTags(fallbackActiveTags)
        outputs.forEach { output ->
            normalizeTags(output.activeTags)
        }
        scheduleFrames()
    }

    fun scheduleFrames() {
        outputs.forEach { output ->
            output.output.scheduleFrame()
        }
    }

    fun destroy() {
        outputs.asReversed().forEach { output ->
            output.destroy()
        }
        outputs.clear()
        focusedOutput = null
    }

    private fun handleOutputFrame(output: ManagedOutput) {
        if (!output.sceneOutput.commit()) {
            println("knwm: failed to commit scene output")
            return
        }

        output.sceneOutput.sendFrameDoneNow()
    }

    private fun currentOutput(): ManagedOutput? {
        return focusedOutput ?: outputs.firstOrNull()
    }

    private fun normalizeTags(activeTags: LinkedHashSet<TagId>) {
        activeTags.removeAll { tag -> !tags.contains(tag) }
        if (activeTags.isEmpty()) {
            activeTags += tags.defaultTag.id
        }
    }
}

private fun Rect.contains(point: Point): Boolean {
    return point.x >= x &&
        point.y >= y &&
        point.x < x + width &&
        point.y < y + height
}

internal class ManagedOutput(
    val output: WlrOutput,
    val sceneOutput: WlrSceneOutput,
    val activeTags: LinkedHashSet<TagId>,
) {
    var usableGeometry: Rect? = null
    var frameListener: WlrListener? = null
    var destroyListener: WlrListener? = null
    var requestStateListener: WlrListener? = null

    fun destroy() {
        frameListener?.remove()
        frameListener?.destroy()
        frameListener = null
        destroyListener?.remove()
        destroyListener?.destroy()
        destroyListener = null
        requestStateListener?.remove()
        requestStateListener?.destroy()
        requestStateListener = null
    }
}
