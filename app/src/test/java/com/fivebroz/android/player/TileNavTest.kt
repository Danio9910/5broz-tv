package com.fivebroz.android.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Remote arrows + drag-swap geometry for every multi-screen layout. */
class TileNavTest {

    @Test fun twoWide() {
        assertEquals(1, TileNav.move(2, true, 0, 1, 0))
        assertEquals(0, TileNav.move(2, true, 1, -1, 0))
        assertEquals(0, TileNav.move(2, true, 0, -1, 0)) // clamped, no wrap
        assertEquals(1, TileNav.move(2, true, 1, 1, 0))
        assertEquals(0, TileNav.move(2, true, 0, 0, 1)) // one row: up/down stay
    }

    @Test fun twoTall() {
        assertEquals(1, TileNav.move(2, false, 0, 0, 1))
        assertEquals(0, TileNav.move(2, false, 1, 0, -1))
        assertEquals(0, TileNav.move(2, false, 0, 1, 0)) // one column
    }

    @Test fun threeWideBigTile() {
        // Tile 0 spans both rows beside the 1/2 stack.
        assertEquals(1, TileNav.move(3, true, 0, 1, 0))
        assertEquals(1, TileNav.move(3, true, 0, -1, 0))
        assertEquals(0, TileNav.move(3, true, 0, 0, 1))
        assertEquals(2, TileNav.move(3, true, 1, 0, 1))
        assertEquals(1, TileNav.move(3, true, 2, 0, -1))
        assertEquals(0, TileNav.move(3, true, 1, 1, 0))
        assertEquals(0, TileNav.move(3, true, 2, -1, 0))
        assertEquals(2, TileNav.move(3, true, 2, 0, 1)) // clamped
    }

    @Test fun threeTall() {
        assertEquals(1, TileNav.move(3, false, 0, 0, 1))
        assertEquals(2, TileNav.move(3, false, 1, 0, 1))
        assertEquals(2, TileNav.move(3, false, 2, 0, 1))
        assertEquals(0, TileNav.move(3, false, 1, 0, -1))
    }

    @Test fun fourGrid() {
        assertEquals(1, TileNav.move(4, true, 0, 1, 0))
        assertEquals(2, TileNav.move(4, true, 0, 0, 1))
        assertEquals(3, TileNav.move(4, true, 1, 0, 1))
        assertEquals(2, TileNav.move(4, true, 3, -1, 0))
        assertEquals(1, TileNav.move(4, true, 3, 0, -1))
        assertEquals(3, TileNav.move(4, true, 3, 1, 1)) // corner clamps
        assertEquals(0, TileNav.move(4, false, 0, -1, -1))
    }

    @Test fun singleAndInvalid() {
        assertEquals(0, TileNav.move(1, true, 0, 1, 1))
        assertEquals(5, TileNav.move(4, true, 5, 1, 0))
    }

    @Test fun dragSwapTargets() {
        // Rightward drag on tile 0 of 2-wide swaps with tile 1.
        assertEquals(1, TileNav.dragTarget(2, true, 0, 200f, 10f))
        // Leftward from the left edge: no neighbour, no swap.
        assertEquals(-1, TileNav.dragTarget(2, true, 0, -200f, 0f))
        // Downward in 4-grid: 0 -> 2, 1 -> 3.
        assertEquals(2, TileNav.dragTarget(4, true, 0, 0f, 200f))
        assertEquals(3, TileNav.dragTarget(4, true, 1, 10f, 200f))
        // Short drag is a slip, not a swap.
        assertEquals(-1, TileNav.dragTarget(4, true, 0, 40f, 10f))
        // Dominant axis wins.
        assertEquals(1, TileNav.dragTarget(4, true, 0, 220f, 120f))
        // Single screen never swaps.
        assertEquals(-1, TileNav.dragTarget(1, true, 0, 300f, 0f))
    }
}
