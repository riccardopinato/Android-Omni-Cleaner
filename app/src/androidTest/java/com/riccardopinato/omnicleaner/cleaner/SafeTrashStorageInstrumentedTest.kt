package com.riccardopinato.omnicleaner.cleaner

import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeTrashStorageInstrumentedTest {
    /**
     * Synthetic Android runtime fixture only. Tests the real Java File API
     * under app-owned storage, not OEM shared-storage access or user data.
     */
    @Test
    fun fiftyMebibyteApkCanBeRestoredThenPurgedOnAndroidRuntime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Only a disposable debug emulator may provision its test-only AppOp.
        // On physical devices require actual owner-authorized broad access.
        val emulator = Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish" ||
            Build.PRODUCT.contains("sdk_gphone") ||
            Build.FINGERPRINT.contains("emulator", ignoreCase = true)
        val provisioned = emulator && context.packageName.endsWith(".debug") &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val appOpResult = if (provisioned) {
            val packageName = context.packageName
            // UiAutomation executes an argv command directly (not a shell).
            // Verify AppOp readback rather than an unavailable shell exit code.
            fun output(command: String): String =
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand(command),
                ).bufferedReader().use { it.readText().trim() }
            output("appops set $packageName MANAGE_EXTERNAL_STORAGE allow")
            output("appops get $packageName MANAGE_EXTERNAL_STORAGE")
        } else {
            "AppOp unchanged (not a disposable debug emulator)"
        }
        if (provisioned) {
            val allowed = Regex("""(?:^|\s)MANAGE_EXTERNAL_STORAGE:\s*allow(?:;|\s|$)""")
            assertTrue(
                "Synthetic QA AppOp readback not allowed: $appOpResult",
                allowed.containsMatchIn(appOpResult),
            )
        }

        // AppOps acceptance is not equivalent to effective mounted storage
        // access. Allow bounded settling of that setup, never repeat mutation
        // assertions or skip a denied/unavailable storage fixture.
        val root = File(StorageAccess.primaryRoot(), "OmniCleanerQA-${UUID.randomUUID()}")
        try {
            val deadline = SystemClock.elapsedRealtime() + 5_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (StorageAccess.hasBroadAccess(context) &&
                    (root.isDirectory || root.mkdirs())) break
                SystemClock.sleep(100L)
            }
            assertTrue(
                "Shared-storage fixture requires authorized Deep Cleaning; " +
                    "health=${StorageAccess.capabilityHealth(context)}; appOp=$appOpResult",
                StorageAccess.hasBroadAccess(context) && root.isDirectory,
            )
            val trash = File(root, "safe-trash")
            val file = File(root, "fixture.apk")
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(50L * 1024L * 1024L)
                raf.seek(25L * 1024L * 1024L)
                raf.write(byteArrayOf(16, 32, 64, 127))
            }
            val manager = SafeTrashManager.forTests(trash, root)
            assertNotNull(manager.moveToTrash(file))
            assertFalse(file.exists())
            assertEquals(1, manager.inspect().entries.size)

            val restored = manager.restore(manager.listEntries().single().id)
            assertEquals(SafeTrashRestoreStatus.RESTORED, restored.status)
            assertTrue(file.exists())
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(25L * 1024L * 1024L)
                assertEquals(16, raf.read())
                assertEquals(32, raf.read())
                assertEquals(64, raf.read())
                assertEquals(127, raf.read())
            }

            assertNotNull(manager.moveToTrash(file))
            val result = manager.purgeApproved(manager.listEntries().single())
            assertEquals(SafeTrashPurgeStatus.DELETED, result.status)
            assertEquals(50L * 1024L * 1024L, result.reclaimedBytes)
            assertFalse(file.exists())
            assertTrue(manager.listEntries().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun safeTrashIsNotAppPrivateStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val trash = StorageAccess.safeTrashRoot().canonicalFile
        val privateFiles = context.filesDir.canonicalFile

        assertFalse(trash.path.startsWith(privateFiles.path))
        assertTrue(trash.path.contains(StorageAccess.APP_MANAGED_DIRECTORY))
        assertTrue(trash.path.endsWith(StorageAccess.SAFE_TRASH_DIRECTORY))
    }
}
