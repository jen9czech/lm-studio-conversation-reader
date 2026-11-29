package cz.jan.conversationreader

import org.junit.Assert.*
import org.junit.Test

class ReaderSearchTest {
    @Test fun matchesEveryOccurrenceCaseInsensitively() {
        assertEquals(listOf(0..4, 10..14, 17..21), matchRanges("Truck and truck, TRUCK!", "truck"))
        assertTrue(matchRanges("text", " ").isEmpty())
        assertTrue(matchRanges("text", "missing").isEmpty())
    }
}
