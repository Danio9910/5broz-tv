package com.fivebroz.android.player

/**
 * Pure geometry for the live multi-screen grid: where the active frame moves
 * with the remote arrows, and which tile a drag swaps with. Extracted from
 * LivePlayerActivity so the remote behaviour is unit-tested for every layout
 * (2/3/4 tiles, portrait and landscape) instead of only tried by hand.
 *
 * Layouts (must mirror TileGrid):
 *  - 2 tiles: side by side when wide, stacked when tall
 *  - 3 tiles wide: big tile 0 on one side, tiles 1+2 stacked on the other
 *  - 3 tiles tall: three stacked rows
 *  - 4 tiles: 2x2
 */
object TileNav {

    fun columns(n: Int, landscape: Boolean, expanded: Boolean = false): Int = when {
        expanded || n <= 1 -> 1
        n == 2 -> if (landscape) 2 else 1
        n == 3 -> if (landscape) 2 else 1
        else -> 2
    }

    /**
     * The tile the active frame lands on after one arrow press. Movement is
     * spatial and clamped at the edges (no wrap: wrapping on a TV grid loses
     * people). The 3-wide layout is not a plain grid — tile 0 spans both
     * rows — so it is handled explicitly.
     */
    fun move(n: Int, landscape: Boolean, active: Int, dx: Int, dy: Int): Int {
        if (n <= 1 || active !in 0 until n) return active
        if (n == 3 && landscape) {
            return when (active) {
                // Big tile: right/left (towards the stack) lands on the nearer
                // stacked tile; up/down stay (it already spans both rows).
                0 -> if (dx != 0) 1 else 0
                1 -> when {
                    dx != 0 -> 0
                    dy > 0 -> 2
                    else -> 1
                }
                else -> when {
                    dx != 0 -> 0
                    dy < 0 -> 1
                    else -> 2
                }
            }
        }
        val cols = columns(n, landscape)
        val rows = (n + cols - 1) / cols
        val col = (active % cols + dx).coerceIn(0, cols - 1)
        val row = (active / cols + dy).coerceIn(0, rows - 1)
        return (row * cols + col).coerceAtMost(n - 1)
    }

    /**
     * Which tile a drag on [active] swaps with, from the drag's dominant
     * direction, or -1 when there is no neighbour that way (edge of the grid,
     * or a drag too short to mean it). [thresholdPx] keeps taps and small
     * slips from rearranging the screens.
     */
    fun dragTarget(
        n: Int, landscape: Boolean, active: Int,
        dragX: Float, dragY: Float, thresholdPx: Float = 90f,
    ): Int {
        if (n <= 1 || active !in 0 until n) return -1
        val ax = kotlin.math.abs(dragX)
        val ay = kotlin.math.abs(dragY)
        if (maxOf(ax, ay) < thresholdPx) return -1
        // Same direction language as the remote: a rightward drag is
        // DPAD_RIGHT (+dx), a downward drag is DPAD_DOWN (+dy), so touch and
        // remote always agree on where a tile goes.
        val dx = if (ax >= ay) (if (dragX > 0) 1 else -1) else 0
        val dy = if (ay > ax) (if (dragY > 0) 1 else -1) else 0
        val target = move(n, landscape, active, dx, dy)
        return if (target == active) -1 else target
    }
}
