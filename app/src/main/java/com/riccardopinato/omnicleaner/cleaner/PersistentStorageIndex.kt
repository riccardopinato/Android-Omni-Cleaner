package com.riccardopinato.omnicleaner.cleaner

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.util.Locale

interface DuplicateHashCache {
    // Per-scan cache lifecycle: one bounded read pass, short write transactions.
    // Defaults keep test fakes and non-SQL implementations compatible.
    fun prepare(items: List<IndexedFile>) {}
    fun flush() {}
    fun sampleHash(item: IndexedFile): String?
    fun fullHash(item: IndexedFile): String?
    fun putSampleHash(item: IndexedFile, hash: String)
    fun putFullHash(item: IndexedFile, hash: String)
}

internal data class PersistentInventorySnapshot(
    val inventory: FileInventory,
    val createdAtMillis: Long,
    val mediaStoreGeneration: Long?,
)

/** Read-only measurements emitted only for explicitly instrumented benchmark scans. */
data class IndexReconcileDiagnostics(
    val totalMillis: Long,
    val fileRowsMillis: Long,
    val directoryRowsMillis: Long,
    val finalizationMillis: Long,
    val commitMillis: Long,
    val filesReused: Int,
    val filesReplaced: Int,
    val directoriesWritten: Int,
)

internal class PersistentStorageIndex(
    context: Context,
    databaseName: String = DATABASE_NAME,
) : DuplicateHashCache {
    private val appContext = context.applicationContext
    private val helper = StorageIndexOpenHelper(appContext, databaseName)
    private val statePreferences =
        appContext.getSharedPreferences(
            INDEX_STATE_PREFERENCES_PREFIX + databaseName,
            Context.MODE_PRIVATE,
        )
    private val lock = Any()

    fun loadReusableSnapshot(
        root: File,
        nowMillis: Long,
        maxAgeMillis: Long,
        cancellationCheck: (() -> Unit)? = null,
    ): PersistentInventorySnapshot? = synchronized(lock) {
        cancellationCheck?.invoke()
        if (statePreferences.getBoolean(KEY_DIRTY, false)) {
            return@synchronized null
        }
        val db = helper.readableDatabase
        val storedRoot = meta(db, META_ROOT_PATH) ?: return@synchronized null
        val rootPath = canonical(root)
        if (storedRoot != rootPath) return@synchronized null

        val completedAt = meta(db, META_LAST_COMPLETE_SCAN_AT)?.toLongOrNull()
            ?: return@synchronized null
        if (completedAt <= 0L || nowMillis < completedAt) return@synchronized null
        if (nowMillis - completedAt > maxAgeMillis) return@synchronized null

        val storedMediaGeneration = meta(db, META_MEDIASTORE_GENERATION)?.toLongOrNull()
        val currentMediaGeneration = currentMediaStoreGeneration()
        if (
            storedMediaGeneration != null &&
            currentMediaGeneration != null &&
            storedMediaGeneration != currentMediaGeneration
        ) {
            return@synchronized null
        }

        var directoryCount = 0
        db.query(
            TABLE_DIRECTORIES,
            arrayOf(
                COL_PATH,
                COL_MODIFIED,
                COL_DEVICE_ID,
                COL_INODE,
                COL_CTIME_SECONDS,
                COL_CTIME_NANOS,
            ),
            null,
            null,
            null,
            null,
            null,
        ).use { cursor ->
            val pathIndex = cursor.getColumnIndexOrThrow(COL_PATH)
            val modifiedIndex = cursor.getColumnIndexOrThrow(COL_MODIFIED)
            val deviceIndex = cursor.getColumnIndexOrThrow(COL_DEVICE_ID)
            val inodeIndex = cursor.getColumnIndexOrThrow(COL_INODE)
            val ctimeSecondsIndex = cursor.getColumnIndexOrThrow(COL_CTIME_SECONDS)
            val ctimeNanosIndex = cursor.getColumnIndexOrThrow(COL_CTIME_NANOS)

            while (cursor.moveToNext()) {
                directoryCount++
                if (directoryCount % CANCELLATION_CHECK_INTERVAL == 0) {
                    cancellationCheck?.invoke()
                }
                val directory = File(cursor.getString(pathIndex))
                val live = FileSystemIdentity.read(directory) ?: return@synchronized null
                if (!live.isDirectory || live.isSymlink) return@synchronized null
                if (live.modifiedMillis != cursor.getLong(modifiedIndex)) {
                    return@synchronized null
                }

                if (!cursor.isNull(deviceIndex) && !cursor.isNull(inodeIndex)) {
                    val expectedIdentity = PhysicalFileIdentity(
                        deviceId = cursor.getLong(deviceIndex),
                        inode = cursor.getLong(inodeIndex),
                    )
                    if (live.physicalIdentity != expectedIdentity) {
                        return@synchronized null
                    }
                }

                if (!cursor.isNull(ctimeSecondsIndex) && !cursor.isNull(ctimeNanosIndex)) {
                    val expectedRevision = StrongFileRevision(
                        physicalIdentity = live.physicalIdentity ?: return@synchronized null,
                        changeTimeSeconds = cursor.getLong(ctimeSecondsIndex),
                        changeTimeNanos = cursor.getLong(ctimeNanosIndex),
                    )
                    if (live.revision != expectedRevision) {
                        return@synchronized null
                    }
                }
            }
        }
        if (directoryCount == 0) return@synchronized null

        cancellationCheck?.invoke()
        // Directory fingerprints are the structural invalidation boundary for
        // persistent reuse. If they are unchanged (and MediaStore generation
        // did not change), hydrate file metadata directly from SQLite instead
        // of issuing one filesystem stat per persisted file. Read-only views
        // may therefore be bounded-stale within the persistent TTL; every
        // destructive/hash-sensitive path still revalidates the live file
        // revision before acting.
        val files = ArrayList<IndexedFile>()
        var fileCount = 0
        db.query(
            TABLE_FILES,
            arrayOf(
                COL_PATH,
                COL_SIZE,
                COL_MODIFIED,
                COL_DEVICE_ID,
                COL_INODE,
                COL_CTIME_SECONDS,
                COL_CTIME_NANOS,
            ),
            null,
            null,
            null,
            null,
            null,
        ).use { cursor ->
            val pathIndex = cursor.getColumnIndexOrThrow(COL_PATH)
            val sizeIndex = cursor.getColumnIndexOrThrow(COL_SIZE)
            val modifiedIndex = cursor.getColumnIndexOrThrow(COL_MODIFIED)
            val deviceIndex = cursor.getColumnIndexOrThrow(COL_DEVICE_ID)
            val inodeIndex = cursor.getColumnIndexOrThrow(COL_INODE)
            val ctimeSecondsIndex = cursor.getColumnIndexOrThrow(COL_CTIME_SECONDS)
            val ctimeNanosIndex = cursor.getColumnIndexOrThrow(COL_CTIME_NANOS)

            while (cursor.moveToNext()) {
                fileCount++
                if (fileCount % CANCELLATION_CHECK_INTERVAL == 0) {
                    cancellationCheck?.invoke()
                }

                val physicalIdentity = if (
                    !cursor.isNull(deviceIndex) &&
                    !cursor.isNull(inodeIndex)
                ) {
                    PhysicalFileIdentity(
                        deviceId = cursor.getLong(deviceIndex),
                        inode = cursor.getLong(inodeIndex),
                    )
                } else {
                    null
                }
                val revision = if (
                    physicalIdentity != null &&
                    !cursor.isNull(ctimeSecondsIndex) &&
                    !cursor.isNull(ctimeNanosIndex)
                ) {
                    StrongFileRevision(
                        physicalIdentity = physicalIdentity,
                        changeTimeSeconds = cursor.getLong(ctimeSecondsIndex),
                        changeTimeNanos = cursor.getLong(ctimeNanosIndex),
                    )
                } else {
                    null
                }

                files += IndexedFile(
                    file = File(cursor.getString(pathIndex)),
                    size = cursor.getLong(sizeIndex),
                    modified = cursor.getLong(modifiedIndex),
                    revision = revision,
                    physicalIdentity = physicalIdentity,
                )
            }
        }

        PersistentInventorySnapshot(
            inventory = FileInventory(
                files = files,
                unreadable = meta(db, META_UNREADABLE)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                excludedDirectories =
                    meta(db, META_EXCLUDED)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            ),
            createdAtMillis = completedAt,
            mediaStoreGeneration = storedMediaGeneration,
        )
    }

    fun reconcileFull(
        root: File,
        inventory: FileInventory,
        completedAtMillis: Long,
        cancellationCheck: (() -> Unit)? = null,
        onMetrics: ((IndexReconcileDiagnostics) -> Unit)? = null,
        publishHealthy: ((() -> Unit) -> Boolean)? = null,
    ) = synchronized(lock) {
        cancellationCheck?.invoke()
        val startedNanos = if (onMetrics != null) SystemClock.elapsedRealtimeNanos() else 0L
        val db = helper.writableDatabase
        val rootPath = canonical(root)
        db.beginTransaction()
        try {
            val previousRoot = meta(db, META_ROOT_PATH)
            if (previousRoot != null && previousRoot != rootPath) {
                db.delete(TABLE_FILES, null, null)
                db.delete(TABLE_DIRECTORIES, null, null)
            }

            val generation = (meta(db, META_SCAN_GENERATION)?.toLongOrNull() ?: 0L) + 1L
            val filesStartedNanos = if (onMetrics != null) SystemClock.elapsedRealtimeNanos() else 0L
            var filesReused = 0
            var filesReplaced = 0
            // Prepared once per reconciliation. The exact strong-revision WHERE
            // predicate is unchanged; a mismatch still invalidates cached hashes
            // via the existing replacement path. SQLite also preserves the
            // transaction's atomicity and rollback behavior.
            db.compileStatement(
                "UPDATE $TABLE_FILES SET $COL_EXTENSION = ?, $COL_LAST_SEEN_GENERATION = ? " +
                    "WHERE $COL_PATH = ? AND $COL_SIZE = ? AND $COL_MODIFIED = ? " +
                    "AND $COL_DEVICE_ID = ? AND $COL_INODE = ? " +
                    "AND $COL_CTIME_SECONDS = ? AND $COL_CTIME_NANOS = ?",
            ).use { markSeen ->
                for ((fileIndex, item) in inventory.files.withIndex()) {
                    if (fileIndex % CANCELLATION_CHECK_INTERVAL == 0) {
                        cancellationCheck?.invoke()
                    }
                    val path = item.file.absolutePath
                    val extension = item.file.extension.lowercase(Locale.ROOT)
                    val revision = item.revision
                    val unchanged = if (revision != null) {
                        // Reuse the SAME compiled statement across this transaction
                        // instead of allocating ContentValues and compiling an UPDATE
                        // for each of ~88,000 unchanged file rows.
                        markSeen.clearBindings()
                        markSeen.bindString(1, extension)
                        markSeen.bindLong(2, generation)
                        markSeen.bindString(3, path)
                        markSeen.bindLong(4, item.size)
                        markSeen.bindLong(5, item.modified)
                        markSeen.bindLong(6, revision.physicalIdentity.deviceId)
                        markSeen.bindLong(7, revision.physicalIdentity.inode)
                        markSeen.bindLong(8, revision.changeTimeSeconds)
                        markSeen.bindLong(9, revision.changeTimeNanos)
                        markSeen.executeUpdateDelete()
                    } else {
                        0
                    }

                    if (unchanged == 0) {
                        filesReplaced++
                        val values = ContentValues().apply {
                            put(COL_PATH, path)
                            put(COL_SIZE, item.size)
                            put(COL_MODIFIED, item.modified)
                            put(COL_EXTENSION, extension)
                            val physicalIdentity = item.physicalIdentity
                            if (physicalIdentity != null) {
                                put(COL_DEVICE_ID, physicalIdentity.deviceId)
                                put(COL_INODE, physicalIdentity.inode)
                            } else {
                                putNull(COL_DEVICE_ID)
                                putNull(COL_INODE)
                            }
                            if (revision != null) {
                                put(COL_CTIME_SECONDS, revision.changeTimeSeconds)
                                put(COL_CTIME_NANOS, revision.changeTimeNanos)
                            } else {
                                putNull(COL_CTIME_SECONDS)
                                putNull(COL_CTIME_NANOS)
                            }
                            putNull(COL_SAMPLE_HASH)
                            putNull(COL_FULL_HASH)
                            put(COL_LAST_SEEN_GENERATION, generation)
                            put(COL_LAST_VERIFIED_AT, completedAtMillis)
                        }
                        db.insertWithOnConflict(
                            TABLE_FILES,
                            null,
                            values,
                            SQLiteDatabase.CONFLICT_REPLACE,
                        )
                    } else {
                        filesReused++
                    }
                }
            }
            val filesFinishedNanos = if (onMetrics != null) SystemClock.elapsedRealtimeNanos() else 0L

            for ((directoryIndex, directory) in inventory.directories.withIndex()) {
                if (directoryIndex % CANCELLATION_CHECK_INTERVAL == 0) {
                    cancellationCheck?.invoke()
                }
                val identity = directory.physicalIdentity
                val revision = directory.revision
                val values = ContentValues().apply {
                    put(COL_PATH, directory.file.absolutePath)
                    put(COL_MODIFIED, directory.modified)
                    if (identity != null) {
                        put(COL_DEVICE_ID, identity.deviceId)
                        put(COL_INODE, identity.inode)
                    } else {
                        putNull(COL_DEVICE_ID)
                        putNull(COL_INODE)
                    }
                    if (revision != null) {
                        put(COL_CTIME_SECONDS, revision.changeTimeSeconds)
                        put(COL_CTIME_NANOS, revision.changeTimeNanos)
                    } else {
                        putNull(COL_CTIME_SECONDS)
                        putNull(COL_CTIME_NANOS)
                    }
                    put(COL_LAST_SEEN_GENERATION, generation)
                }
                db.insertWithOnConflict(
                    TABLE_DIRECTORIES,
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }

            val directoriesFinishedNanos = if (onMetrics != null) SystemClock.elapsedRealtimeNanos() else 0L

            db.delete(
                TABLE_DIRECTORIES,
                "$COL_LAST_SEEN_GENERATION != ?",
                arrayOf(generation.toString()),
            )

            db.delete(
                TABLE_FILES,
                "$COL_LAST_SEEN_GENERATION != ?",
                arrayOf(generation.toString()),
            )

            putMeta(db, META_ROOT_PATH, rootPath)
            putMeta(db, META_SCAN_GENERATION, generation.toString())
            putMeta(db, META_LAST_COMPLETE_SCAN_AT, completedAtMillis.toString())
            putMeta(db, META_UNREADABLE, inventory.unreadable.toString())
            putMeta(db, META_EXCLUDED, inventory.excludedDirectories.toString())
            currentMediaStoreGeneration()?.let {
                putMeta(db, META_MEDIASTORE_GENERATION, it.toString())
            } ?: db.delete(TABLE_META, "$COL_META_KEY = ?", arrayOf(META_MEDIASTORE_GENERATION))

            db.setTransactionSuccessful()
            val finalizationFinishedNanos = if (onMetrics != null) SystemClock.elapsedRealtimeNanos() else 0L
            // Only emit after the SQLite commit and healthy-index marker succeed.
            // This callback never influences file selection, hashing or deletion.
            // A failed/cancelled transaction emits no misleading success metrics.
            db.endTransaction()
            val writeHealthy = { statePreferences.edit().putBoolean(KEY_DIRTY, false).apply() }
            val healthy = if (publishHealthy != null) publishHealthy(writeHealthy) else {
                cancellationCheck?.invoke()
                writeHealthy()
                true
            }
            if (!healthy) markStale()
            if (healthy && onMetrics != null) {
                val endedNanos = SystemClock.elapsedRealtimeNanos()
                fun millis(start: Long, end: Long): Long =
                    ((end - start).coerceAtLeast(0L) / 1_000_000L)
                onMetrics.invoke(
                    IndexReconcileDiagnostics(
                        totalMillis = millis(startedNanos, endedNanos),
                        fileRowsMillis = millis(filesStartedNanos, filesFinishedNanos),
                        directoryRowsMillis = millis(filesFinishedNanos, directoriesFinishedNanos),
                        finalizationMillis = millis(directoriesFinishedNanos, finalizationFinishedNanos),
                        commitMillis = millis(finalizationFinishedNanos, endedNanos),
                        filesReused = filesReused,
                        filesReplaced = filesReplaced,
                        directoriesWritten = inventory.directories.size,
                    ),
                )
            }
        } catch (error: Throwable) {
            // Roll back on any failure before the commit; do not emit diagnostics.
            if (db.inTransaction()) db.endTransaction()
            else markStale() // Includes failure after a successful SQLite commit.
            throw error
        }
    }

    fun markStale() {
        statePreferences.edit().putBoolean(KEY_DIRTY, true).apply()
    }


    /**
     * One isolated duplicate-scan session. Prepared SHA digests are revision-bound
     * and never authorize deletion; the scanner still revalidates live bytes.
     * A separate session avoids sharing unflushed state with a cancelled scan.
     */
    internal fun newScanCache(): DuplicateHashCache = ScanHashCache()

    private data class ScanHashes(var sample: String? = null, var full: String? = null)
    private data class ScanHashWrite(val item: IndexedFile, val column: String, val hash: String)

    private inner class ScanHashCache : DuplicateHashCache {
        private val hashes = HashMap<String, ScanHashes>()
        private val pending = ArrayList<ScanHashWrite>(HASH_WRITE_BATCH)
        private var prepared = false

        override fun prepare(items: List<IndexedFile>) = synchronized(lock) {
            check(!prepared) { "Duplicate scan cache can only be prepared once" }
            prepared = true
            val eligible = items.asSequence()
                .filter { it.revision != null }
                .distinctBy { it.file.absolutePath }
                .toList()
            if (eligible.isEmpty()) return@synchronized

            val db = helper.readableDatabase
            // SQLite's bind limit varies by Android release: stay well below 999.
            for (batch in eligible.chunked(HASH_READ_BATCH)) {
                val expected = batch.associateBy { it.file.absolutePath }
                val placeholders = List(batch.size) { "?" }.joinToString(",")
                db.query(
                    TABLE_FILES,
                    arrayOf(
                        COL_PATH, COL_SIZE, COL_MODIFIED, COL_DEVICE_ID, COL_INODE,
                        COL_CTIME_SECONDS, COL_CTIME_NANOS, COL_SAMPLE_HASH, COL_FULL_HASH,
                    ),
                    "$COL_PATH IN ($placeholders)",
                    batch.map { it.file.absolutePath }.toTypedArray(),
                    null, null, null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val path = cursor.getString(0)
                        val item = expected[path] ?: continue
                        val revision = item.revision ?: continue
                        if (
                            cursor.getLong(1) != item.size ||
                            cursor.getLong(2) != item.modified ||
                            cursor.isNull(3) || cursor.getLong(3) != revision.physicalIdentity.deviceId ||
                            cursor.isNull(4) || cursor.getLong(4) != revision.physicalIdentity.inode ||
                            cursor.isNull(5) || cursor.getLong(5) != revision.changeTimeSeconds ||
                            cursor.isNull(6) || cursor.getLong(6) != revision.changeTimeNanos
                        ) continue
                        hashes[path] = ScanHashes(
                            sample = if (cursor.isNull(7)) null else cursor.getString(7),
                            full = if (cursor.isNull(8)) null else cursor.getString(8),
                        )
                    }
                }
            }
        }

        override fun sampleHash(item: IndexedFile): String? = synchronized(lock) {
            if (item.revision == null) null else hashes[item.file.absolutePath]?.sample
        }

        override fun fullHash(item: IndexedFile): String? = synchronized(lock) {
            if (item.revision == null) null else hashes[item.file.absolutePath]?.full
        }

        override fun putSampleHash(item: IndexedFile, hash: String) =
            queue(item, COL_SAMPLE_HASH, hash)

        override fun putFullHash(item: IndexedFile, hash: String) =
            queue(item, COL_FULL_HASH, hash)

        private fun queue(item: IndexedFile, column: String, hash: String) = synchronized(lock) {
            if (!prepared || item.revision == null || hash.length != 64) return@synchronized
            val record = hashes.getOrPut(item.file.absolutePath) { ScanHashes() }
            if (column == COL_SAMPLE_HASH) record.sample = hash else record.full = hash
            pending += ScanHashWrite(item, column, hash)
            if (pending.size >= HASH_WRITE_BATCH) flushPending()
        }

        override fun flush() = synchronized(lock) { flushPending() }

        private fun flushPending() {
            if (pending.isEmpty()) return
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                for ((item, column, hash) in pending) {
                    val revision = item.revision ?: continue
                    val values = ContentValues().apply {
                        put(column, hash)
                        put(COL_LAST_VERIFIED_AT, System.currentTimeMillis())
                    }
                    db.update(
                        TABLE_FILES, values,
                        "$COL_PATH = ? AND $COL_SIZE = ? AND $COL_MODIFIED = ? " +
                            "AND $COL_DEVICE_ID = ? AND $COL_INODE = ? " +
                            "AND $COL_CTIME_SECONDS = ? AND $COL_CTIME_NANOS = ?",
                        arrayOf(
                            item.file.absolutePath,
                            item.size.toString(),
                            item.modified.toString(),
                            revision.physicalIdentity.deviceId.toString(),
                            revision.physicalIdentity.inode.toString(),
                            revision.changeTimeSeconds.toString(),
                            revision.changeTimeNanos.toString(),
                        ),
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            pending.clear()
        }
    }

    override fun sampleHash(item: IndexedFile): String? =
        boundHash(item, COL_SAMPLE_HASH)

    override fun fullHash(item: IndexedFile): String? =
        boundHash(item, COL_FULL_HASH)

    override fun putSampleHash(item: IndexedFile, hash: String) {
        putBoundHash(item, COL_SAMPLE_HASH, hash)
    }

    override fun putFullHash(item: IndexedFile, hash: String) {
        putBoundHash(item, COL_FULL_HASH, hash)
    }

    private fun boundHash(item: IndexedFile, column: String): String? = synchronized(lock) {
        val revision = item.revision ?: return@synchronized null
        helper.readableDatabase.query(
            TABLE_FILES,
            arrayOf(column),
            "$COL_PATH = ? AND $COL_SIZE = ? AND $COL_MODIFIED = ? " +
                "AND $COL_DEVICE_ID = ? AND $COL_INODE = ? " +
                "AND $COL_CTIME_SECONDS = ? AND $COL_CTIME_NANOS = ?",
            arrayOf(
                item.file.absolutePath,
                item.size.toString(),
                item.modified.toString(),
                revision.physicalIdentity.deviceId.toString(),
                revision.physicalIdentity.inode.toString(),
                revision.changeTimeSeconds.toString(),
                revision.changeTimeNanos.toString(),
            ),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) null
            else cursor.getString(0)?.takeIf { it.isNotBlank() }
        }
    }

    private fun putBoundHash(
        item: IndexedFile,
        column: String,
        hash: String,
    ) = synchronized(lock) {
        if (hash.length != 64) return@synchronized
        val revision = item.revision ?: return@synchronized
        val values = ContentValues().apply {
            put(column, hash)
            put(COL_LAST_VERIFIED_AT, System.currentTimeMillis())
        }
        helper.writableDatabase.update(
            TABLE_FILES,
            values,
            "$COL_PATH = ? AND $COL_SIZE = ? AND $COL_MODIFIED = ? " +
                "AND $COL_DEVICE_ID = ? AND $COL_INODE = ? " +
                "AND $COL_CTIME_SECONDS = ? AND $COL_CTIME_NANOS = ?",
            arrayOf(
                item.file.absolutePath,
                item.size.toString(),
                item.modified.toString(),
                revision.physicalIdentity.deviceId.toString(),
                revision.physicalIdentity.inode.toString(),
                revision.changeTimeSeconds.toString(),
                revision.changeTimeNanos.toString(),
            ),
        )
    }

    private fun currentMediaStoreGeneration(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            MediaStore.getGeneration(appContext, MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }.getOrNull()
    }

    private fun meta(db: SQLiteDatabase, key: String): String? =
        db.query(
            TABLE_META,
            arrayOf(COL_META_VALUE),
            "$COL_META_KEY = ?",
            arrayOf(key),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun putMeta(db: SQLiteDatabase, key: String, value: String) {
        val values = ContentValues().apply {
            put(COL_META_KEY, key)
            put(COL_META_VALUE, value)
        }
        db.insertWithOnConflict(
            TABLE_META,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun canonical(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private class StorageIndexOpenHelper(
        context: Context,
        databaseName: String,
    ) : SQLiteOpenHelper(context, databaseName, null, DATABASE_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE $TABLE_FILES (
                    $COL_PATH TEXT PRIMARY KEY NOT NULL,
                    $COL_SIZE INTEGER NOT NULL,
                    $COL_MODIFIED INTEGER NOT NULL,
                    $COL_EXTENSION TEXT NOT NULL,
                    $COL_DEVICE_ID INTEGER,
                    $COL_INODE INTEGER,
                    $COL_CTIME_SECONDS INTEGER,
                    $COL_CTIME_NANOS INTEGER,
                    $COL_SAMPLE_HASH TEXT,
                    $COL_FULL_HASH TEXT,
                    $COL_LAST_SEEN_GENERATION INTEGER NOT NULL,
                    $COL_LAST_VERIFIED_AT INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE $TABLE_META (
                    $COL_META_KEY TEXT PRIMARY KEY NOT NULL,
                    $COL_META_VALUE TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX idx_storage_files_size ON $TABLE_FILES($COL_SIZE)",
            )
            db.execSQL(
                "CREATE INDEX idx_storage_files_extension ON $TABLE_FILES($COL_EXTENSION)",
            )
            createDirectoriesTable(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            var version = oldVersion
            if (version < 2) {
                createDirectoriesTable(db)
                version = 2
            }
            if (version != newVersion) {
                throw IllegalStateException(
                    "Storage index migration required: $oldVersion -> $newVersion",
                )
            }
        }

        private fun createDirectoriesTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_DIRECTORIES (
                    $COL_PATH TEXT PRIMARY KEY NOT NULL,
                    $COL_MODIFIED INTEGER NOT NULL,
                    $COL_DEVICE_ID INTEGER,
                    $COL_INODE INTEGER,
                    $COL_CTIME_SECONDS INTEGER,
                    $COL_CTIME_NANOS INTEGER,
                    $COL_LAST_SEEN_GENERATION INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
    }

    private companion object {
        const val DATABASE_NAME = "storage_index.db"
        const val DATABASE_VERSION = 2
        const val INDEX_STATE_PREFERENCES_PREFIX = "storage_index_state_"
        const val KEY_DIRTY = "index_dirty"
        const val CANCELLATION_CHECK_INTERVAL = 128
        const val HASH_READ_BATCH = 250
        const val HASH_WRITE_BATCH = 64

        const val TABLE_FILES = "indexed_files"
        const val TABLE_DIRECTORIES = "indexed_directories"
        const val TABLE_META = "index_meta"

        const val COL_PATH = "path"
        const val COL_SIZE = "size_bytes"
        const val COL_MODIFIED = "modified_at"
        const val COL_EXTENSION = "extension"
        const val COL_DEVICE_ID = "device_id"
        const val COL_INODE = "inode"
        const val COL_CTIME_SECONDS = "ctime_seconds"
        const val COL_CTIME_NANOS = "ctime_nanos"
        const val COL_SAMPLE_HASH = "sample_hash"
        const val COL_FULL_HASH = "full_hash"
        const val COL_LAST_SEEN_GENERATION = "last_seen_generation"
        const val COL_LAST_VERIFIED_AT = "last_verified_at"

        const val COL_META_KEY = "meta_key"
        const val COL_META_VALUE = "meta_value"

        const val META_ROOT_PATH = "root_path"
        const val META_SCAN_GENERATION = "scan_generation"
        const val META_LAST_COMPLETE_SCAN_AT = "last_complete_scan_at"
        const val META_MEDIASTORE_GENERATION = "mediastore_generation"
        const val META_UNREADABLE = "unreadable"
        const val META_EXCLUDED = "excluded"
    }
}
