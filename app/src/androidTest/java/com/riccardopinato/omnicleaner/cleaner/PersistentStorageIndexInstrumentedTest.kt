package com.riccardopinato.omnicleaner.cleaner

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ensureActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentStorageIndexInstrumentedTest {

    @Test
    fun reconciliationDiagnosticsCountWritesWithoutChangingIndexedResults() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "reconcile-metrics-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "reconcile-metrics-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            File(root, "first.bin").writeText("first content")
            File(root, "second.bin").writeText("second content")
            val index = PersistentStorageIndex(context, databaseName)
            val firstInventory = FileInventoryScanner().collect(root)
            var first: IndexReconcileDiagnostics? = null
            index.reconcileFull(root, firstInventory, System.currentTimeMillis())
            val originalFirst = firstInventory.files.single { it.file.name == "first.bin" }
            val expectedHash = "a".repeat(64)
            // Preserve a real cached hash when this exact revision is reused.
            if (originalFirst.revision != null) index.putFullHash(originalFirst, expectedHash)
            // The ordinary path above retains the original reconciliation contract.
            val metricsInventory = FileInventoryScanner().collect(root)
            index.reconcileFull(
                root, metricsInventory, System.currentTimeMillis(),
                onMetrics = { first = it },
            )
            val measured = requireNotNull(first)
            assertEquals(2, measured.filesReused + measured.filesReplaced)
            if (metricsInventory.files.all { it.revision != null }) {
                assertEquals("Unchanged revisions must reuse the existing rows", 2, measured.filesReused)
                assertEquals("No unnecessary replacements", 0, measured.filesReplaced)
                assertEquals(expectedHash, index.fullHash(originalFirst))
            }
            assertEquals(metricsInventory.directories.size, measured.directoriesWritten)
            assertTrue(measured.totalMillis >= 0L)
            assertTrue(measured.fileRowsMillis >= 0L)
            assertTrue(measured.directoryRowsMillis >= 0L)
            assertTrue(measured.finalizationMillis >= 0L)
            assertTrue(measured.commitMillis >= 0L)

            val readBack = requireNotNull(index.loadReusableSnapshot(
                root, nowMillis = System.currentTimeMillis(),
                maxAgeMillis = 60_000L,
            ))
            assertEquals(2, readBack.inventory.files.size)

            // Changed content must replace its row (and invalidate any derived
            // hash); newly added content must be indexed without data loss.
            File(root, "second.bin").writeText("second content with a different size")
            File(root, "third.bin").writeText("third content")
            val changedInventory = FileInventoryScanner().collect(root)
            var changed: IndexReconcileDiagnostics? = null
            index.reconcileFull(
                root, changedInventory, System.currentTimeMillis(),
                onMetrics = { changed = it },
            )
            val updated = requireNotNull(changed)
            assertEquals(3, updated.filesReused + updated.filesReplaced)
            if (changedInventory.files.all { it.revision != null }) {
                assertEquals(1, updated.filesReused)
                assertEquals(2, updated.filesReplaced)
                assertEquals(expectedHash, index.fullHash(originalFirst))
            }
            val changedSecond = changedInventory.files.single { it.file.name == "second.bin" }
            assertNull(index.fullHash(changedSecond))
            val afterMutation = requireNotNull(index.loadReusableSnapshot(
                root, nowMillis = System.currentTimeMillis(),
                maxAgeMillis = 60_000L,
            ))
            assertEquals(3, afterMutation.inventory.files.size)
        } finally {
            root.deleteRecursively()
            context.deleteDatabase(databaseName)
            context.getSharedPreferences(
                "storage_index_state_$databaseName", android.content.Context.MODE_PRIVATE,
            ).edit().clear().commit()
        }
    }

    @Test
    fun interruptedDuplicateScanMarkerSurvivesRestartAndScopesModeAndExtension() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "scan2-recovery-${UUID.randomUUID()}"
        val root = File(context.cacheDir, "scan2-recovery-scope")
        try {
            val first = com.riccardopinato.omnicleaner.ui.DuplicateScanRecoveryStore(context, prefsName)
            val originalRequest = first.reserveRequest()
            assertTrue(first.begin(
                root, "pdf",
                com.riccardopinato.omnicleaner.ui.DuplicateScanMode.REFRESH_INVENTORY,
                originalRequest,
            ))
            val restarted = com.riccardopinato.omnicleaner.ui.DuplicateScanRecoveryStore(context, prefsName)
            val marker = requireNotNull(restarted.pendingFor(root))
            assertEquals("pdf", marker.extension)
            assertEquals(
                com.riccardopinato.omnicleaner.ui.DuplicateScanMode.REFRESH_INVENTORY,
                marker.mode,
            )
            assertNull(restarted.pendingFor(File(context.cacheDir, "different-root")))
            // Resumption re-discovers the inventory under a new request.
            val resumedRequest = restarted.reserveRequest()
            assertTrue(restarted.begin(root, marker.extension, marker.mode, resumedRequest))
            // A differently scoped completion cannot clear even its own token.
            restarted.complete(
                root, null, com.riccardopinato.omnicleaner.ui.DuplicateScanMode.REUSE_VERIFIED_INDEX,
                resumedRequest,
            )
            assertNotNull(restarted.pendingFor(root))
            // A prior token cannot clear an otherwise identical resumed marker.
            restarted.complete(root, "pdf", marker.mode, originalRequest)
            assertNotNull(restarted.pendingFor(root))
            restarted.complete(root, "pdf", marker.mode, resumedRequest)
            assertNull(restarted.pendingFor(root))
        } finally {
            context.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
                .edit().clear().commit()
        }
    }


    @Test
    fun preparedBatchSessionReusesStrongRevisionHashesAfterRestart() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "scan2-hash-test-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "scan2-hash-${UUID.randomUUID()}").apply { mkdirs() }
        val a = File(root, "a.bin").apply { writeText("same bytes") }
        val b = File(root, "b.bin").apply { writeText("same bytes") }
        try {
            val inventory = FileInventoryScanner().collect(root)
            val index = PersistentStorageIndex(context, databaseName)
            index.reconcileFull(root, inventory, completedAtMillis = 10_000L)
            val items = inventory.files
            // A platform without a strong change token must not reuse hashes.
            if (items.any { it.revision == null }) return@runBlocking

            val digest = FileInventoryScanner().digest(a)
            val session = index.newScanCache()
            session.prepare(items)
            assertNull(session.sampleHash(items.first()))
            for (item in items) {
                session.putSampleHash(item, digest)
                session.putFullHash(item, digest)
            }
            session.flush()

            val restarted = PersistentStorageIndex(context, databaseName)
            val warm = restarted.newScanCache()
            warm.prepare(items)
            for (item in items) {
                assertEquals(digest, warm.sampleHash(item))
                assertEquals(digest, warm.fullHash(item))
            }
            warm.flush()

            b.writeText("changed bytes")
            val changed = FileInventoryScanner().collect(root)
            restarted.reconcileFull(root, changed, completedAtMillis = 20_000L)
            val invalidated = restarted.newScanCache()
            invalidated.prepare(changed.files)
            assertNull(invalidated.sampleHash(changed.files.first { it.file.name == "b.bin" }))
            invalidated.flush()
        } finally {
            root.deleteRecursively()
            context.deleteDatabase(databaseName)
            context.getSharedPreferences(
                "storage_index_state_$databaseName", android.content.Context.MODE_PRIVATE,
            ).edit().clear().commit()
        }
    }

    @Test
    fun persistedInventorySurvivesRepositoryObjectRestartAndInvalidatesChangedHash() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "storage-index-test-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "persistent-index-${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(root, "sample.pdf").apply {
            writeText("version-one")
            setLastModified(1_000L)
        }

        try {
            val firstInventory = FileInventoryScanner().collect(root)
            val firstItem = firstInventory.files.single()
            assertTrue(firstInventory.directories.isNotEmpty())
            val first = PersistentStorageIndex(context, databaseName)
            first.reconcileFull(root, firstInventory, completedAtMillis = 10_000L)
            first.putSampleHash(firstItem, "a".repeat(64))
            first.putFullHash(firstItem, "b".repeat(64))

            val restarted = PersistentStorageIndex(context, databaseName)
            val warm = restarted.loadReusableSnapshot(
                root = root,
                nowMillis = 11_000L,
                maxAgeMillis = 60_000L,
            )

            assertNotNull(warm)
            assertEquals(1, warm!!.inventory.files.size)
            assertEquals("a".repeat(64), restarted.sampleHash(firstItem))
            assertEquals("b".repeat(64), restarted.fullHash(firstItem))

            file.writeText("version-two-is-different")
            file.setLastModified(2_000L)
            val changedInventory = FileInventoryScanner().collect(root)
            val changedItem = changedInventory.files.single()
            restarted.reconcileFull(
                root = root,
                inventory = changedInventory,
                completedAtMillis = 20_000L,
            )

            assertNull(restarted.sampleHash(changedItem))
            assertNull(restarted.fullHash(changedItem))

            val refreshed = restarted.loadReusableSnapshot(
                root = root,
                nowMillis = 21_000L,
                maxAgeMillis = 60_000L,
            )
            assertNotNull(refreshed)
            assertEquals(changedItem.size, refreshed!!.inventory.files.single().size)

            restarted.markStale()
            assertNull(
                restarted.loadReusableSnapshot(
                    root = root,
                    nowMillis = 22_000L,
                    maxAgeMillis = 60_000L,
                ),
            )
        } finally {
            root.deleteRecursively()
            context.deleteDatabase(databaseName)
            context.getSharedPreferences(
                "storage_index_state_$databaseName",
                android.content.Context.MODE_PRIVATE,
            ).edit().clear().commit()
        }
    }
    @Test
    fun directoryMutationRejectsWarmSnapshot() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "storage-index-dir-test-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "persistent-index-dir-${UUID.randomUUID()}").apply {
            mkdirs()
        }
        File(root, "first.txt").writeText("one")

        try {
            val index = PersistentStorageIndex(context, databaseName)
            val firstInventory = FileInventoryScanner().collect(root)
            index.reconcileFull(root, firstInventory, completedAtMillis = 10_000L)

            assertNotNull(
                index.loadReusableSnapshot(
                    root = root,
                    nowMillis = 11_000L,
                    maxAgeMillis = 60_000L,
                ),
            )

            File(root, "new-non-media.bin").writeText("new")
            // Ensure a visible directory revision change even on filesystems
            // with coarse timestamp behavior in instrumentation environments.
            root.setLastModified(System.currentTimeMillis() + 2_000L)

            assertNull(
                index.loadReusableSnapshot(
                    root = root,
                    nowMillis = 12_000L,
                    maxAgeMillis = 60_000L,
                ),
            )
        } finally {
            root.deleteRecursively()
            context.deleteDatabase(databaseName)
            context.getSharedPreferences(
                "storage_index_state_$databaseName",
                android.content.Context.MODE_PRIVATE,
            ).edit().clear().commit()
        }
    }

    @Test
    fun v1DatabaseMigratesWithoutDestructiveReset() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "storage-index-migration-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "persistent-index-migration-${UUID.randomUUID()}").apply {
            mkdirs()
        }
        val file = File(root, "legacy.pdf").apply { writeText("legacy-index") }

        try {
            val metadata = requireNotNull(FileSystemIdentity.read(file))
            val dbPath = context.getDatabasePath(databaseName)
            dbPath.parentFile?.mkdirs()
            val db = SQLiteDatabase.openOrCreateDatabase(dbPath, null)
            db.execSQL(
                """
                CREATE TABLE indexed_files (
                    path TEXT PRIMARY KEY NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    modified_at INTEGER NOT NULL,
                    extension TEXT NOT NULL,
                    device_id INTEGER,
                    inode INTEGER,
                    ctime_seconds INTEGER,
                    ctime_nanos INTEGER,
                    sample_hash TEXT,
                    full_hash TEXT,
                    last_seen_generation INTEGER NOT NULL,
                    last_verified_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE index_meta (
                    meta_key TEXT PRIMARY KEY NOT NULL,
                    meta_value TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO indexed_files (
                    path, size_bytes, modified_at, extension,
                    device_id, inode, ctime_seconds, ctime_nanos,
                    sample_hash, full_hash, last_seen_generation, last_verified_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    file.absolutePath,
                    metadata.sizeBytes,
                    metadata.modifiedMillis,
                    "pdf",
                    metadata.physicalIdentity?.deviceId,
                    metadata.physicalIdentity?.inode,
                    metadata.revision?.changeTimeSeconds,
                    metadata.revision?.changeTimeNanos,
                    null,
                    null,
                    1L,
                    9_000L,
                ),
            )
            db.execSQL(
                "INSERT INTO index_meta(meta_key, meta_value) VALUES(?, ?)",
                arrayOf("root_path", root.canonicalPath),
            )
            db.execSQL(
                "INSERT INTO index_meta(meta_key, meta_value) VALUES(?, ?)",
                arrayOf("last_complete_scan_at", "10000"),
            )
            db.execSQL(
                "INSERT INTO index_meta(meta_key, meta_value) VALUES(?, ?)",
                arrayOf("scan_generation", "1"),
            )
            db.version = 1
            db.close()

            val migrated = PersistentStorageIndex(context, databaseName)

            // v1 has no directory fingerprints, so migration is non-destructive
            // but the old snapshot is not trusted as a warm-complete view.
            assertNull(
                migrated.loadReusableSnapshot(
                    root = root,
                    nowMillis = 11_000L,
                    maxAgeMillis = 60_000L,
                ),
            )

            val reconciled = FileInventoryScanner().collect(root)
            migrated.reconcileFull(root, reconciled, completedAtMillis = 12_000L)

            val warm = migrated.loadReusableSnapshot(
                root = root,
                nowMillis = 13_000L,
                maxAgeMillis = 60_000L,
            )
            assertNotNull(warm)
            assertEquals(1, warm!!.inventory.files.size)
            assertTrue(warm.inventory.directories.isEmpty())
        } finally {
            root.deleteRecursively()
            context.deleteDatabase(databaseName)
            context.getSharedPreferences(
                "storage_index_state_$databaseName",
                android.content.Context.MODE_PRIVATE,
            ).edit().clear().commit()
        }
    }


    @Test fun invalidatedPostCommitIndexCannotBecomeReusable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "reconcile-invalidate-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "reconcile-invalidate-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            File(root, "first.bin").writeText("fixture")
            val index = PersistentStorageIndex(context, databaseName)
            val inventory = FileInventoryScanner().collect(root)
            var reachedPostCommit = false
            var metricsPublished = false
            val now = System.currentTimeMillis()
            index.reconcileFull(root, inventory, now,
                onMetrics = { metricsPublished = true },
                publishHealthy = {
                    // This callback runs after the transaction commit, not before.
                    reachedPostCommit = true
                    index.markStale()
                    false
                },
            )
            assertTrue(reachedPostCommit)
            assertTrue(!metricsPublished)
            assertNull(index.loadReusableSnapshot(root, now, 60_000L))
            index.reconcileFull(root, inventory, now)
            assertNotNull(index.loadReusableSnapshot(root, now, 60_000L))
        } finally {
            context.deleteDatabase(databaseName)
            root.deleteRecursively()
        }
    }

    @Test fun cancelledAfterCommitDoesNotPublishHealthyMarker() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "reconcile-cancel-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "reconcile-cancel-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            File(root, "first.bin").writeText("fixture")
            val index = PersistentStorageIndex(context, databaseName)
            val inventory = FileInventoryScanner().collect(root)
            val now = System.currentTimeMillis()
            var reachedPostCommit = false
            var metricsPublished = false
            val operation = kotlinx.coroutines.Job()
            try {
                index.reconcileFull(root, inventory, now,
                    onMetrics = { metricsPublished = true },
                    publishHealthy = {
                        reachedPostCommit = true
                        operation.cancel()
                        operation.ensureActive()
                        error("Cancelled operation must never mark index healthy")
                    },
                )
                throw AssertionError("Cancellation not propagated")
            } catch (_: kotlinx.coroutines.CancellationException) {
                // A real cancelled coroutine Job is observed after SQLite commit.
            }
            assertTrue(reachedPostCommit)
            assertTrue(!metricsPublished)
            assertNull(index.loadReusableSnapshot(root, now, 60_000L))
            index.reconcileFull(root, inventory, now)
            assertNotNull(index.loadReusableSnapshot(root, now, 60_000L))
        } finally {
            context.deleteDatabase(databaseName)
            context.getSharedPreferences("storage_index_state_$databaseName",
                android.content.Context.MODE_PRIVATE).edit().clear().commit()
            root.deleteRecursively()
        }
    }
}
