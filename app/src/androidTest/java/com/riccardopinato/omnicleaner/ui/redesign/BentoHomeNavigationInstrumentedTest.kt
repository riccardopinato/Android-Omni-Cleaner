package com.riccardopinato.omnicleaner.ui.redesign

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    @Test fun allCardsOpenTheRealToolsAndBackRetainsScrollAcrossRecreation() {
        assertTrue(
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("sdk_gphone"),
        )
        val context = compose.activity.applicationContext
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun setEmulatorAppOp(mode: String) {
            instrumentation.uiAutomation.executeShellCommand(
                "appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE $mode",
            ).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it) }.bufferedReader().use {
                val output = it.readText()
                assertFalse("Unexpected appops error: $output", output.contains("Error:"))
            }
        }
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

        try {
            // Assert the current permission gate before enabling this emulator-only app op.
            assertFalse(StorageAccess.hasBroadAccess(context))
            for (tile in BENTO_V2_LIBRARY.filter { it.scan }) {
                compose.onNodeWithTag("omni_bento_v2_${tile.id}").performScrollTo().performClick()
                compose.onNodeWithText(context.getString(R.string.deep_access_dialog_title)).assertIsDisplayed()
                compose.onNodeWithText(context.getString(R.string.deep_access_dialog_cancel)).performClick()
            }
            assertTrue(BentoScanRuntime.pending.isEmpty())
            // The test runner installed this application on a disposable device. Grant
            // access only for the four existing read-only analyses; never clean up data.
            setEmulatorAppOp("allow")
            compose.waitUntil(timeoutMillis = 20_000) { StorageAccess.hasBroadAccess(context) }
            val scanner = compose.runOnIdle { BentoScanRuntime.controller(context) }
            compose.runOnIdle { scanner.refreshAccessAndStorage() }

            for (tile in BENTO_V2_LIBRARY) {
                val home = compose.onNodeWithTag("omni_bento_v2_${tile.id}")
                home.performScrollTo().assertIsDisplayed()
                if (tile.scan) {
                    val generationBefore = compose.runOnIdle { scanner.scanGeneration }
                    assertFalse(tile.id in BentoScanRuntime.completedAt)
                    home.performClick()
                    compose.waitUntil(timeoutMillis = 35_000) { tile.id in BentoScanRuntime.completedAt }
                    compose.runOnIdle {
                        assertTrue(scanner.scanGeneration > generationBefore)
                        assertTrue(tile.id !in BentoScanRuntime.pending)
                    }
                }
                val startTop = home.fetchSemanticsNode().boundsInRoot.top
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
                val endTop = home.fetchSemanticsNode().boundsInRoot.top
                assertTrue("${tile.id} moved from $startTop to $endTop", abs(startTop - endTop) <= 2f)
            }
        } finally {
            setEmulatorAppOp("default")
        }
    }
}
