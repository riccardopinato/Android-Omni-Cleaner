package com.riccardopinato.omnicleaner.ui.redesign

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riccardopinato.omnicleaner.R
import com.riccardopinato.omnicleaner.cleaner.StorageAccess
import com.riccardopinato.omnicleaner.gallery.GalleryController
import com.riccardopinato.omnicleaner.ui.BentoScanRuntime
import com.riccardopinato.omnicleaner.ui.BentoScanService
import com.riccardopinato.omnicleaner.ui.CleanerUiState
import com.riccardopinato.omnicleaner.ui.recoveredBentoScans
import com.riccardopinato.omnicleaner.ui.theme.OmniCleanerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Home controls on the disposable matrix emulator. Never dispatch scans or open user files. */
@RunWith(AndroidJUnit4::class)
class BentoQueueInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun restoredQueueNeedsExplicitResumeAndEachTileDispatchesItsOwnAction() {
        assertTrue(
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("sdk_gphone"),
        )
        val context = compose.activity.applicationContext
        val prefs = context.getSharedPreferences("omni_color_bento_v2_scans", Context.MODE_PRIVATE)
        assertTrue(prefs.getString("active", null).isNullOrEmpty())
        assertTrue(prefs.getString("pending", null).isNullOrEmpty())
        val scans = mutableListOf<String>()
        val tools = mutableListOf<String>()
        prefs.edit().putString("active", "duplicates")
            .putString("pending", "large,trash,duplicates,large").apply()
        // Real worker startup with access already unavailable, as can happen
        // after Android restarts a service. No personal storage can be read.
        assertFalse(StorageAccess.hasBroadAccess(context))
        val scanner = compose.runOnIdle { BentoScanRuntime.controller(context) }
        val generation = compose.runOnIdle { scanner.scanGeneration }
        compose.runOnIdle {
            ContextCompat.startForegroundService(context, Intent(context, BentoScanService::class.java))
        }
        compose.waitUntil(timeoutMillis = 20_000) { BentoScanRuntime.lastFailure != null && !BentoScanRuntime.serviceRequested }
        compose.runOnIdle {
            assertEquals(generation, scanner.scanGeneration)
            assertFalse(scanner.state.scanning)
            assertTrue(BentoScanRuntime.completedAt.isEmpty())
            assertEquals(listOf("duplicates", "large"), BentoScanRuntime.pending)
            assertEquals(
                listOf("duplicates", "large"),
                recoveredBentoScans(
                    prefs.getString("active", null),
                    prefs.getString("pending", "").orEmpty().split(","),
                ),
            )
            BentoScanRuntime.dismissFailure()
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val gallery = remember { GalleryController(context, scope) }
            OmniCleanerTheme(darkTheme = false) {
                OmniBentoV2Home(
                    state = CleanerUiState(hasBroadAccess = true),
                    galleryController = gallery,
                    premium = false,
                    dark = false,
                    onOpenSettings = {},
                    onRefresh = {},
                    onEnableDeepClean = {},
                    onOpenTile = { tools.add(it) },
                    onScanTile = { scans.add(it) },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.bento_v2_paused)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.bento_v2_scanning)).assertDoesNotExist()
        compose.onNodeWithTag("omni_bento_v2_duplicates").performClick()
        val expected = listOf(R.string.scan_duplicates, R.string.scan_big_files)
            .joinToString { context.getString(it) }
        compose.onNodeWithText(context.getString(R.string.bento_v2_waiting, expected)).assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(BentoScanRuntime.serviceRequested)
            assertTrue(scans.isEmpty())
        }
        compose.onNodeWithTag("omni_bento_resume_queue").performClick()
        compose.runOnIdle {
            assertEquals(listOf("duplicates"), scans)
            assertEquals(listOf("duplicates", "large"), BentoScanRuntime.pending)
            scans.clear()
        }
        compose.onNodeWithTag("omni_bento_queue").performClick()
        compose.onNodeWithTag("omni_bento_cancel_queue").performClick()
        compose.onNodeWithTag("omni_bento_queue").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(BentoScanRuntime.pending.isEmpty())
            assertTrue(prefs.getString("pending", null).isNullOrEmpty())
        }

        for (tile in BENTO_V2_LIBRARY) {
            compose.onNodeWithTag("omni_bento_v2_${tile.id}")
                .performScrollTo().assertIsDisplayed().performClick()
        }
        compose.runOnIdle {
            assertEquals(16, BENTO_V2_LIBRARY.size)
            assertEquals(BENTO_V2_LIBRARY.filter { it.scan }.map { it.id }, scans)
            assertEquals(BENTO_V2_LIBRARY.filterNot { it.scan }.map { it.id }, tools)
        }
    }
}
