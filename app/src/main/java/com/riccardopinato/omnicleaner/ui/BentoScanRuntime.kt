package com.riccardopinato.omnicleaner.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.riccardopinato.omnicleaner.MainActivity
import com.riccardopinato.omnicleaner.R
import com.riccardopinato.omnicleaner.localization.AppLanguage
import com.riccardopinato.omnicleaner.cleaner.StorageAccess
import com.riccardopinato.omnicleaner.cleaner.StorageInventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val scanIds = setOf("storage", "duplicates", "large", "folders")

internal fun recoveredBentoScans(active: String?, waiting: List<String>): List<String> =
    (listOfNotNull(active) + waiting).filter { it in scanIds }.distinct()

/** Cancellation may arrive before the process has restored any completion history.
 * Clear only FIFO keys and require a durable acknowledgement before claiming success.
 */
internal fun clearPersistedBentoQueue(preferences: SharedPreferences): Boolean = try {
    val editor = preferences.edit()
    editor.remove("active")
    editor.remove("pending")
    editor.commit()
} catch (_: RuntimeException) {
    false
}

/**
 * Shared application-scoped scanner. The Activity and foreground service observe
 * the SAME CleanerController, avoiding competing scans or fabricated home counts.
 * FIFO is persisted for recovery; Android may still stop work under platform limits.
 */
internal object BentoScanRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: CleanerController? = null
    private var ownedGeneration: Long? = null
    private var processing: Job? = null

    var activeId by mutableStateOf<String?>(null)
        private set
    var pending by mutableStateOf<List<String>>(emptyList())
        private set
    var completedAt by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var lastFailure by mutableStateOf<String?>(null)
        private set
    var cancellationUnconfirmed by mutableStateOf(false)
        private set

    // Never persisted: a recovered FIFO does not imply a running foreground service.
    var serviceRequested by mutableStateOf(false)
        private set

    fun dismissFailure() {
        if (!cancellationUnconfirmed) lastFailure = null
    }

    @Synchronized
    fun controller(context: Context): CleanerController {
        val existing = engine
        if (existing != null) return existing
        val app = context.applicationContext
        StorageInventoryRepository.initialize(app)
        val prefs = app.getSharedPreferences("omni_color_bento_v2_scans", Context.MODE_PRIVATE)
        pending = recoveredBentoScans(
            prefs.getString("active", null),
            prefs.getString("pending", "").orEmpty().split(","),
        )
        completedAt = prefs.getString("completed", "").orEmpty().split(";")
            .mapNotNull { value ->
                val item = value.split(":")
                val time = item.getOrNull(1)?.toLongOrNull()
                if (item.size == 2 && item[0] in scanIds && time != null) item[0] to time else null
            }.toMap()
        val created = CleanerController(app, scope)
        engine = created
        return created
    }

    private fun persist(context: Context) {
        context.applicationContext.getSharedPreferences("omni_color_bento_v2_scans", Context.MODE_PRIVATE)
            .edit()
            .putString("pending", pending.joinToString(","))
            .putString("active", activeId.orEmpty())
            .putString("completed", completedAt.entries.joinToString(";") { "${it.key}:${it.value}" })
            .apply()
    }

    internal fun canStartQueuedWork(): Boolean = !cancellationUnconfirmed

    fun enqueue(context: Context, id: String): Boolean {
        if (id !in scanIds || !canStartQueuedWork()) return false
        val controller = controller(context)
        controller.refreshAccessAndStorage()
        if (!controller.state.hasBroadAccess) {
            lastFailure = AppLanguage.wrap(context).getString(
                if (controller.state.storageCapability.canRequestDeepAccess) R.string.bg_scan_permission_missing
                else R.string.standard_cleaning_unavailable,
            )
            return false
        }
        if (id != activeId && id !in pending) {
            pending = pending + id
            persist(context)
        }
        // The active worker drains the same FIFO. A second start would reset its notification.
        if (serviceRequested) return true
        val intent = Intent(context.applicationContext, BentoScanService::class.java)
        val accepted = try {
            if (Build.VERSION.SDK_INT >= 26) context.applicationContext.startForegroundService(intent)
            else context.applicationContext.startService(intent)
        } catch (_: RuntimeException) {
            null
        }
        if (accepted == null) {
            lastFailure = AppLanguage.wrap(context).getString(R.string.bg_scan_start_blocked)
            return false
        }
        serviceRequested = true
        lastFailure = null
        return true
    }

    private fun stopWorker() {
        // Detach the waiter BEFORE cancelling its scan. In particular a timeout while
        // waiting for an unrelated manual scan must not start pending work on a stopped service.
        processing?.cancel()
        processing = null
        val scanner = engine
        if (scanner != null && activeId != null && scanner.scanGeneration == ownedGeneration) {
            scanner.cancelScan()
        }
        ownedGeneration = null
        activeId = null
        serviceRequested = false
    }

    fun cancel(context: Context): Boolean = cancelQueue(
        context,
        context.applicationContext.getSharedPreferences("omni_color_bento_v2_scans", Context.MODE_PRIVATE),
    ) { context.applicationContext.stopService(Intent(context, BentoScanService::class.java)) }

    internal fun cancelQueue(
        context: Context,
        preferences: SharedPreferences,
        stopService: () -> Unit,
    ): Boolean {
        stopWorker()
        pending = emptyList()
        val confirmed = clearPersistedBentoQueue(preferences)
        cancellationUnconfirmed = !confirmed
        lastFailure = if (confirmed) null else AppLanguage.wrap(context)
            .getString(R.string.bg_scan_cancel_unconfirmed)
        stopService()
        return confirmed
    }

    private fun isComplete(id: String, state: CleanerUiState) = when (id) {
        "storage" -> state.overview != null
        "duplicates" -> state.duplicatesScanned
        "large" -> state.bigFilesScanned
        "folders" -> state.foldersScanned
        else -> false
    }

    fun start(service: BentoScanService) {
        if (!canStartQueuedWork()) {
            service.finish()
            return
        }
        val scanner = controller(service)
        if (processing?.isActive == true) return
        serviceRequested = true
        processing = scope.launch {
            while (isActive && pending.isNotEmpty()) {
                // Wait for the actual job, including a manual scan not yet reflected in UI.
                // Recheck because a manual scan may have been replaced while awaiting it.
                while (isActive) {
                    val running = scanner.scanJobFor(scanner.scanGeneration)?.takeIf { it.isActive } ?: break
                    running.join()
                }
                if (!isActive) break
                val id = pending.firstOrNull() ?: break
                // Permission or shared storage can disappear while queued (including
                // while waiting for a manual analysis). Check before consuming the ID.
                val capability = StorageAccess.capabilityHealth(service)
                if (capability != scanner.state.storageCapability) {
                    scanner.refreshAccessAndStorage(capability)
                }
                if (!capability.deepScanAvailable || !scanner.state.hasBroadAccess) {
                    lastFailure = AppLanguage.wrap(service).getString(
                        if (capability.canRequestDeepAccess) R.string.bg_scan_permission_missing
                        else R.string.standard_cleaning_unavailable,
                    )
                    // Keep the FIFO in memory and on disk. Only an explicit resume
                    // through Home may retry after access returns.
                    break
                }
                pending = pending.drop(1)
                activeId = id
                persist(service)
                service.updateNotice(id, pending.size, scanner.state.indexedFilesChecked)
                val priorGeneration = scanner.scanGeneration
                when (id) {
                    "storage" -> scanner.scanOverview()
                    "duplicates" -> scanner.scanDuplicates()
                    "large" -> scanner.scanBigFiles()
                    "folders" -> scanner.scanFolders()
                }
                ownedGeneration = scanner.scanGeneration.takeIf { it != priorGeneration }
                val execution = ownedGeneration?.let(scanner::scanJobFor)
                val accessToken = ownedGeneration?.let(scanner::accessTokenFor)
                // Nested Main.immediate launches can queue their first execution
                // until this coroutine suspends. Observe progress for the notice,
                // but never use a snapshot of the UI's "scanning" flag to finish.
                val noticeJob = launch {
                    snapshotFlow { scanner.state.indexedFilesChecked to scanner.state.scanning }
                        .distinctUntilChanged()
                        .collect { (files, _) ->
                            if (activeId == id) service.updateNotice(id, pending.size, files)
                        }
                }
                try {
                    execution?.join()
                } finally {
                    noticeJob.cancel()
                }
                if (activeId != id) break // explicit user cancellation
                scanner.hasLiveDeepAccess()
                if (accessToken?.revoked == true || !scanner.state.hasBroadAccess) {
                    pending = recoveredBentoScans(id, pending)
                    ownedGeneration = null
                    activeId = null
                    lastFailure = AppLanguage.wrap(service).getString(R.string.bg_scan_permission_missing)
                    persist(service)
                    break
                }
                if (execution != null && !execution.isCancelled &&
                    scanner.scanGeneration == ownedGeneration &&
                    scanner.state.error == null && isComplete(id, scanner.state)
                ) {
                    completedAt = completedAt + (id to System.currentTimeMillis())
                } else {
                    lastFailure = AppLanguage.wrap(service).getString(R.string.bg_scan_failed, service.localizedScanName(id))
                }
                ownedGeneration = null
                activeId = null
                persist(service)
            }
            serviceRequested = false
            service.finish()
        }
    }

    internal fun runCurrentTimeout(onCurrent: () -> Unit, stopService: () -> Unit) {
        // A delayed timeout after cancellation or on a cold service must
        // never requeue work, overwrite completion history, or clear a failure.
        if (serviceRequested && !cancellationUnconfirmed) onCurrent()
        stopService()
    }

    fun interruptedForTimeout(service: Service) = runCurrentTimeout(
        onCurrent = {
            pending = recoveredBentoScans(activeId, pending)
            stopWorker()
            lastFailure = AppLanguage.wrap(service).getString(R.string.bg_scan_timeout)
            persist(service)
        },
        stopService = { service.stopSelf() },
    )
}

/**
 * One foreground notification for a whole user-initiated FIFO queue.
 * Never performs deletion, never starts from BOOT_COMPLETED.
 */
internal class BentoScanService : Service() {
    private val channel = "omni_bento_scans"
    private val notificationId = 8102
    private var lastNoticeAt = 0L

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(channel, localizedText(R.string.bg_scan_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            BentoScanRuntime.cancel(this)
            return START_NOT_STICKY
        }
        val notice = makeNotification(localizedText(R.string.bg_scan_preparing), 0, 0)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(notificationId, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(notificationId, notice)
        }
        BentoScanRuntime.start(this)
        return START_STICKY
    }

    fun updateNotice(id: String, queued: Int, files: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNoticeAt < 900L) return
        lastNoticeAt = now
        val label = localizedScanName(id)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, makeNotification(label, queued, files))
    }

    fun localizedScanName(id: String): String = localizedText(when (id) {
        "storage" -> R.string.module_storage_overview
        "duplicates" -> R.string.module_duplicates
        "large" -> R.string.module_large_files
        "folders" -> R.string.module_folders
        else -> R.string.nav_clean
    })

    private fun localizedText(resource: Int, vararg args: Any): String =
        AppLanguage.wrap(this).getString(resource, *args)

    private fun makeNotification(name: String, queued: Int, files: Int): Notification {
        val pendingActivity = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = Intent(this, BentoScanService::class.java).setAction(ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(
            this, 1, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            else Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(localizedText(R.string.bg_scan_notification_title, name))
            .setContentText(
                if (files > 0) localizedText(R.string.bg_scan_notification_files, files, queued)
                else localizedText(R.string.bg_scan_notification_active, queued),
            )
            .setContentIntent(pendingActivity)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, localizedText(R.string.cancel), cancelPending)
            .build()
    }

    fun finish() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        BentoScanRuntime.interruptedForTimeout(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_CANCEL = "com.riccardopinato.omnicleaner.BENTO_CANCEL"
    }
}
