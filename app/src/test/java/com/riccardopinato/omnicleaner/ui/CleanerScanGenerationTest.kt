package com.riccardopinato.omnicleaner.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.riccardopinato.omnicleaner.cleaner.BigFileItem
import com.riccardopinato.omnicleaner.cleaner.BigFileSizeFilter
import com.riccardopinato.omnicleaner.cleaner.FileInventory
import com.riccardopinato.omnicleaner.cleaner.FileScanner
import com.riccardopinato.omnicleaner.cleaner.IndexedFile
import com.riccardopinato.omnicleaner.cleaner.DuplicateGroup
import com.riccardopinato.omnicleaner.cleaner.FolderItem
import com.riccardopinato.omnicleaner.cleaner.FolderStatus
import com.riccardopinato.omnicleaner.cleaner.ThresholdUnit
import java.io.File
import org.junit.Test

class CleanerScanGenerationTest {
    private val folder = FolderItem(File("/fixture/folder"), "folder", "/fixture/folder",
        "folder", 1024L, FolderStatus.BELOW_THRESHOLD, fileCount = 1, subfolderCount = 0)

    @Test fun changedEffectiveThresholdDropsOnlyStaleFolderResult() {
        val state = CleanerUiState(hasBroadAccess = true, thresholdValue = "1",
            thresholdUnit = ThresholdUnit.MB, foldersScanned = true, folders = listOf(folder),
            duplicatesScanned = true, bigFilesScanned = true)
        val equivalent = state.withFolderThreshold("1024", ThresholdUnit.KB)
        assertTrue(equivalent.foldersScanned)
        assertEquals(listOf(folder), equivalent.folders)
        val changed = equivalent.withFolderThreshold("1", ThresholdUnit.BYTES)
        assertFalse(changed.foldersScanned)
        assertTrue(changed.folders.isEmpty())
        assertTrue(changed.duplicatesScanned && changed.bigFilesScanned)
        val zero = changed.withFolderThreshold("0", ThresholdUnit.KB)
        assertTrue(zero.copy(folders = listOf(folder), foldersScanned = true)
            .withFolderThreshold("", ThresholdUnit.MB).foldersScanned)
    }

    @Test fun folderCompletionRequiresMatchingThresholdGenerationAndAccess() {
        val active = CleanerUiState(hasBroadAccess = true, scanning = true)
        val captured = active.folderThresholdBytes
        val changed = active.withFolderThreshold("1", ThresholdUnit.KB)
        assertSame(changed, changed.updateIfCurrentFolderScan(8L, 8L, captured, listOf(folder)))
        assertSame(active, active.updateIfCurrentFolderScan(9L, 8L, captured, listOf(folder)))
        val cancelled = active.copy(scanning = false)
        assertSame(cancelled, cancelled.updateIfCurrentFolderScan(8L, 8L, captured, listOf(folder)))
        val revoked = active.copy(hasBroadAccess = false)
        assertSame(revoked, revoked.updateIfCurrentFolderScan(8L, 8L, captured, listOf(folder)))
        val matching = active.updateIfCurrentFolderScan(8L, 8L, captured, listOf(folder))
        assertTrue(matching.foldersScanned)
        assertEquals(listOf(folder), matching.folders)
        assertTrue(changed.withFolderThreshold("10", ThresholdUnit.MB)
            .updateIfCurrentFolderScan(8L, 8L, captured, listOf(folder)).foldersScanned)
    }

    @Test fun historicalHydrationCannotPublishWrongScopeOrReplaceFreshResults() {
        val active = CleanerUiState(hasBroadAccess = true)
        val captured = active.folderThresholdBytes
        val changed = active.withFolderThreshold("1", ThresholdUnit.BYTES)
        assertSame(changed, changed.withHistoricalFoldersIfMatching(captured, listOf(folder)))
        val scanning = active.copy(scanning = true)
        assertSame(scanning, scanning.withHistoricalFoldersIfMatching(captured, listOf(folder)))
        val revoked = active.copy(hasBroadAccess = false)
        assertSame(revoked, revoked.withHistoricalFoldersIfMatching(captured, listOf(folder)))
        val fresh = active.copy(foldersScanned = true)
        assertSame(fresh, fresh.withHistoricalFoldersIfMatching(captured, listOf(folder)))
        val hydrated = active.withHistoricalFoldersIfMatching(captured, listOf(folder))
        assertTrue(hydrated.foldersScanned)
        assertEquals(listOf(folder), hydrated.folders)
    }

    @Test fun historicalProjectionFiltersBeforeBoundedResultsAndUsesCapturedSize() {
        val megabyte = 1024L * 1024L
        val biggerNonMatching = (1..500).map { n ->
            IndexedFile(File("/fixture/photo$n.jpg"), 600L * megabyte, 0L)
        }
        val wanted = IndexedFile(File("/fixture/report.pdf"), 200L * megabyte, 0L)
        val belowThreshold = IndexedFile(File("/fixture/small.pdf"), 20L * megabyte, 0L)
        val inventory = FileInventory(biggerNonMatching + wanted + belowThreshold, 0, 0)
        val active = CleanerUiState(hasBroadAccess = true, fileExtensionFilter = "pdf")
        val captured = active.historicalLargeFileScope()
        val scanner = FileScanner()
        // The old unscoped projection reaches the cap before seeing any PDF.
        assertFalse(scanner.findBigFiles(inventory, minimumBytes = captured.minimumBytes)
            .any { it.extension == "pdf" })

        val projected = captured.project(scanner, inventory)
        assertEquals(listOf("report.pdf"), projected.map { it.name })
        val hydrated = active.withHistoricalBigFilesIfMatching(captured, projected)
        assertTrue(hydrated.bigFilesScanned)
        assertEquals("pdf", hydrated.bigFilesScanExtension)
        assertEquals(projected, hydrated.visibleBigFiles)
        assertFalse(hydrated.withFileExtensionFilter(null).bigFilesScanned)
    }

    @Test fun historicalLargeFilesRejectChangedScopeOrFreshResult() {
        val active = CleanerUiState(hasBroadAccess = true, fileExtensionFilter = "pdf")
        val captured = active.historicalLargeFileScope()
        val file = BigFileItem(File("/fixture/report.pdf"), "report.pdf", "/fixture/report.pdf",
            "report.pdf", 200L * 1024L * 1024L, 0L, "pdf", false)
        val result = listOf(file)
        val changedExtension = active.withFileExtensionFilter("jpg")
        val changedSize = active.withBigFileSizeFilter(BigFileSizeFilter.SIZE_500MB)
        val scanning = active.copy(scanning = true)
        val revoked = active.copy(hasBroadAccess = false)
        val fresh = active.copy(bigFilesScanned = true, bigFilesScanExtension = "pdf")
        for (ineligible in listOf(changedExtension, changedSize, scanning, revoked, fresh)) {
            assertSame(ineligible, ineligible.withHistoricalBigFilesIfMatching(captured, result))
        }
        assertEquals(result, changedExtension.withFileExtensionFilter("pdf")
            .withHistoricalBigFilesIfMatching(captured, result).bigFiles)
        assertEquals(emptyList<BigFileItem>(), active.withHistoricalBigFilesIfMatching(captured, emptyList()).bigFiles)
        assertTrue(active.withHistoricalBigFilesIfMatching(captured, emptyList()).bigFilesScanned)
    }

    @Test fun changingSizeImmediatelyClearsOnlyOldLargeFileScope() {
        val file = BigFileItem(File("/fixture/report.pdf"), "report.pdf", "/fixture/report.pdf",
            "report.pdf", 200L * 1024L * 1024L, 0L, "pdf", false)
        val active = CleanerUiState(hasBroadAccess = true, fileExtensionFilter = "pdf",
            bigFilesScanExtension = "pdf", bigFilesScanned = true, bigFiles = listOf(file),
            foldersScanned = true, folders = listOf(folder), duplicatesScanned = true)
        val same = active.withBigFileSizeFilter(BigFileSizeFilter.SIZE_100MB)
        assertEquals(listOf(file), same.bigFiles)
        assertTrue(same.bigFilesScanned)
        val changed = active.withBigFileSizeFilter(BigFileSizeFilter.SIZE_500MB)
        assertTrue(changed.bigFiles.isEmpty())
        assertFalse(changed.bigFilesScanned)
        assertEquals("pdf", changed.fileExtensionFilter)
        assertEquals(listOf(folder), changed.folders)
        assertTrue(changed.foldersScanned && changed.duplicatesScanned)
    }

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
    @Test fun previousExtensionCannotPublishPartialOrCompleteResultsAfterFilterChanges() {
        val group = DuplicateGroup("old", 10L, emptyList())
        val scanning = CleanerUiState(
            hasBroadAccess = true,
            scanning = true,
            fileExtensionFilter = "jpg",
            duplicateScanExtension = "jpg",
            duplicatePreviewGroups = listOf(group),
        )
        val changed = scanning.withFileExtensionFilter(null)
        assertTrue(changed.duplicatePreviewGroups.isEmpty())
        val stale = changed.updateIfCurrentExtensionScan(4L, 4L, "jpg") {
            it.copy(duplicates = listOf(group), duplicatesScanned = true, duplicatePreviewGroups = listOf(group))
        }
        assertSame(changed, stale)
        assertFalse(stale.duplicatesScanned)
        val current = changed.updateIfCurrentExtensionScan(4L, 4L, null) {
            it.copy(duplicates = listOf(group), duplicatesScanned = true)
        }
        assertTrue(current.duplicatesScanned)
    }

    @Test fun changingCompletedFilterClearsOldResultsAndNormalizesExtension() {
        val file = BigFileItem(File("/fixture/photo.jpg"), "photo.jpg", "/fixture/photo.jpg",
            "photo.jpg", 100L, 0L, "jpg", true)
        val group = DuplicateGroup("old", 10L, emptyList())
        val scanned = CleanerUiState(
            hasBroadAccess = true,
            fileExtensionFilter = "jpg",
            bigFilesScanExtension = "jpg",
            duplicateScanExtension = "jpg",
            bigFilesScanned = true,
            duplicatesScanned = true,
            bigFiles = listOf(file),
            duplicates = listOf(group),
        )
        val changed = scanned.withFileExtensionFilter(" .PDF ")
        assertEquals("pdf", changed.fileExtensionFilter)
        assertFalse(changed.bigFilesScanned)
        assertFalse(changed.duplicatesScanned)
        assertTrue(changed.bigFiles.isEmpty())
        assertTrue(changed.duplicates.isEmpty())
        val running = changed.copy(scanning = true)
        assertSame(running, running.updateIfCurrentExtensionScan(5L, 5L, "jpg") {
            it.copy(bigFilesScanned = true, bigFiles = listOf(file))
        })
        val current = running.updateIfCurrentExtensionScan(5L, 5L, "pdf") {
            it.copy(bigFilesScanned = true, bigFiles = emptyList())
        }
        assertTrue(current.bigFilesScanned)
        assertTrue(current.bigFiles.isEmpty())
    }

    @Test fun resumedDuplicateRequestInvalidatesCompletedLargeFileResultsFromAnotherFilter() {
        val file = BigFileItem(File("/fixture/photo.jpg"), "photo.jpg", "/fixture/photo.jpg",
            "photo.jpg", 100L, 0L, "jpg", true)
        val state = CleanerUiState(
            hasBroadAccess = true,
            fileExtensionFilter = "jpg",
            bigFilesScanExtension = "jpg",
            bigFilesScanned = true,
            bigFiles = listOf(file),
        )
        val pending = PendingDuplicateScan("/fixture", "pdf", DuplicateScanMode.REFRESH_INVENTORY)
        val resumed = state.withResumedDuplicateScanScope(pending)
        assertEquals("pdf", resumed.fileExtensionFilter)
        assertEquals(DuplicateScanMode.REFRESH_INVENTORY, resumed.duplicateScanMode)
        assertFalse(resumed.bigFilesScanned)
        assertTrue(resumed.bigFiles.isEmpty())
        val sameScope = state.withResumedDuplicateScanScope(pending.copy(extension = "jpg"))
        assertTrue(sameScope.bigFilesScanned)
        assertEquals(listOf(file), sameScope.bigFiles)
    }

    @Test fun matchingFilterStillRequiresLiveGenerationAndCapability() {
        val active = CleanerUiState(hasBroadAccess = true, scanning = true, fileExtensionFilter = "pdf")
        val update: (CleanerUiState) -> CleanerUiState = { it.copy(bigFilesScanned = true) }
        assertSame(active, active.updateIfCurrentExtensionScan(8L, 7L, "pdf", update))
        val cancelled = active.copy(scanning = false)
        assertSame(cancelled, cancelled.updateIfCurrentExtensionScan(8L, 8L, "pdf", update))
        val revoked = active.copy(hasBroadAccess = false)
        assertSame(revoked, revoked.updateIfCurrentExtensionScan(8L, 8L, "pdf", update))
        assertTrue(active.updateIfCurrentExtensionScan(8L, 8L, "pdf", update).bigFilesScanned)
    }

    @Test fun idleRevocationDropsPrivateResultAndSelectionEpochWithoutChangingFilter() {
        val file = BigFileItem(File("/fixture/photo.jpg"), "photo.jpg", "/fixture/photo.jpg",
            "photo.jpg", 100L, 0L, "jpg", true)
        val state = CleanerUiState(hasBroadAccess = true, deepAccessEpoch = 5L,
            bigFiles = listOf(file), bigFilesScanned = true, historicalIndexPreview = true,
            fileExtensionFilter = "jpg", indexedFilesChecked = 7)
        val revoked = state.withDeepAccessLost()
        assertFalse(revoked.hasBroadAccess)
        assertEquals(6L, revoked.deepAccessEpoch)
        assertTrue(revoked.bigFiles.isEmpty())
        assertFalse(revoked.bigFilesScanned)
        assertFalse(revoked.historicalIndexPreview)
        assertEquals(0, revoked.indexedFilesChecked)
        assertEquals("jpg", revoked.fileExtensionFilter)
    }

    @Test fun revokeThenRegrantBeforeQueueJoinRetainsStickyReasonAndFifo() {
        val current = ScanAccessToken()
        assertFalse(current.revoked)
        current.revoke()
        val restored = CleanerUiState(hasBroadAccess = true)
        assertTrue(restored.hasBroadAccess)
        assertTrue(current.revoked)
        assertEquals(listOf("large", "folders", "duplicates"), recoveredBentoScans("large", listOf("folders", "duplicates")))
        assertFalse(ScanAccessToken().revoked)
    }

    @Test fun detachedProgressAfterRevocationCannotRepopulateStateEvenWithMatchingGeneration() {
        val state = CleanerUiState(hasBroadAccess = false, scanning = true)
        assertSame(state, state.updateIfCurrentScan(4L, 4L) { it.copy(indexedFilesChecked = 100) })
    }
}
