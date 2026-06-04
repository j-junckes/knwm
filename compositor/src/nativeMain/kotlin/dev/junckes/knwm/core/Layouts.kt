package dev.junckes.knwm.core

internal data class LayoutPlacement(
    val view: View,
    val geometry: Rect,
)

internal object LayoutEngine {
    fun bsp(): BspLayoutTree {
        return BspLayoutTree()
    }
}

internal class BspLayoutTree {
    private var root: BspNode? = null

    fun add(
        view: View,
        area: Rect,
        cursor: Point?,
        fallbackTarget: View?,
    ) {
        val existingRoot = root
        if (existingRoot == null) {
            root = BspNode.Leaf(view)
            return
        }
        if (existingRoot.contains(view)) return

        val target = existingRoot.leafAt(area, cursor)
            ?: fallbackTarget?.let(existingRoot::leafFor)
            ?: existingRoot.lastLeaf()
        root = existingRoot.insert(
            target = target.view,
            view = view,
            area = area,
            cursor = cursor,
        ).node
    }

    fun remove(view: View) {
        root = root?.remove(view)
    }

    fun reconcile(
        views: List<View>,
        area: Rect,
        cursor: Point?,
        fallbackTarget: View?,
    ) {
        val allowedViews = views.toSet()
        root = root?.retain(allowedViews)
        views.forEach { view ->
            add(
                view = view,
                area = area,
                cursor = cursor,
                fallbackTarget = fallbackTarget,
            )
        }
    }

    fun arrange(area: Rect): List<LayoutPlacement> {
        if (area.width <= 0 || area.height <= 0) return emptyList()
        return root?.placements(area) ?: emptyList()
    }
}

private sealed class BspNode {
    abstract fun contains(view: View): Boolean
    abstract fun placements(area: Rect): List<LayoutPlacement>
    abstract fun insert(
        target: View,
        view: View,
        area: Rect,
        cursor: Point?,
    ): InsertResult
    abstract fun remove(view: View): BspNode?
    abstract fun retain(views: Set<View>): BspNode?
    abstract fun leafFor(view: View): Leaf?
    abstract fun lastLeaf(): Leaf

    fun leafAt(area: Rect, cursor: Point?): Leaf? {
        if (cursor == null || !area.contains(cursor)) return null
        return leafAtChecked(area, cursor)
    }

    protected abstract fun leafAtChecked(
        area: Rect,
        cursor: Point,
    ): Leaf

    data class Leaf(
        val view: View,
    ) : BspNode() {
        override fun contains(view: View): Boolean {
            return this.view == view
        }

        override fun placements(area: Rect): List<LayoutPlacement> {
            return listOf(LayoutPlacement(view, area))
        }

        override fun insert(
            target: View,
            view: View,
            area: Rect,
            cursor: Point?,
        ): InsertResult {
            if (this.view != target) {
                return InsertResult(this, inserted = false)
            }

            val axis = SplitAxis.forArea(area)
            val newFirst = axis.cursorInFirstHalf(area, cursor)
            val first = if (newFirst) Leaf(view) else this
            val second = if (newFirst) this else Leaf(view)
            return InsertResult(
                node = Split(
                    axis = axis,
                    first = first,
                    second = second,
                ),
                inserted = true,
            )
        }

        override fun remove(view: View): BspNode? {
            return if (this.view == view) null else this
        }

        override fun retain(views: Set<View>): BspNode? {
            return if (view in views) this else null
        }

        override fun leafFor(view: View): Leaf? {
            return if (this.view == view) this else null
        }

        override fun lastLeaf(): Leaf {
            return this
        }

        override fun leafAtChecked(area: Rect, cursor: Point): Leaf {
            return this
        }
    }

    data class Split(
        val axis: SplitAxis,
        val first: BspNode,
        val second: BspNode,
    ) : BspNode() {
        override fun contains(view: View): Boolean {
            return first.contains(view) || second.contains(view)
        }

        override fun placements(area: Rect): List<LayoutPlacement> {
            val (firstArea, secondArea) = axis.split(area)
            return first.placements(firstArea) + second.placements(secondArea)
        }

        override fun insert(
            target: View,
            view: View,
            area: Rect,
            cursor: Point?,
        ): InsertResult {
            val (firstArea, secondArea) = axis.split(area)

            val firstResult = first.insert(target, view, firstArea, cursor)
            if (firstResult.inserted) {
                return InsertResult(copy(first = firstResult.node), inserted = true)
            }

            val secondResult = second.insert(target, view, secondArea, cursor)
            if (secondResult.inserted) {
                return InsertResult(copy(second = secondResult.node), inserted = true)
            }

            return InsertResult(this, inserted = false)
        }

        override fun remove(view: View): BspNode? {
            val nextFirst = first.remove(view)
            val nextSecond = second.remove(view)
            return when {
                nextFirst == null -> nextSecond
                nextSecond == null -> nextFirst
                nextFirst === first && nextSecond === second -> this
                else -> copy(first = nextFirst, second = nextSecond)
            }
        }

        override fun retain(views: Set<View>): BspNode? {
            val nextFirst = first.retain(views)
            val nextSecond = second.retain(views)
            return when {
                nextFirst == null -> nextSecond
                nextSecond == null -> nextFirst
                else -> copy(first = nextFirst, second = nextSecond)
            }
        }

        override fun leafFor(view: View): Leaf? {
            return first.leafFor(view) ?: second.leafFor(view)
        }

        override fun lastLeaf(): Leaf {
            return second.lastLeaf()
        }

        override fun leafAtChecked(area: Rect, cursor: Point): Leaf {
            val (firstArea, secondArea) = axis.split(area)
            return if (firstArea.contains(cursor)) {
                first.leafAtChecked(firstArea, cursor)
            } else {
                second.leafAtChecked(secondArea, cursor)
            }
        }
    }
}

private data class InsertResult(
    val node: BspNode,
    val inserted: Boolean,
)

private enum class SplitAxis {
    Vertical,
    Horizontal;

    fun split(area: Rect): Pair<Rect, Rect> {
        return when (this) {
            Vertical -> {
                val firstWidth = area.width / 2
                Pair(
                    area.copy(width = firstWidth),
                    area.copy(
                        x = area.x + firstWidth,
                        width = area.width - firstWidth,
                    ),
                )
            }
            Horizontal -> {
                val firstHeight = area.height / 2
                Pair(
                    area.copy(height = firstHeight),
                    area.copy(
                        y = area.y + firstHeight,
                        height = area.height - firstHeight,
                    ),
                )
            }
        }
    }

    fun cursorInFirstHalf(
        area: Rect,
        cursor: Point?,
    ): Boolean {
        if (cursor == null) return false

        return when (this) {
            Vertical -> cursor.x < area.x + area.width / 2
            Horizontal -> cursor.y < area.y + area.height / 2
        }
    }

    companion object {
        fun forArea(area: Rect): SplitAxis {
            return if (area.width >= area.height) Vertical else Horizontal
        }
    }
}

private fun Rect.contains(point: Point): Boolean {
    return point.x >= x &&
        point.y >= y &&
        point.x < x + width &&
        point.y < y + height
}
