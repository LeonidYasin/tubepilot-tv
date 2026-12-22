package com.tubepilot.tv

/**
 * Computes non-overlapping pixel bounding rectangles for displaying 1..4 browser/YouTube/AI
 * WebViews simultaneously inside the main workspace container.
 */
object SplitLayoutPlanner {
    data class PaneRect(
        val index: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    )

    fun computePanes(totalWidth: Int, totalHeight: Int, count: Int, gapPx: Int = 0): List<PaneRect> {
        val safeW = totalWidth.coerceAtLeast(1)
        val safeH = totalHeight.coerceAtLeast(1)
        val safeGap = gapPx.coerceAtLeast(0)
        val clamped = count.coerceIn(1, 4)

        if (clamped == 1) {
            return listOf(PaneRect(index = 0, left = 0, top = 0, width = safeW, height = safeH))
        }

        val portrait = safeH > (safeW * 1.15f)
        if (clamped == 2) {
            return if (!portrait) {
                val leftW = ((safeW - safeGap) / 2).coerceAtLeast(1)
                val rightX = leftW + safeGap
                val rightW = (safeW - rightX).coerceAtLeast(1)
                listOf(
                    PaneRect(0, 0, 0, leftW, safeH),
                    PaneRect(1, rightX, 0, rightW, safeH)
                )
            } else {
                val topH = ((safeH - safeGap) / 2).coerceAtLeast(1)
                val botY = topH + safeGap
                val botH = (safeH - botY).coerceAtLeast(1)
                listOf(
                    PaneRect(0, 0, 0, safeW, topH),
                    PaneRect(1, 0, botY, safeW, botH)
                )
            }
        }

        if (clamped == 3) {
            if (!portrait) {
                // Big main left pane + 2 stacked panes on the right
                val leftW = ((safeW - safeGap) / 2).coerceAtLeast(1)
                val rightX = leftW + safeGap
                val rightW = (safeW - rightX).coerceAtLeast(1)
                val topH = ((safeH - safeGap) / 2).coerceAtLeast(1)
                val botY = topH + safeGap
                val botH = (safeH - botY).coerceAtLeast(1)
                return listOf(
                    PaneRect(0, 0, 0, leftW, safeH),
                    PaneRect(1, rightX, 0, rightW, topH),
                    PaneRect(2, rightX, botY, rightW, botH)
                )
            } else {
                val topH = ((safeH - safeGap) / 2).coerceAtLeast(1)
                val botY = topH + safeGap
                val botH = (safeH - botY).coerceAtLeast(1)
                val leftW = ((safeW - safeGap) / 2).coerceAtLeast(1)
                val rightX = leftW + safeGap
                val rightW = (safeW - rightX).coerceAtLeast(1)
                return listOf(
                    PaneRect(0, 0, 0, safeW, topH),
                    PaneRect(1, 0, botY, leftW, botH),
                    PaneRect(2, rightX, botY, rightW, botH)
                )
            }
        }

        // 4 panes: crisp 2x2 grid
        val leftW = ((safeW - safeGap) / 2).coerceAtLeast(1)
        val rightX = leftW + safeGap
        val rightW = (safeW - rightX).coerceAtLeast(1)
        val topH = ((safeH - safeGap) / 2).coerceAtLeast(1)
        val botY = topH + safeGap
        val botH = (safeH - botY).coerceAtLeast(1)
        return listOf(
            PaneRect(0, 0, 0, leftW, topH),
            PaneRect(1, rightX, 0, rightW, topH),
            PaneRect(2, 0, botY, leftW, botH),
            PaneRect(3, rightX, botY, rightW, botH)
        )
    }

    /**
     * Resolves an ordered, duplicate-free list of up to 4 visible tab IDs starting from
     * active tab + available open tabs.
     */
    fun selectSplitTabIds(
        activeTabId: String,
        requestedIds: List<String>,
        availableIds: List<String>,
        targetCount: Int
    ): List<String> {
        val count = targetCount.coerceIn(1, 4)
        val valid = availableIds.distinct()
        if (valid.isEmpty()) return listOf(activeTabId)
        val out = mutableListOf<String>()
        requestedIds.forEach { id ->
            if (valid.contains(id) && !out.contains(id) && out.size < count) {
                out += id
            }
        }
        if (valid.contains(activeTabId) && !out.contains(activeTabId) && out.size < count) {
            out.add(0, activeTabId)
        }
        valid.forEach { id ->
            if (!out.contains(id) && out.size < count) {
                out += id
            }
        }
        return if (out.isEmpty()) listOf(valid.first()) else out.take(count)
    }
}
