package com.riccardopinato.omnicleaner.ui

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real preferences, isolated fixture. No scans or user files are touched. */
@RunWith(AndroidJUnit4::class)
class DuplicateScanRecoveryStoreInstrumentedTest {
    @Test fun oldCompletionCannotClearSameScopeReplacement() = withFixture { store, root, _ ->
        val mode = DuplicateScanMode.REUSE_VERIFIED_INDEX
        val first = store.reserveRequest()
        assertTrue(store.begin(root, "jpg", mode, first))
        val replacement = store.reserveRequest()
        assertNotEquals(first, replacement)
        assertTrue(store.begin(root, "jpg", mode, replacement))

        store.complete(root, "jpg", mode, first)
        assertEquals(PendingDuplicateScan(root.absolutePath, "jpg", mode), store.pendingFor(root))

        store.complete(root, "jpg", mode, replacement)
        assertNull(store.pendingFor(root))
    }

    @Test fun lateOlderBeginCannotOverwriteReplacement() = withFixture { store, root, _ ->
        val first = store.reserveRequest()
        val replacement = store.reserveRequest()
        val mode = DuplicateScanMode.REFRESH_INVENTORY
        assertTrue(store.begin(root, "png", mode, replacement))

        assertFalse(store.begin(root, "jpg", DuplicateScanMode.REUSE_VERIFIED_INDEX, first))
        assertEquals(PendingDuplicateScan(root.absolutePath, "png", mode), store.pendingFor(root))
        store.complete(root, "jpg", DuplicateScanMode.REUSE_VERIFIED_INDEX, first)
        assertEquals(PendingDuplicateScan(root.absolutePath, "png", mode), store.pendingFor(root))

        store.complete(root, "png", mode, replacement)
        assertNull(store.pendingFor(root))
    }

    @Test fun legacyPendingMarkerRemainsReadableAndCanBeResumed() = withFixture { store, root, prefs ->
        val mode = DuplicateScanMode.REUSE_VERIFIED_INDEX
        assertTrue(prefs.edit()
            .putString("root", root.absolutePath)
            .putString("extension", "jpg")
            .putString("mode", mode.name)
            .putBoolean("pending", true)
            .commit())
        assertEquals(PendingDuplicateScan(root.absolutePath, "jpg", mode), store.pendingFor(root))

        val resumed = store.reserveRequest()
        assertTrue(store.begin(root, "jpg", mode, resumed))
        store.complete(root, "jpg", mode, resumed)
        assertNull(store.pendingFor(root))
    }

    private fun withFixture(block: (DuplicateScanRecoveryStore, File, android.content.SharedPreferences) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "fixture_duplicate_recovery_${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val root = File(context.cacheDir, "duplicate_recovery_fixture_not_created")
        try {
            block(DuplicateScanRecoveryStore(context, name), root, prefs)
        } finally {
            assertTrue(prefs.edit().clear().commit())
        }
    }
}
