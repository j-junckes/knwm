package dev.junckes.knwm.core

internal data class TagId(
    val value: String,
)

internal enum class LayoutKind {
    Floating,
    Bsp,
}

internal enum class FocusMode {
    Click,
    Hover,
}

internal class Tag(
    val id: TagId,
    val name: String,
    var layout: LayoutKind = LayoutKind.Floating,
    var focus: FocusMode = FocusMode.Click,
)

internal class TagRegistry private constructor(
    tags: List<Tag>,
) {
    private val tagOrder = tags.toMutableList()

    val all: List<Tag>
        get() = tagOrder.toList()

    val defaultTag: Tag
        get() = tagOrder.first()

    fun replaceFrom(config: KnwmConfig) {
        val replacement = from(config)
        tagOrder.clear()
        tagOrder += replacement.all
    }

    fun tag(id: TagId): Tag? {
        return tagOrder.firstOrNull { tag -> tag.id == id }
    }

    fun layoutFor(id: TagId): LayoutKind? {
        return tag(id)?.layout
    }

    fun focusModeFor(id: TagId): FocusMode? {
        return tag(id)?.focus
    }

    fun contains(id: TagId): Boolean {
        return tag(id) != null
    }

    fun isVisible(
        view: View,
        visibleTags: Set<TagId>,
    ): Boolean {
        return view.tags.any { tag -> tag in visibleTags }
    }

    companion object {
        fun from(config: KnwmConfig): TagRegistry {
            val configuredTags = config.tags.ifEmpty { KnwmConfig().tags }
            return TagRegistry(
                configuredTags.map { tag ->
                    Tag(
                        id = TagId(tag.name),
                        name = tag.name,
                        layout = tag.layout,
                        focus = tag.focus,
                    )
                },
            )
        }

        fun default(): TagRegistry {
            return from(DefaultConfigProvider.load())
        }
    }
}
