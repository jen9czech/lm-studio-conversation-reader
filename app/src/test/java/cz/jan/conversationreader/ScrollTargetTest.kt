package cz.jan.conversationreader

import org.junit.Assert.*
import org.junit.Test

class ScrollTargetTest {
    private fun target(sizes: List<Int>, viewport: Int, fraction: Float): ScrollTarget =
        ScrollExtentIndex().apply { update(sizes.size, 0, 0, sizes.mapIndexed { index, size -> index to size }) }.target(fraction, viewport)

    @Test fun seeksWithinOneLongReply() {
        assertEquals(ScrollTarget(0, 4500), target(listOf(10000), 1000, .5f))
    }
    @Test fun seeksPastPromptIntoLongReply() {
        assertEquals(ScrollTarget(1, 4500), target(listOf(100, 10000), 1000, 4600f / 9100f))
    }
    @Test fun handlesEmptyCollapsedAndEndPositions() {
        assertEquals(ScrollTarget(0, 0), target(emptyList(), 500, .5f))
        assertEquals(ScrollTarget(2, Int.MAX_VALUE), target(listOf(100, 0, 0), 500, 1f))
        assertEquals(ScrollTarget(0, 0), target(listOf(100), 500, 0f))
    }
}
