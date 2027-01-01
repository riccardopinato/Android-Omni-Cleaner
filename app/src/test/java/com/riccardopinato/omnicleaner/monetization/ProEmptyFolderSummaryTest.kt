package com.riccardopinato.omnicleaner.monetization

import com.riccardopinato.omnicleaner.cleaner.EmptyFolderCleanupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ProEmptyFolderSummaryTest {
    private fun render(removed: Int, rejected: Int): String {
        val calls = mutableListOf<Pair<Int, Int>>()
        val message = proEmptyFolderSummary(EmptyFolderCleanupResult(removed, rejected)) { r, f ->
            calls += r to f
            "removed=$r;rejected=$f"
        }
        assertEquals(listOf(removed to rejected), calls)
        return message
    }

    @Test
    fun allRejectedIsDistinctFromNoFolderAttempt() {
        val none = render(0, 0)
        val blocked = render(0, 3)
        assertEquals("removed=0;rejected=3", blocked)
        assertNotEquals(none, blocked)
    }

    @Test
    fun partialFolderCleanupReportsBothOutcomesAndPreservesCompleteResult() {
        val partial = render(2, 1)
        val successful = render(2, 0)
        assertEquals("removed=2;rejected=1", partial)
        assertEquals("removed=2;rejected=0", successful)
        assertNotEquals(successful, partial)
    }
}
