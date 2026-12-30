package com.riccardopinato.omnicleaner.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.riccardopinato.omnicleaner.BuildConfig
import com.riccardopinato.omnicleaner.R
import com.riccardopinato.omnicleaner.cleaner.BackgroundIndexStore
import com.riccardopinato.omnicleaner.cleaner.BigFileItem
import com.riccardopinato.omnicleaner.cleaner.BigFileSizeFilter
import com.riccardopinato.omnicleaner.cleaner.DuplicateGroup
import com.riccardopinato.omnicleaner.cleaner.DeepStorageAccessStatus
import com.riccardopinato.omnicleaner.cleaner.FileInventory
import com.riccardopinato.omnicleaner.cleaner.FileScanner
import com.riccardopinato.omnicleaner.cleaner.FolderItem
import com.riccardopinato.omnicleaner.cleaner.PhysicalPerformanceBenchmark
import com.riccardopinato.omnicleaner.cleaner.PhysicalPerformanceBenchmarkResult
import com.riccardopinato.omnicleaner.cleaner.SpaceOverview
import com.riccardopinato.omnicleaner.cleaner.SpaceOverviewScanner
import com.riccardopinato.omnicleaner.cleaner.StorageAccess
import com.riccardopinato.omnicleaner.cleaner.StorageCapabilityHealth
import com.riccardopinato.omnicleaner.cleaner.StorageInfo
import com.riccardopinato.omnicleaner.cleaner.StorageInventoryRepository
import com.riccardopinato.omnicleaner.cleaner.ThresholdUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val COMMON_FILE_EXTENSION_FILTERS: List<String> = listOf(
    "apk", "pdf", "zip", "rar", "7z",
    "jpg", "jpeg", "png", "webp",
    "mp4", "mkv", "mov",
    "mp3", "flac",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx",
    "txt", "csv",
)

internal data class CleanerUiState(
    val hasBroadAccess: Boolean = false,
    val deepAccessEpoch: Long = 0L,
    val storageCapability: StorageCapabilityHealth = StorageCapabilityHealth(
        status = DeepStorageAccessStatus.STORAGE_UNAVAILABLE,
        standardCleaningAvailable = false,
        deepScanAvailable = false,
        canRequestDeepAccess = false,
    ),
    val storageInfo: StorageInfo? = null,
    val scanning: Boolean = false,
    val historicalIndexPreview: Boolean = false,
    val currentOperation: String? = null,
    val overview: SpaceOverview? = null,
    val folders: List<FolderItem> = emptyList(),
    val bigFiles: List<BigFileItem> = emptyList(),
    val duplicates: List<DuplicateGroup> = emptyList(),
    // These byte-verified groups are preview-only until full scan completion.
    val duplicatePreviewGroups: List<DuplicateGroup> = emptyList(),
    val duplicateScanMode: DuplicateScanMode = DuplicateScanMode.REUSE_VERIFIED_INDEX,
    val duplicateResumeAvailable: Boolean = false,
    val duplicateScanEpoch: Long = 0L,
    val foldersScanned: Boolean = false,
    val bigFilesScanned: Boolean = false,
    val duplicatesScanned: Boolean = false,
    val folderSearchQuery: String = "",
    val bigFileSearchQuery: String = "",
    val duplicateSearchQuery: String = "",
    val fileExtensionFilter: String? = null,
    val duplicateScanExtension: String? = null,
    val bigFilesScanExtension: String? = null,
    val duplicateProgressProcessed: Int = 0,
    val duplicateProgressTotal: Int = 0,
    val indexedFilesChecked: Int = 0,
    val bigFileSizeFilter: BigFileSizeFilter = BigFileSizeFilter.SIZE_100MB,
    val performanceBenchmark: PhysicalPerformanceBenchmarkResult? = null,
    val thresholdValue: String = "10",
    val thresholdUnit: ThresholdUnit = ThresholdUnit.MB,
    val error: String? = null,
) {
    val visibleFolders: List<FolderItem>
        get() = folders.filterByQuery(folderSearchQuery) { listOf(it.name, it.path) }

    val visibleBigFiles: List<BigFileItem>
        get() = bigFiles
            .filterByExtension(fileExtensionFilter) { it.extension }
            .filterByQuery(bigFileSearchQuery) { listOf(it.name, it.path, it.extension) }

    val folderThresholdBytes: Long
        get() = (thresholdValue.toLongOrNull() ?: 0L)
            .coerceAtLeast(0L)
            .let { value ->
                runCatching { Math.multiplyExact(value, thresholdUnit.multiplier) }
                    .getOrDefault(Long.MAX_VALUE)
            }

    val visibleDuplicates: List<DuplicateGroup>
        get() {
            val normalized = duplicateSearchQuery.trim().lowercase()
            val extensionFiltered = duplicates.filter { group ->
                fileExtensionFilter == null ||
                    group.files.any { it.extension.equals(fileExtensionFilter, ignoreCase = true) }
            }
            if (normalized.isBlank()) return extensionFiltered
            return extensionFiltered.filter { group ->
                group.files.any { file ->
                    file.name.lowercase().contains(normalized) ||
                        file.path.lowercase().contains(normalized) ||
                        file.extension.lowercase().contains(normalized)
                }
            }
        }
}

/** Recorded loss is sticky for the waiter, even if Android grants access again. */
internal class ScanAccessToken {
    var revoked: Boolean = false
        private set
    fun revoke() { revoked = true }
}

internal fun CleanerUiState.withDeepAccessLost(): CleanerUiState = copy(
    hasBroadAccess = false, deepAccessEpoch = deepAccessEpoch + 1,
    scanning = false, currentOperation = null, historicalIndexPreview = false,
    overview = null, folders = emptyList(), bigFiles = emptyList(),
    duplicates = emptyList(), duplicatePreviewGroups = emptyList(),
    foldersScanned = false, bigFilesScanned = false, duplicatesScanned = false,
    duplicateResumeAvailable = false, duplicateProgressProcessed = 0,
    duplicateProgressTotal = 0, indexedFilesChecked = 0, performanceBenchmark = null,
    error = null,
)

/** Detached progress/error callbacks belong to one execution generation. */
internal fun CleanerUiState.updateIfCurrentScan(
    currentGeneration: Long,
    operationGeneration: Long,
    update: (CleanerUiState) -> CleanerUiState,
): CleanerUiState =
    if (hasBroadAccess && scanning && currentGeneration == operationGeneration) update(this) else this

/** A completed or partial scoped result is only evidence for its own filter. */
internal fun CleanerUiState.updateIfCurrentExtensionScan(
    currentGeneration: Long,
    operationGeneration: Long,
    operationExtension: String?,
    update: (CleanerUiState) -> CleanerUiState,
): CleanerUiState =
    if (hasBroadAccess && fileExtensionFilter == operationExtension)
        updateIfCurrentScan(currentGeneration, operationGeneration, update)
    else this

/** Folder results are complete only for the effective byte threshold scanned. */
internal fun CleanerUiState.withFolderThreshold(
    value: String = thresholdValue,
    unit: ThresholdUnit = thresholdUnit,
): CleanerUiState {
    val updated = copy(thresholdValue = value, thresholdUnit = unit)
    return if (updated.folderThresholdBytes == folderThresholdBytes) updated
    else updated.copy(folders = emptyList(), foldersScanned = false)
}

internal fun CleanerUiState.updateIfCurrentFolderScan(
    currentGeneration: Long,
    operationGeneration: Long,
    operationThresholdBytes: Long,
    scannedFolders: List<FolderItem>,
): CleanerUiState =
    if (folderThresholdBytes == operationThresholdBytes)
        updateIfCurrentScan(currentGeneration, operationGeneration) {
            it.copy(folders = scannedFolders, foldersScanned = true)
        }
    else this

/** Captured large-file projection: apply its filter before the scanner's result cap. */
internal data class HistoricalLargeFileScope(
    val minimumBytes: Long,
    val extension: String?,
) {
    fun matches(state: CleanerUiState): Boolean =
        state.bigFileSizeFilter.minimumBytes == minimumBytes && state.fileExtensionFilter == extension

    fun project(scanner: FileScanner, inventory: FileInventory): List<BigFileItem> =
        scanner.findBigFiles(inventory = inventory, minimumBytes = minimumBytes, extensionFilter = extension)
}

internal fun CleanerUiState.historicalLargeFileScope(): HistoricalLargeFileScope =
    HistoricalLargeFileScope(bigFileSizeFilter.minimumBytes, fileExtensionFilter)

internal fun CleanerUiState.withHistoricalBigFilesIfMatching(
    scope: HistoricalLargeFileScope,
    scannedFiles: List<BigFileItem>,
): CleanerUiState =
    if (hasBroadAccess && !scanning && !bigFilesScanned && scope.matches(this))
        copy(bigFiles = scannedFiles, bigFilesScanned = true, bigFilesScanExtension = scope.extension)
    else this

internal fun CleanerUiState.withBigFileSizeFilter(filter: BigFileSizeFilter): CleanerUiState =
    if (filter.minimumBytes == bigFileSizeFilter.minimumBytes) copy(bigFileSizeFilter = filter)
    else copy(bigFileSizeFilter = filter, bigFiles = emptyList(), bigFilesScanned = false)

/** Historical hydration may fill an absent result, but never a changed scope. */
internal fun CleanerUiState.withHistoricalFoldersIfMatching(
    operationThresholdBytes: Long,
    scannedFolders: List<FolderItem>,
): CleanerUiState =
    if (hasBroadAccess && !scanning && !foldersScanned && folderThresholdBytes == operationThresholdBytes)
        copy(folders = scannedFolders, foldersScanned = true)
    else this

internal fun CleanerUiState.withFileExtensionFilter(extension: String?): CleanerUiState {
    val normalized = extension
        ?.trim()
        ?.removePrefix(".")
        ?.lowercase()
        ?.takeIf { it.isNotBlank() }

    val duplicateScopeChanged = duplicatesScanned && duplicateScanExtension != normalized
    val bigFileScopeChanged = bigFilesScanned && bigFilesScanExtension != normalized
    val filterChanged = fileExtensionFilter != normalized
    return copy(
        fileExtensionFilter = normalized,
        duplicates = if (duplicateScopeChanged) emptyList() else duplicates,
        duplicatesScanned = if (duplicateScopeChanged) false else duplicatesScanned,
        duplicatePreviewGroups = if (filterChanged) emptyList() else duplicatePreviewGroups,
        bigFiles = if (bigFileScopeChanged) emptyList() else bigFiles,
        bigFilesScanned = if (bigFileScopeChanged) false else bigFilesScanned,
        duplicateProgressProcessed = 0,
        duplicateProgressTotal = 0,
    )
}

/** Resume is also a filter change for every consumer of the shared filter. */
internal fun CleanerUiState.withResumedDuplicateScanScope(pending: PendingDuplicateScan): CleanerUiState =
    withFileExtensionFilter(pending.extension).copy(duplicateScanMode = pending.mode)

private inline fun <T> List<T>.filterByExtension(
    extension: String?,
    extensionOf: (T) -> String,
): List<T> {
    val normalized = extension?.trim()?.removePrefix(".")?.lowercase()
    if (normalized.isNullOrBlank()) return this
    return filter { item -> extensionOf(item).lowercase() == normalized }
}

private inline fun <T> List<T>.filterByQuery(
    query: String,
    fields: (T) -> List<String>,
): List<T> {
    val normalized = query.trim().lowercase()
    if (normalized.isBlank()) return this
    return filter { item ->
        fields(item).any { it.lowercase().contains(normalized) }
    }
}



internal class CleanerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val fileScanner: FileScanner = FileScanner(),
    private val overviewScanner: SpaceOverviewScanner = SpaceOverviewScanner(),
) {
    private var uiContext: Context = context

    fun updateUiContext(localizedContext: Context) {
        uiContext = localizedContext
        state = state.copy(currentOperation = null, error = null)
    }

    var state by mutableStateOf(CleanerUiState())
        private set

    private var scanJob: Job? = null
    private var scanAccessToken: ScanAccessToken? = null
    private var cachedHydrationJob: Job? = null
    private var lastHydratedIndexAt: Long = -1L
    // A replacement manual scan must never be cancelled or credited to the Bento queue.
    internal var scanGeneration = 0L
        private set
    private val duplicateRecovery = DuplicateScanRecoveryStore(context)

    init {
        refreshAccessAndStorage()
        if (!state.hasBroadAccess) StorageInventoryRepository.invalidate()
    }

    fun refreshAccessAndStorage() = refreshAccessAndStorage(StorageAccess.capabilityHealth(context))

    fun refreshAccessAndStorage(capability: StorageCapabilityHealth) {
        if (state.hasBroadAccess && !capability.deepScanAvailable) {
            scanAccessToken?.revoke()
            scanGeneration++
            scanJob?.cancel()
            scanJob = null
            cachedHydrationJob?.cancel()
            cachedHydrationJob = null
            lastHydratedIndexAt = -1L
            StorageInventoryRepository.invalidate()
            state = state.withDeepAccessLost()
        }
        val deepScanAvailable = capability.deepScanAvailable
        state = state.copy(
            hasBroadAccess = deepScanAvailable,
            storageCapability = capability,
            storageInfo = runCatching { StorageAccess.storageInfo() }.getOrNull(),
            overview = if (deepScanAvailable) state.overview else null,
            folders = if (deepScanAvailable) state.folders else emptyList(),
            bigFiles = if (deepScanAvailable) state.bigFiles else emptyList(),
            duplicates = if (deepScanAvailable) state.duplicates else emptyList(),
            duplicatePreviewGroups = if (deepScanAvailable) state.duplicatePreviewGroups else emptyList(),
            duplicateResumeAvailable = deepScanAvailable &&
                duplicateRecovery.pendingFor(StorageAccess.primaryRoot()) != null,
            foldersScanned = if (deepScanAvailable) state.foldersScanned else false,
            bigFilesScanned = if (deepScanAvailable) state.bigFilesScanned else false,
            duplicatesScanned = if (deepScanAvailable) state.duplicatesScanned else false,
            error = null,
        )
    }

    /**
     * On-demand cache-only restoration for overview, large files and folders.
     * Duplicate decisions are never restored from an old index.
     */
    fun hydrateReadOnlyIndexPreview() {
        if (!hasLiveDeepAccess() || state.scanning || cachedHydrationJob?.isActive == true) return
        val indexStore = BackgroundIndexStore(context)
        val saved = indexStore.read()
        if (saved.completedAtMillis <= 0L || saved.dirty ||
            saved.completedAtMillis == lastHydratedIndexAt
        ) return
        val root = StorageAccess.primaryRoot()
        val generation = StorageInventoryRepository.currentInvalidationGeneration()
        val scanEpoch = scanGeneration
        val folderThreshold = state.folderThresholdBytes
        val largeFileScope = state.historicalLargeFileScope()
        cachedHydrationJob = scope.launch {
            try {
                val snapshot = StorageInventoryRepository.reusableSnapshotOrNull(root) ?: return@launch
                val inventory = snapshot.inventory
                val overview = withContext(Dispatchers.Default) {
                    overviewScanner.fromInventory(root, inventory)
                }
                val large = withContext(Dispatchers.Default) {
                    largeFileScope.project(fileScanner, inventory)
                }
                val folders = fileScanner.scanFoldersFromInventory(
                    root = root, inventory = inventory,
                    smallFolderThresholdBytes = folderThreshold,
                )
                if (hasLiveDeepAccess() && !state.scanning && scanEpoch == scanGeneration &&
                    generation == StorageInventoryRepository.currentInvalidationGeneration() &&
                    saved.completedAtMillis == indexStore.read().completedAtMillis &&
                    !indexStore.read().dirty
                ) {
                    state = state.copy(
                        overview = state.overview ?: overview,
                        historicalIndexPreview = true,
                    ).withHistoricalBigFilesIfMatching(largeFileScope, large)
                        .withHistoricalFoldersIfMatching(folderThreshold, folders)
                    // A scope changed during hydration; the next open can
                    // derive matching results from the same reusable index.
                    if (state.folderThresholdBytes == folderThreshold && largeFileScope.matches(state)) {
                        lastHydratedIndexAt = saved.completedAtMillis
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A stale or inaccessible index must never fabricate a scan.
            }
        }
    }

    fun scanOverview() = runScan(uiContext.getString(R.string.module_storage_overview)) { operationGeneration ->
        val overview = overviewScanner.scan(StorageAccess.primaryRoot())
        publishScanUpdate(operationGeneration) { it.copy(overview = overview) }
    }

    fun refreshPersistentIndex() =
        runScan(uiContext.getString(R.string.refresh_storage_index)) { operationGeneration ->
            val root = StorageAccess.primaryRoot()
            StorageInventoryRepository.snapshot(
                root = root,
                forceRefresh = true,
                onProgress = { checked, _ ->
                    if (checked % 512 == 0) {
                        scope.launch {
                            publishScanUpdate(operationGeneration) { it.copy(indexedFilesChecked = checked) }
                        }
                    }
                },
            )
            val overview = overviewScanner.scan(root)
            publishScanUpdate(operationGeneration) { it.copy(overview = overview) }
        }

    fun runPhysicalPerformanceBenchmark() {
        if (!BuildConfig.DEBUG) return
        val benchmarkLabel = uiContext.getString(R.string.performance_benchmark_running)
        runScan(benchmarkLabel) { operationGeneration ->
            state = state.copy(performanceBenchmark = null)
            val benchmark = PhysicalPerformanceBenchmark(context)
            val result = benchmark.run(
                root = StorageAccess.primaryRoot(),
                onPhase = { phase ->
                    scope.launch {
                        publishScanUpdate(operationGeneration) {
                            it.copy(
                                currentOperation = benchmarkLabel + " · " + phase.replace('_', ' '),
                                indexedFilesChecked = 0,
                            )
                        }
                    }
                },
                onProgress = { checked ->
                    if (checked == 1 || checked % 128 == 0) {
                        scope.launch {
                            publishScanUpdate(operationGeneration) { it.copy(indexedFilesChecked = checked) }
                        }
                    }
                },
            )
            publishScanUpdate(operationGeneration) { it.copy(performanceBenchmark = result) }
        }
    }

    fun scanFolders() = runScan(uiContext.getString(R.string.module_folders)) { operationGeneration ->
        val folderThreshold = state.folderThresholdBytes
        val folders = fileScanner.scanFolders(
            root = StorageAccess.primaryRoot(),
            smallFolderThresholdBytes = folderThreshold,
        )
        if (hasLiveDeepAccess()) state = state.updateIfCurrentFolderScan(
            scanGeneration, operationGeneration, folderThreshold, folders,
        )
    }

    private fun updateFolderThreshold(value: String = state.thresholdValue, unit: ThresholdUnit = state.thresholdUnit) {
        val previousBytes = state.folderThresholdBytes
        state = state.withFolderThreshold(value, unit)
        if (state.folderThresholdBytes != previousBytes) lastHydratedIndexAt = -1L
    }

    fun updateThresholdValue(value: String) {
        val normalized = value.filter(Char::isDigit).take(9)
        updateFolderThreshold(value = normalized)
    }

    fun updateThresholdUnit(unit: ThresholdUnit) {
        updateFolderThreshold(unit = unit)
    }

    fun scanBigFiles(
        minimumBytes: Long = state.bigFileSizeFilter.minimumBytes,
    ) = runScan(uiContext.getString(R.string.module_large_files)) { operationGeneration ->
        val selectedExtension = state.fileExtensionFilter
        state = state.copy(
            bigFiles = emptyList(),
            bigFilesScanned = false,
            bigFilesScanExtension = selectedExtension,
        )
        val files = fileScanner.findBigFiles(
            root = StorageAccess.primaryRoot(),
            minimumBytes = minimumBytes,
            extensionFilter = selectedExtension,
        )
        if (hasLiveDeepAccess() && state.bigFileSizeFilter.minimumBytes == minimumBytes) {
            state = state.updateIfCurrentExtensionScan(scanGeneration, operationGeneration, selectedExtension) {
                it.copy(bigFiles = files, bigFilesScanned = true, bigFilesScanExtension = selectedExtension)
            }
        }
    }

    fun updateFolderSearchQuery(query: String) {
        state = state.copy(folderSearchQuery = query)
    }

    fun updateBigFileSearchQuery(query: String) {
        state = state.copy(bigFileSearchQuery = query)
    }

    fun updateDuplicateSearchQuery(query: String) {
        state = state.copy(duplicateSearchQuery = query)
    }

    fun updateFileExtensionFilter(extension: String?) {
        val previousExtension = state.fileExtensionFilter
        state = state.withFileExtensionFilter(extension)
        if (state.fileExtensionFilter != previousExtension) lastHydratedIndexAt = -1L
    }

    fun updateBigFileSizeFilter(filter: BigFileSizeFilter) {
        val previousBytes = state.bigFileSizeFilter.minimumBytes
        state = state.withBigFileSizeFilter(filter)
        if (state.bigFileSizeFilter.minimumBytes != previousBytes) lastHydratedIndexAt = -1L
        if (state.hasBroadAccess) scanBigFiles(filter.minimumBytes)
    }

    fun updateDuplicateScanMode(mode: DuplicateScanMode) {
        if (state.scanning) return
        state = state.copy(duplicateScanMode = mode)
    }

    fun resumeDuplicates() {
        if (state.scanning || !state.hasBroadAccess) return
        val pending = duplicateRecovery.pendingFor(StorageAccess.primaryRoot()) ?: return
        val previousExtension = state.fileExtensionFilter
        state = state.withResumedDuplicateScanScope(pending)
        if (state.fileExtensionFilter != previousExtension) lastHydratedIndexAt = -1L
        scanDuplicates()
    }

    fun scanDuplicates() = runScan(uiContext.getString(R.string.module_duplicates)) { operationGeneration ->
        val selectedExtension = state.fileExtensionFilter
        val mode = state.duplicateScanMode
        val root = StorageAccess.primaryRoot()
        val preview = ArrayList<DuplicateGroup>()
        var lastPreviewPublish = 0L
        state = state.copy(
            duplicates = emptyList(),
            duplicatePreviewGroups = emptyList(),
            duplicateProgressProcessed = 0,
            duplicateProgressTotal = 0,
            indexedFilesChecked = 0,
            duplicatesScanned = false,
            duplicateScanExtension = selectedExtension,
            duplicateScanEpoch = state.duplicateScanEpoch + 1L,
        )

        val requestId = duplicateRecovery.reserveRequest()
        val begun = withContext(Dispatchers.IO) {
            duplicateRecovery.begin(root, selectedExtension, mode, requestId)
        }
        if (!begun) return@runScan
        publishScanUpdate(operationGeneration) { it.copy(duplicateResumeAvailable = true) }

        val groups = fileScanner.findDuplicates(
            root = root,
            extensionFilter = selectedExtension,
            forceRefreshInventory = mode == DuplicateScanMode.REFRESH_INVENTORY,
            onInventoryProgress = { checked, _ ->
                if (checked % 512 == 0) {
                    scope.launch {
                        if (scanGeneration == operationGeneration && state.scanning) {
                            if (hasLiveDeepAccess()) state = state.updateIfCurrentExtensionScan(scanGeneration, operationGeneration, selectedExtension) {
                                it.copy(indexedFilesChecked = checked)
                            }
                        }
                    }
                }
            },
            onDuplicateProgress = { processed, total ->
                scope.launch {
                    if (scanGeneration == operationGeneration && state.scanning) {
                        if (hasLiveDeepAccess()) state = state.updateIfCurrentExtensionScan(scanGeneration, operationGeneration, selectedExtension) {
                            it.copy(
                                duplicateProgressProcessed = processed,
                                duplicateProgressTotal = total,
                            )
                        }
                    }
                }
            },
            onConfirmedGroup = { group ->
                preview += group
                val now = System.nanoTime()
                if (preview.size == 1 || now - lastPreviewPublish >= 250_000_000L) {
                    lastPreviewPublish = now
                    val progressSnapshot = preview.sortedByDescending { it.totalWasteBytes }
                    scope.launch {
                        if (
                            scanGeneration == operationGeneration &&
                            state.scanning &&
                            !state.duplicatesScanned
                        ) {
                            if (hasLiveDeepAccess()) state = state.updateIfCurrentExtensionScan(scanGeneration, operationGeneration, selectedExtension) {
                                it.copy(duplicatePreviewGroups = progressSnapshot)
                            }
                        }
                    }
                }
            },
        )

        if (!hasLiveDeepAccess() || scanGeneration != operationGeneration) return@runScan
        withContext(Dispatchers.IO) {
            duplicateRecovery.complete(root, selectedExtension, mode, requestId)
        }
        // The persisted scan is complete for its captured filter, even if the
        // user selected a different filter before publication.
        if (hasLiveDeepAccess() && scanGeneration == operationGeneration) {
            state = state.copy(duplicateResumeAvailable = false)
        }
        if (hasLiveDeepAccess()) state = state.updateIfCurrentExtensionScan(scanGeneration, operationGeneration, selectedExtension) {
            it.copy(
                duplicates = groups,
                duplicatePreviewGroups = emptyList(),
                duplicatesScanned = true,
                duplicateProgressProcessed = it.duplicateProgressTotal,
            )
        }
    }

    /** Main-thread view of the execution, not of its possibly not-yet-published UI state. */
    internal fun scanJobFor(generation: Long): Job? =
        scanJob?.takeIf { generation == scanGeneration }

    fun cancelScan() {
        scanGeneration++
        scanJob?.cancel()
        scanJob = null
        state = state.copy(scanning = false, currentOperation = null)
    }

    internal fun accessTokenFor(generation: Long): ScanAccessToken? = scanAccessToken?.takeIf { generation == scanGeneration }
    internal fun hasLiveDeepAccess(): Boolean {
        val capability = StorageAccess.capabilityHealth(context)
        if (capability != state.storageCapability) refreshAccessAndStorage(capability)
        return capability.deepScanAvailable && state.hasBroadAccess
    }

    private fun publishScanUpdate(operationGeneration: Long, update: (CleanerUiState) -> CleanerUiState) {
        if (!hasLiveDeepAccess()) return
        state = state.updateIfCurrentScan(scanGeneration, operationGeneration, update)
    }

    private fun runScan(label: String, block: suspend (Long) -> Unit) {
        if (!hasLiveDeepAccess()) {
            state = state.copy(error = uiContext.getString(R.string.deep_cleaning_access_required))
            return
        }
        val generation = ++scanGeneration
        scanJob?.cancel()
        scanAccessToken = ScanAccessToken()
        scanJob = scope.launch {
            if (generation != scanGeneration || !hasLiveDeepAccess()) return@launch
            StorageInventoryRepository.beginUserScan()
            state = state.copy(
                scanning = true,
                currentOperation = label,
                duplicateProgressProcessed = 0,
                duplicateProgressTotal = 0,
                indexedFilesChecked = 0,
                error = null,
            )
            try {
                block(generation)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                publishScanUpdate(generation) { it.copy(error = uiContext.getString(R.string.scan_error)) }
            } finally {
                StorageInventoryRepository.endUserScan()
                if (generation == scanGeneration) {
                    state = state.copy(scanning = false, currentOperation = null)
                }
            }
        }
    }
}
