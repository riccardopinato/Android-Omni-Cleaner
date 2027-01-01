package com.riccardopinato.omnicleaner

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.riccardopinato.omnicleaner.cleaner.StorageAccess
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StoreScreenshotInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private fun show(label: String, scroll: Boolean = false) {
        rule.waitUntil(20_000L) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onNodeWithText(label)
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }
    private fun tap(label: String, scroll: Boolean = false) {
        rule.waitUntil(20_000L) { rule.onAllNodes(hasText(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onNode(hasText(label) and hasClickAction())
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed().assertIsEnabled().performClick()
    }
    private fun capture(file: String) {
        rule.waitForIdle()
        inst.waitForIdleSync()
        val state = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            inst.uiAutomation.executeShellCommand("settings get global airplane_mode_on; settings get global wifi_on; cmd wifi status")
        ).bufferedReader().use { it.readText().lineSequence().map { line -> line.trim() }.toList() }
        check(state.getOrNull(0) == "1" && state.getOrNull(1) in setOf("0", "3") && "Wifi is disabled" in state) { "Emulator offline state changed" }
        val root = requireNotNull(inst.uiAutomation.rootInActiveWindow)
        check(root.packageName?.toString() == app.packageName) { "Unexpected foreground window" }
        val nodes = java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        nodes.add(root)
        val forbidden = Regex("^(Conferma PIN|Autorizza notifiche|Salvataggio non confermato|Sessione non avviata|Test Ad|Test ad|AdChoices|Privacy choices|Consent required|Manage your privacy preferences|Le tue scelte sulla privacy|Lettura dello storico…|Lettura dello storico in corso…)$", RegexOption.IGNORE_CASE)
        val emailPattern = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
        var count = 0
        while (nodes.isNotEmpty()) {
            check(++count <= 2048) { "Accessibility tree too large" }
            val node = nodes.removeFirst()
            val label = node.text?.toString().orEmpty().trim()
            val desc = node.contentDescription?.toString().orEmpty().trim()
            check(!node.isPassword && node.className?.toString() != "android.webkit.WebView") { "Unexpected secure or web overlay" }
            check(!forbidden.matches(label) && !forbidden.matches(desc)) { "Unexpected dialog or ad state" }
            check(!emailPattern.containsMatchIn(label) && !emailPattern.containsMatchIn(desc)) { "Unexpected address" }
            check(!label.startsWith("Storico non disponibile") && !label.startsWith("Storico non aggiornato") && !label.startsWith("Aggiornamento storico")) { "History not current" }
            for (i in 0 until node.childCount) node.getChild(i)?.let { nodes.add(it) }
        }
        val bitmap = requireNotNull(inst.uiAutomation.takeScreenshot())
        try {
            check(bitmap.width == 1080 && bitmap.height == 1920)
            val dir = File(app.filesDir, "store-screens")
            check(dir.exists() || dir.mkdirs())
            File(dir, "$file.png").outputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally { bitmap.recycle() }
    }
    private fun emulatorOnly() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        check(!File(app.filesDir, "store-screens").exists())
    }

    private fun open(tile: String) {
        rule.onNodeWithTag("omni_bento_v2_$tile").performScrollTo().assertIsDisplayed().performClick()
    }
    private fun backHome() {
        rule.onNodeWithTag("omni_home_back").assertIsDisplayed().performClick()
        rule.onNodeWithTag("omni_color_bento_home").assertIsDisplayed()
    }
    @Test fun captureActualScreens() {
        emulatorOnly()
        val activity = rule.activity
        fun txt(id: Int) = activity.getString(id)
        check(activity.resources.configuration.locales[0].language == "it")
        check(txt(R.string.module_gallery_cleaner) == "Pulizia galleria")
        check(BuildConfig.DEBUG && !BuildConfig.PRODUCTION_ADS_CONFIGURED)
        check(StorageAccess.hasBroadAccess(activity)) { "Disposable runner storage access missing" }
        rule.onNodeWithTag("omni_color_bento_home").assertIsDisplayed()
        show("Omni Cleaner")
        capture("01-home-it")

        // Review navigation is read-only. Do not start a scan or delete files.
        open("review")
        rule.onNodeWithTag("omni_clean_detail_review").assertIsDisplayed()
        rule.onNodeWithTag("omni_review_center").assertIsDisplayed()
        show(txt(R.string.review_center_title))
        capture("02-review-it")

        // The review center's genuine button opens the duplicate finder.
        // Tapping the Home duplicates tile instead may trigger a scan.
        tap(txt(R.string.scan_duplicates), scroll = true)
        rule.onNodeWithTag("omni_clean_detail_duplicates").assertIsDisplayed()
        capture("03-duplicates-it")
        backHome()

        open("gallery")
        show(txt(R.string.module_gallery_cleaner))
        capture("04-gallery-it")
        backHome()

        open("privacy")
        show(txt(R.string.nav_privacy_quick))
        capture("05-privacy-it")
    }
}
