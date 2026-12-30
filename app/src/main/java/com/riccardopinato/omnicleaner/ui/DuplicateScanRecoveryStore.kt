package com.riccardopinato.omnicleaner.ui

import android.content.Context
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * The marker records an unfinished request, NOT a trustworthy inventory or
 * scan cursor. On restart the scanner rediscovers the live inventory and may
 * reuse only strongly revision-bound hashes from the separate SQLite index.
 */
internal enum class DuplicateScanMode { REUSE_VERIFIED_INDEX, REFRESH_INVENTORY }

internal data class PendingDuplicateScan(
    val rootPath: String,
    val extension: String?,
    val mode: DuplicateScanMode,
)

internal class DuplicateScanRecoveryStore(
    context: Context,
    name: String = PREFS_NAME,
) {
    private val preferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val markerLock = Any()
    private val latestRequest = AtomicReference<String?>(null)

    /** Reserve on the controller thread before dispatching marker I/O. */
    fun reserveRequest(): String = UUID.randomUUID().toString().also(latestRequest::set)

    fun pendingFor(root: File): PendingDuplicateScan? {
        if (!preferences.getBoolean(KEY_PENDING, false)) return null
        val path = preferences.getString(KEY_ROOT, null) ?: return null
        if (path != root.absolutePath) return null
        val mode = runCatching {
            DuplicateScanMode.valueOf(preferences.getString(KEY_MODE, null) ?: "")
        }.getOrNull() ?: return null
        val extension = preferences.getString(KEY_EXTENSION, null)
        if (extension != null && !extension.matches(Regex("[a-z0-9]{1,12}"))) return null
        return PendingDuplicateScan(path, extension, mode)
    }

    /** Persist before expensive work; execute on Dispatchers.IO. */
    fun begin(root: File, extension: String?, mode: DuplicateScanMode, requestId: String): Boolean =
        synchronized(markerLock) {
            require(extension == null || extension.matches(Regex("[a-z0-9]{1,12}")))
            // A cancelled older IO dispatch must not replace a newer request.
            if (latestRequest.get() != requestId) return@synchronized false
            check(
                preferences.edit()
                    .putString(KEY_ROOT, root.absolutePath)
                    .putString(KEY_EXTENSION, extension)
                    .putString(KEY_MODE, mode.name)
                    .putString(KEY_REQUEST_ID, requestId)
                    .putBoolean(KEY_PENDING, true)
                    .commit()
            ) { "Could not persist duplicate scan recovery marker" }
            true
        }

    /** Compare and clear the exact durable request in the same critical section. */
    fun complete(root: File, extension: String?, mode: DuplicateScanMode, requestId: String) {
        synchronized(markerLock) {
            if (preferences.getString(KEY_REQUEST_ID, null) != requestId) return@synchronized
            val pending = pendingFor(root) ?: return@synchronized
            if (pending.extension != extension || pending.mode != mode) return@synchronized
            check(preferences.edit().clear().commit()) { "Could not clear duplicate scan recovery marker" }
        }
    }

    private companion object {
        const val PREFS_NAME = "duplicate_scan_recovery_v2"
        const val KEY_PENDING = "pending"
        const val KEY_ROOT = "root"
        const val KEY_EXTENSION = "extension"
        const val KEY_MODE = "mode"
        const val KEY_REQUEST_ID = "request_id"
    }
}
