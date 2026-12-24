package com.riccardopinato.omnicleaner.ui.redesign

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riccardopinato.omnicleaner.MainActivity
import com.riccardopinato.omnicleaner.R
import com.riccardopinato.omnicleaner.cleaner.StorageAccess
import com.riccardopinato.omnicleaner.ui.BentoScanRuntime
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Home, tools and Back on an isolated emulator. No cleanup, purchases or media mutations. */
@RunWith(AndroidJUnit4::class)
class BentoHomeNavigationInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun emulatorContext(): Context {
        assertTrue(
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("sdk_gphone"),
        )
        return compose.activity.applicationContext
    }

    @Test fun scanTilesAskBeforeStartingWithoutAccess() {
        val context = emulatorContext()
        assertFalse(StorageAccess.hasBroadAccess(context))
        for (tile in BENTO_V2_LIBRARY.filter { it.scan }) {
            compose.onNodeWithTag("omni_bento_v2_${tile.id}").performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.deep_access_dialog_title)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.deep_access_dialog_cancel)).performClick()
            Log.i("OMNI_BENTO_NAV", "PASS_PERMISSION_DISCLOSURE id=${tile.id}")
        }
        assertTrue(BentoScanRuntime.pending.isEmpty())
        assertTrue(BentoScanRuntime.completedAt.isEmpty())
    }

    private data class HomePosition(
        val scrollAnchor: Pair<Int, Int>,
        val viewportTop: Float,
        val tileTop: Float,
    ) {
        val relativeTileTop get() = tileTop - viewportTop
    }

    private fun homePosition(tile: SemanticsNodeInteraction): HomePosition {
        val viewport = compose.onNodeWithTag("omni_color_bento_home").fetchSemanticsNode()
        return HomePosition(
            viewport.config[OmniHomeScrollAnchor](),
            viewport.boundsInRoot.top,
            tile.fetchSemanticsNode().boundsInRoot.top,
        )
    }

    @Test fun allCardsOpenTheRealToolsAndBackRetainsScrollAcrossRecreation() {
        val context = emulatorContext()
        // The disposable runner grants All Files before starting this process
        // and restores it afterwards. Changing AppOps inside a running test can
        // terminate the target process (including the instrumentation itself).
        assertTrue("Expected runner-provided emulator access", StorageAccess.hasBroadAccess(context))
        val labels = mapOf(
            "gallery" to R.string.module_gallery_cleaner,
            "galleryReview" to R.string.nav_gallery_review,
            "galleryPro" to R.string.gp_title,
            "privacy" to R.string.nav_privacy_quick,
            "privacyBatch" to R.string.nav_privacy_batch,
            "pro" to R.string.nav_pro_manage,
        )
        val cleanDetails = mapOf(
            "storage" to "overview",
            "duplicates" to "duplicates",
            "large" to "large",
            "folders" to "folders",
            "trash" to "trash",
            "review" to "review",
            "intelligence" to "intelligence",
            "filters" to "filters",
            "categories" to "categories",
            "advanced" to "advanced",
        )
        assertEquals(16, BENTO_V2_LIBRARY.size)
        assertEquals(BENTO_V2_LIBRARY.map { it.id }.toSet(), labels.keys + cleanDetails.keys)
        val root = StorageAccess.primaryRoot()
        assertTrue("The synthetic shared-storage root must be readable", root.isDirectory && root.list() != null)
        val scanner = compose.runOnIdle { BentoScanRuntime.controller(context) }
        compose.runOnIdle { scanner.refreshAccessAndStorage() }

        fun scanState() = compose.runOnIdle {
            val state = scanner.state
            "activity=${compose.activity.lifecycle.currentState} broad=${state.hasBroadAccess}" +
                " scanning=${state.scanning} generation=${scanner.scanGeneration}" +
                " active=${BentoScanRuntime.activeId} waiting=${BentoScanRuntime.pending}" +
                " serviceRequested=${BentoScanRuntime.serviceRequested}" +
                " overview=${state.overview != null} large=${state.bigFilesScanned}" +
                " duplicates=${state.duplicatesScanned} folders=${state.foldersScanned}" +
                " error=${state.error} queueError=${BentoScanRuntime.lastFailure}"
        }

        for (tile in BENTO_V2_LIBRARY) {
            val home = compose.onNodeWithTag("omni_bento_v2_${tile.id}")
            home.performScrollTo().assertIsDisplayed()
            if (tile.scan) {
                val generationBefore = compose.runOnIdle { scanner.scanGeneration }
                assertFalse(tile.id in BentoScanRuntime.completedAt)
                Log.i("OMNI_BENTO_NAV", "BEFORE_SCAN id=${tile.id} ${scanState()}")
                home.performClick()
                Log.i("OMNI_BENTO_NAV", "AFTER_TAP id=${tile.id} ${scanState()}")
                try {
                    compose.waitUntil(timeoutMillis = 35_000) {
                        tile.id in BentoScanRuntime.completedAt || BentoScanRuntime.lastFailure != null
                    }
                } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
                    throw AssertionError("Scan timed out: ${tile.id} ${scanState()}", timeout)
                }
                assertTrue("Scan did not complete: ${tile.id} ${scanState()}", tile.id in BentoScanRuntime.completedAt)
                compose.runOnIdle {
                    assertTrue(scanner.scanGeneration > generationBefore)
                    assertTrue(tile.id !in BentoScanRuntime.pending)
                }
            }
            val before = homePosition(home)
            home.performClick()
            val clean = cleanDetails[tile.id]
            fun assertActualToolVisible() {
                if (clean != null) {
                    compose.onNodeWithTag("omni_clean_detail_$clean").assertIsDisplayed()
                } else {
                    compose.onNodeWithText(context.getString(labels.getValue(tile.id))).assertIsDisplayed()
                }
            }
            assertActualToolVisible()

            if (tile.id == "privacyBatch") {
                // Verify saved navigation and Home scroll after an Activity restart,
                // not merely while both composables stay in the same composition.
                compose.activityRule.scenario.recreate()
                assertActualToolVisible()
            }
            if (tile.id == "categories") {
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            } else {
                compose.onNodeWithTag("omni_home_back").performClick()
            }
            home.assertIsDisplayed()
            val after = homePosition(home)
            val viewportDelta = after.viewportTop - before.viewportTop
            val relativeDelta = after.relativeTileTop - before.relativeTileTop
            Log.i("OMNI_BENTO_NAV", "POSITIONS id=${tile.id} before=$before after=$after viewportDeltaPx=$viewportDelta")
            assertEquals("${tile.id} changed its list index or scroll offset", before.scrollAnchor, after.scrollAnchor)
            assertTrue("${tile.id} moved $relativeDelta px relative to the Home viewport", abs(relativeDelta) <= 2f)
            Log.i("OMNI_BENTO_NAV", "PASS_CARD id=${tile.id} scan=${tile.scan} relativeDeltaPx=$relativeDelta viewportDeltaPx=$viewportDelta")
        }
    }
}
