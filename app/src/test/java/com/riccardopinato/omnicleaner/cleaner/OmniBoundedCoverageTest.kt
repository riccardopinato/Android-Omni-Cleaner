package com.riccardopinato.omnicleaner.cleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniBoundedCoverageTest {
    @Test fun capInsideLastFolderIsPartialEvenWithoutPendingFolders() {
        val budget = OmniBoundedCoverage(400)
        for (index in 0 until 401) {
            budget.recordMatch(index, 401)
            if (budget.reachedLimit) break
        }
        assertEquals(400, budget.scannedCount)
        assertTrue(budget.hasUnvisitedWork(pendingFolders = false))
        assertEquals(OmniScanCoverageStatus.PARTIAL, budget.status(false, 0))
    }

    @Test fun exactCapAtLastChildDoesNotClaimUnvisitedWork() {
        val budget = OmniBoundedCoverage(400)
        for (index in 0 until 400) {
            budget.recordMatch(index, 400)
            if (budget.reachedLimit) break
        }
        assertEquals(400, budget.scannedCount)
        assertTrue(budget.reachedLimit)
        assertFalse(budget.hasUnvisitedWork(false))
        assertEquals(OmniScanCoverageStatus.COMPLETE, budget.status(false, 0))
    }

    @Test fun filteredPreviewCannotInferThatUnvisitedSiblingsDoNotMatch() {
        val budget = OmniBoundedCoverage(2)
        budget.recordMatch(1, 5)
        budget.recordMatch(3, 5)
        assertTrue(budget.reachedLimit)
        assertTrue(budget.hasUnvisitedWork(false))
        assertEquals(OmniScanCoverageStatus.PARTIAL, budget.status(false, 0))
    }

    @Test fun pendingFoldersAndUnreadableEntriesStayPartial() {
        val budget = OmniBoundedCoverage(2)
        budget.recordMatch(0, 1)
        budget.recordMatch(0, 1)
        assertEquals(OmniScanCoverageStatus.PARTIAL, budget.status(true, 0))
        assertEquals(OmniScanCoverageStatus.PARTIAL, budget.status(false, 1))
        assertEquals(OmniScanCoverageStatus.COMPLETE, budget.status(false, 0))
    }

    @Test fun fullyTraversedEmptySourceCanStillBeComplete() {
        val budget = OmniBoundedCoverage(2)
        assertFalse(budget.reachedLimit)
        assertEquals(0, budget.scannedCount)
        assertEquals(OmniScanCoverageStatus.COMPLETE, budget.status(false, 0))
    }
}
