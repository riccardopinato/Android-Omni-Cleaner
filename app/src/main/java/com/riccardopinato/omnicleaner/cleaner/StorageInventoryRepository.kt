package com.riccardopinato.omnicleaner.cleaner

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class StorageInventorySnapshot(
    val rootPath: String,
    val inventory: FileInventory,
    val createdAtMillis: Long,
    val scanElapsedMillis: Long,
    val cacheHit: Boolean,
    val persistentHit: Boolean = false,
    val indexAgeMillis: Long = 0L,
)

/**
 * Shared in-process inventory for storage intelligence.
 *
 * Destructive operations still revalidate each selected file immediately before
 * mutation; this cache only avoids repeated read-only filesystem traversals.
 */
object StorageInventoryRepository {
    const val CACHE_TTL_MS: Long = 120_000L
    const val PERSISTENT_REUSE_TTL_MS: Long = 6L * 60L * 60L * 1000L

    private val mutex = Mutex()
    private val invalidationGuard = Any()
    private val activeUserScans = AtomicInteger(0)
    private val scanner = FileInventoryScanner()

    @Volatile
    private var persistentIndex: PersistentStorageIndex? = null

    @Volatile
    private var backgroundIndexStore: BackgroundIndexStore? = null

    fun initialize(context: Context) {
        if (persistentIndex != null) return
        synchronized(this) {
            if (persistentIndex == null) {
                persistentIndex = PersistentStorageIndex(context.applicationContext)
                backgroundIndexStore = BackgroundIndexStore(context.applicationContext)
            }
        }
    }

    @Volatile
    private var cached: StorageInventorySnapshot? = null

    private val invalidationGeneration = AtomicLong(0L)

    suspend fun snapshot(
        root: File,
        forceRefresh: Boolean = false,
        onProgress: ((checked: Int, currentPath: String) -> Unit)? = null,
        onStage: ((String) -> Unit)? = null,
        onIndexReconcile: ((IndexReconcileDiagnostics) -> Unit)? = null,
        nowMillis: () -> Long = System::currentTimeMillis,
        backgroundRequest: Boolean = false,
    ): StorageInventorySnapshot {
        val operationContext = coroutineContext
        operationContext.ensureActive()
        if (backgroundRequest && hasActiveUserScan()) throw BackgroundIndexYieldException()
        val rootPath = canonical(root)
        val now = nowMillis()
        cached?.takeIf { current ->
            !forceRefresh &&
                current.rootPath == rootPath &&
                now >= current.createdAtMillis &&
                now - current.createdAtMillis <= CACHE_TTL_MS
        }?.let { return it.copy(cacheHit = true) }

        return mutex.withLock {
            val lockedNow = nowMillis()
            cached?.takeIf { current ->
                !forceRefresh &&
                    current.rootPath == rootPath &&
                    lockedNow >= current.createdAtMillis &&
                    lockedNow - current.createdAtMillis <= CACHE_TTL_MS
            }?.let { return@withLock it.copy(cacheHit = true) }

            val scanGeneration = invalidationGeneration.get()
            val index = persistentIndex

            if (!forceRefresh && index != null) {
                onStage?.invoke("persistent_validate")
                val persisted = withContext(Dispatchers.IO) {
                    index.loadReusableSnapshot(
                        root = root,
                        nowMillis = lockedNow,
                        maxAgeMillis = PERSISTENT_REUSE_TTL_MS,
                        cancellationCheck = { operationContext.ensureActive() },
                    )
                }
                if (persisted != null) {
                    val reused = synchronized(invalidationGuard) {
                        if (scanGeneration != invalidationGeneration.get() || !operationContext.isActive) null
                        else StorageInventorySnapshot(
                            rootPath = rootPath, inventory = persisted.inventory,
                            createdAtMillis = lockedNow, scanElapsedMillis = 0L, cacheHit = true,
                            persistentHit = true,
                            indexAgeMillis = (lockedNow - persisted.createdAtMillis).coerceAtLeast(0L),
                        ).also { cached = it }
                    }
                    if (reused != null) return@withLock reused
                }
            }

            onStage?.invoke("filesystem_scan")
            val started = nowMillis()
            val inventory = scanner.collect(root) { checked, path ->
                if (backgroundRequest && hasActiveUserScan()) throw BackgroundIndexYieldException()
                onProgress?.invoke(checked, path)
            }
            if (backgroundRequest && hasActiveUserScan()) throw BackgroundIndexYieldException()
            val finished = nowMillis()
            val snapshot = StorageInventorySnapshot(
                rootPath = rootPath,
                inventory = inventory,
                createdAtMillis = finished,
                scanElapsedMillis = (finished - started).coerceAtLeast(0L),
                cacheHit = false,
                persistentHit = false,
                indexAgeMillis = 0L,
            )

            if (isInventoryGenerationCurrent(scanGeneration, invalidationGeneration.get())) {
                if (index != null) {
                    onStage?.invoke("index_reconcile")
                    try {
                    withContext(Dispatchers.IO) {
                        index.reconcileFull(
                            root = root,
                            inventory = inventory,
                            completedAtMillis = finished,
                            cancellationCheck = {
                                operationContext.ensureActive()
                                if (backgroundRequest && hasActiveUserScan()) {
                                    throw BackgroundIndexYieldException()
                                }
                            },
                            onMetrics = onIndexReconcile,
                            publishHealthy = { writeHealthy ->
                                synchronized(invalidationGuard) {
                                    operationContext.ensureActive()
                                    if (backgroundRequest && hasActiveUserScan()) throw BackgroundIndexYieldException()
                                    if (scanGeneration != invalidationGeneration.get()) false
                                    else { writeHealthy(); true }
                                }
                            },
                        )
                    }
                    } catch (yield: BackgroundIndexYieldException) {
                        synchronized(invalidationGuard) {
                            index.markStale()
                            backgroundIndexStore?.markDirty()
                        }
                        throw yield
                    } finally {
                        synchronized(invalidationGuard) {
                            if (scanGeneration != invalidationGeneration.get() || !operationContext.isActive) {
                                index.markStale()
                                backgroundIndexStore?.markDirty()
                            }
                        }
                    }
                }
                synchronized(invalidationGuard) {
                    if (backgroundRequest && hasActiveUserScan()) {
                        index?.markStale()
                        backgroundIndexStore?.markDirty()
                        throw BackgroundIndexYieldException()
                    }
                    if (isInventoryGenerationCurrent(scanGeneration, invalidationGeneration.get()) &&
                        operationContext.isActive
                    ) {
                        cached = snapshot
                    } else {
                        // An app cleanup raced the transaction; keep the old
                        // persistent generation non-reusable.
                        index?.markStale()
                        backgroundIndexStore?.markDirty()
                    }
                }
            }

            operationContext.ensureActive()
            snapshot
        }
    }

    internal fun beginUserScan() {
        activeUserScans.incrementAndGet()
    }

    internal fun endUserScan() {
        activeUserScans.decrementAndGet()
    }

    internal fun hasActiveUserScan(): Boolean = activeUserScans.get() > 0

    internal fun isInventoryBusy(): Boolean = mutex.isLocked

    internal fun currentInvalidationGeneration(): Long = invalidationGeneration.get()

    /** All writers of a completed summary synchronize with invalidation. */
    internal fun publishCompletedIndexIfCurrent(
        root: File,
        inventory: FileInventory,
        expectedGeneration: Long,
        media: MediaRevisionToken?,
        requireBackgroundEnabled: Boolean = false,
    ): Boolean = synchronized(invalidationGuard) {
        val store = backgroundIndexStore ?: return@synchronized false
        if (expectedGeneration != invalidationGeneration.get() ||
            (requireBackgroundEnabled && (!store.isEnabled() || hasActiveUserScan()))
        ) {
            store.markDirty()
            return@synchronized false
        }
        store.recordComplete(root, inventory, System.currentTimeMillis(), media)
        true
    }

    /** Read existing RAM/SQLite data, but never start a filesystem scan on cache miss. */
    suspend fun reusableSnapshotOrNull(root: File): StorageInventorySnapshot? {
        val operationContext = coroutineContext
        val rootPath = canonical(root)
        val now = System.currentTimeMillis()
        return mutex.withLock {
            cached?.takeIf { it.rootPath == rootPath && now >= it.createdAtMillis &&
                now - it.createdAtMillis <= CACHE_TTL_MS
            }?.let { return@withLock it.copy(cacheHit = true) }
            val generation = invalidationGeneration.get()
            val index = persistentIndex ?: return@withLock null
            val persisted = withContext(Dispatchers.IO) {
                index.loadReusableSnapshot(root, now, PERSISTENT_REUSE_TTL_MS) {
                    operationContext.ensureActive()
                }
            } ?: return@withLock null
            synchronized(invalidationGuard) {
                if (generation != invalidationGeneration.get() || !operationContext.isActive ||
                    backgroundIndexStore?.read()?.dirty == true
                ) {
                    null
                } else {
                    StorageInventorySnapshot(
                        rootPath = rootPath,
                        inventory = persisted.inventory,
                        createdAtMillis = now,
                        scanElapsedMillis = 0L,
                        cacheHit = true,
                        persistentHit = true,
                        indexAgeMillis = (now - persisted.createdAtMillis).coerceAtLeast(0L),
                    ).also { cached = it }
                }
            }
        }
    }

    fun invalidate() {
        synchronized(invalidationGuard) {
            invalidationGeneration.incrementAndGet()
            cached = null
            persistentIndex?.markStale()
            backgroundIndexStore?.markDirty()
        }
    }

    internal fun dropMemoryCacheForBenchmark() {
        cached = null
    }

    internal fun duplicateHashCache(): DuplicateHashCache? = persistentIndex?.newScanCache()

    internal fun currentForTests(): StorageInventorySnapshot? = cached

    private fun canonical(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}

/** Background reconciliation must yield to a user-initiated analysis. */
internal class BackgroundIndexYieldException : RuntimeException()

internal fun isInventoryGenerationCurrent(
    scanGeneration: Long,
    currentGeneration: Long,
): Boolean = scanGeneration == currentGeneration
