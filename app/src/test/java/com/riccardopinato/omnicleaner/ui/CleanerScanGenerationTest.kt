package com.riccardopinato.omnicleaner.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CleanerScanGenerationTest {
    @Test fun delayedProgressAndPhaseFromReplacedScanLeaveCurrentStateUntouched() {
        var generation = 10L
        var state = CleanerUiState(hasBroadAccess = true, scanning = true, currentOperation = "old", indexedFilesChecked = 7)
        val oldGeneration = generation
        val pendingProgress = { state = state.updateIfCurrentScan(generation, oldGeneration) { it.copy(indexedFilesChecked = 512) } }
        val pendingPhase = { state = state.updateIfCurrentScan(generation, oldGeneration) { it.copy(currentOperation = "old benchmark", indexedFilesChecked = 0) } }
        generation++
        val replacement = CleanerUiState(hasBroadAccess = true, scanning = true, currentOperation = "new scan", indexedFilesChecked = 21)
        state = replacement
        pendingProgress()
        pendingPhase()
        assertSame(replacement, state)
        state = state.updateIfCurrentScan(generation, generation) { it.copy(indexedFilesChecked = 42) }
        assertEquals(42, state.indexedFilesChecked)
        assertEquals("new scan", state.currentOperation)
    }

    @Test fun delayedErrorFromReplacedOrCancelledScanCannotPoisonCurrentResult() {
        val replacement = CleanerUiState(hasBroadAccess = true, scanning = true, currentOperation = "new")
        val stale = replacement.updateIfCurrentScan(22L, 21L) { it.copy(error = "old error") }
        assertSame(replacement, stale)
        val activeError = replacement.updateIfCurrentScan(22L, 22L) { it.copy(error = "current error") }
        assertEquals("current error", activeError.error)
        val cancelled = replacement.copy(scanning = false, currentOperation = null)
        assertSame(cancelled, cancelled.updateIfCurrentScan(22L, 22L) { it.copy(error = "late error") })
    }
}
