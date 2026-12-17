package com.riccardopinato.omnicleaner.gallery

import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riccardopinato.omnicleaner.R
import com.riccardopinato.omnicleaner.ui.theme.OmniCleanerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Exercises the real Compose controls, Activity lifecycle and decoded TextureView.
 * The two private synthetic clips have different center marks to prove that
 * changing the URI presents the new media, not just another frame of the old one.
 */
@RunWith(AndroidJUnit4::class)
class GalleryPlaybackLifecycleInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun playPauseResumeBackgroundReplaceAndDismiss() {
        assertTrue(
            "Use the existing disposable Android emulator only",
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.PRODUCT.contains("sdk_gphone"),
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val files = mutableListOf<File>()
        val visible = mutableStateOf<GalleryMediaItem?>(null)
        fun fixture(asset: String, id: Long): GalleryMediaItem {
            val file = File.createTempFile("omni-lifecycle-", ".mp4", compose.activity.cacheDir)
            files += file
            instrumentation.context.assets.open(asset).use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            assertTrue("Synthetic asset is not an empty clip", file.length() > 10_000L)
            return GalleryMediaItem(id, Uri.fromFile(file), file.name, file.length(), 0, "video/mp4", null)
        }
        try {
            val first = fixture("omni-native-playback.mp4", 1)
            val second = fixture("omni-native-playback-alternate.mp4", 2)
            visible.value = first
            compose.setContent {
                OmniCleanerTheme(darkTheme = false) {
                    Box(Modifier.width(360.dp).height(300.dp)) {
                        visible.value?.let { GalleryVideoPlayer(item = it, thumbnail = null) }
                    }
                }
            }

            val play = compose.onNodeWithTag("omni_gallery_video_play")
            val toggle = compose.onNodeWithTag("omni_video_toggle_play")
            val pauseLabel = compose.activity.getString(R.string.gallery_video_pause)
            val resumeLabel = compose.activity.getString(R.string.gallery_video_resume)
            play.performClick()
            awaitPosition(600)
            val early = frame()
            val oldTexture = texture()
            awaitPosition(position() + 850)
            val late = frame()
            assertTrue("Playback must show the first synthetic URI", marked(early, magenta = true))
            assertTrue("Playback must still show the first synthetic URI", marked(late, magenta = true))
            val movingPixels = changed(early, late)
            assertTrue("Expected distinct decoded first-URI frames, saw $movingPixels", movingPixels >= 180)
            toggle.assertTextContains(pauseLabel).performClick()
            toggle.assertTextContains(resumeLabel)

            // Allow one pending texture update to drain before checking stable pixels/time.
            Thread.sleep(450)
            val pausedAt = position()
            val pausedFrame = frame()
            Thread.sleep(800)
            val pausedDelta = abs(position() - pausedAt)
            val pausedPixels = changed(pausedFrame, frame())
            assertTrue("Pause must hold position and a decoded image", pausedDelta <= 160 && pausedPixels <= 12)
            toggle.performClick()
            toggle.assertTextContains(pauseLabel)
            awaitPosition(pausedAt + 650)

            val beforeBackground = position()
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            Thread.sleep(850)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            toggle.assertTextContains(resumeLabel)
            val foregroundAt = position()
            assertTrue("Activity pause must stop native progress", foregroundAt <= beforeBackground + 500)
            Thread.sleep(750)
            assertTrue("Foreground alone must not restart playback", abs(position() - foregroundAt) <= 160)
            toggle.performClick()
            awaitPosition(foregroundAt + 650)

            compose.runOnIdle { visible.value = second }
            compose.onNodeWithTag("omni_video_scrub_controls").assertDoesNotExist()
            compose.waitUntil(5_000) { inactive(oldTexture) }
            play.performClick()
            awaitPosition(550)
            val replacement = texture()
            assertNotSame("Replacement must own a new texture", oldTexture, replacement)
            assertTrue("Replacement must decode the alternate URI", marked(frame(), magenta = false))

            compose.runOnIdle { visible.value = null }
            compose.onNodeWithTag("omni_video_scrub_controls").assertDoesNotExist()
            compose.waitUntil(5_000) { inactive(replacement) }
            Log.i(
                "OMNI_GALLERY_LIFECYCLE",
                "PASS: movingPixels=$movingPixels pausedPixels=$pausedPixels pausedDeltaMs=$pausedDelta " +
                    "backgroundPositionMs=$foregroundAt replacementUri=true surfacesDetached=2",
            )
        } finally {
            // These are unique, disposable test-created files, not user media.
            compose.runOnIdle { visible.value = null }
            compose.waitForIdle()
            files.forEach { assertTrue("Clean only the private synthetic fixture", it.delete()) }
        }
    }

    @Test
    fun narrowLargeTextActionsStayReadableAndInteractive() {
        val seeks = mutableListOf<Int>()
        var toggles = 0
        val actualLayouts = mutableMapOf<String, TextLayoutResult>()
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.5f)) {
                OmniCleanerTheme(darkTheme = false) {
                    Box(Modifier.width(360.dp)) {
                        OmniVideoScrubControls(
                            durationMs = 90_000,
                            positionMs = 22_000,
                            playing = true,
                            onSeek = { seeks += it },
                            onPlayPause = { toggles++ },
                            onActionTextLayout = { actualLayouts[it.layoutInput.text.text] = it },
                        )
                    }
                }
            }
        }
        val actions = listOf(
            "omni_video_seek_back" to R.string.gallery_video_back_10,
            "omni_video_toggle_play" to R.string.gallery_video_pause,
            "omni_video_seek_forward" to R.string.gallery_video_forward_10,
        )
        actions.forEach { (tag, id) ->
            val label = compose.activity.getString(id)
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            // The accessibility action synthesizes a separate paragraph. This
            // callback captures the layout actually drawn by the Text node.
            compose.runOnIdle {
                val layout = requireNotNull(actualLayouts[label]) { "Missing rendered text for $tag" }
                assertTrue(
                    "$tag: ${layout.lineCount} lines, ${layout.size}, overflow=${layout.hasVisualOverflow}",
                    layout.lineCount in 1..3 && !layout.hasVisualOverflow,
                )
            }
            compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf(12_000, 32_000), seeks)
            assertEquals(1, toggles)
        }
    }

    private fun awaitPosition(above: Int) {
        compose.waitUntil(10_000) { position() >= above }
    }

    private fun position(): Int =
        compose.onAllNodes(
            hasTestTag("omni_video_scrub_slider") or hasAnyAncestor(hasTestTag("omni_video_scrub_slider")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current?.toInt() }
            ?: -1

    private fun texture(): TextureView {
        var result: TextureView? = null
        compose.activityRule.scenario.onActivity { result = it.window.decorView.textures().single() }
        return requireNotNull(result)
    }

    private fun inactive(texture: TextureView): Boolean = compose.runOnUiThread {
        !texture.isAttachedToWindow && !texture.isAvailable
    }

    private fun frame(): IntArray {
        val pixels = IntArray(WIDTH * HEIGHT)
        compose.activityRule.scenario.onActivity { activity ->
            val texture = activity.window.decorView.textures().single()
            val snapshot = requireNotNull(texture.getBitmap(WIDTH, HEIGHT)) { "No decoded TextureView image" }
            try {
                snapshot.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            } finally {
                snapshot.recycle()
            }
        }
        return pixels
    }

    private fun View.textures(): List<TextureView> = when (this) {
        is TextureView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).textures() }
        else -> emptyList()
    }

    private fun marked(frame: IntArray, magenta: Boolean): Boolean {
        val center = frame[HEIGHT / 2 * WIDTH + WIDTH / 2]
        return Color.blue(center) >= 160 && if (magenta) {
            Color.red(center) >= 160 && Color.green(center) <= 100
        } else {
            Color.green(center) >= 160 && Color.red(center) <= 100
        }
    }

    private fun changed(a: IntArray, b: IntArray): Int = a.indices.count { i ->
        maxOf(
            abs(Color.red(a[i]) - Color.red(b[i])),
            abs(Color.green(a[i]) - Color.green(b[i])),
            abs(Color.blue(a[i]) - Color.blue(b[i])),
        ) >= 24
    }

    private companion object {
        const val WIDTH = 160
        const val HEIGHT = 90
    }
}
