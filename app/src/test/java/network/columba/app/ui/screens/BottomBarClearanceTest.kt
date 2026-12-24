package network.columba.app.ui.screens

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.publishRootWindowInsets
import network.columba.app.test.readRootNavigationInset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [bottomBarClearance]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The helper has no node tree: its whole behavior is the [Dp] it returns, and every
 * scrollable tab screen (`ChatsScreen`, `AnnounceFilterScreen`, `VoiceHistoryContent`,
 * `SearchFilterSummary`) hands that number to `contentPadding`. Nothing tested it, and
 * the failure its own KDoc documents happened twice: a clearance computed from
 * Compose-side inset arithmetic resolves to `0.dp` inside a screen — the host Scaffold
 * consumes the system-bar insets before the list can see them — so content ends up
 * behind the bottom `NavigationBar` while every node assertion stays green.
 *
 * These tests pin the three things the number has to get right: the Material bar's own
 * height, the raw system navigation inset added in *pixels* (never subtracted from
 * another `WindowInsets`, which is what made the old implementation always zero), and
 * immunity to the host consuming the insets on the Compose side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BottomBarClearanceTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun clearance_withoutSystemNavigationInset_isTheBarContainerHeight() {
        publishInsets(navigationBarsPx = 0)

        assertEquals(
            "with no system navigation strip the clearance is the M3 NavigationBar container height alone",
            80.dp,
            measureClearance(density = 3f),
        )
    }

    @Test
    fun clearance_addsSystemNavigationInsetInRawPixels() {
        publishInsets(navigationBarsPx = NAVIGATION_INSET_PX)

        assertEquals(
            "80.dp of bar (240px at density 3) plus a ${NAVIGATION_INSET_PX}px navigation strip",
            125.dp,
            measureClearance(density = 3f),
        )
    }

    @Test
    fun clearance_addsTheSameNavigationInsetAtEveryDensity() {
        publishInsets(navigationBarsPx = NAVIGATION_INSET_PX)

        assertEquals(
            "the same ${NAVIGATION_INSET_PX}px strip is 67.5dp at density 2: the sum is made in " +
                "pixels, so a bar height converted once must not be re-scaled along with the inset",
            147.5.dp,
            measureClearance(density = 2f),
        )
    }

    @Test
    fun clearance_ignoresInsetsOtherThanTheNavigationBar() {
        // Every non-navigation inset here is carried on the *bottom* edge and is deliberately
        // taller than the navigation strip, so reading the wrong `WindowInsets.Type` —
        // systemBars, statusBars, captionBar or displayCutout — cannot leave the number alone.
        // (A status bar or display cutout with a bottom component is synthetic: it exists only
        // to make that one-word mutation observable.)
        publishInsets(
            navigationBarsPx = 60,
            statusBarsPx = 200,
            captionBarPx = 120,
            displayCutoutPx = 180,
        )

        assertEquals(
            "only the navigation-bar inset belongs in the clearance: 80.dp plus 60px/2, while any " +
                "other bottom inset here is taller than 60px and would grow it",
            110.dp,
            measureClearance(density = 2f),
        )
    }

    @Test
    fun clearance_isUnchangedWhenTheHostConsumesTheComposeInsets() {
        // The host Scaffold of every tab screen consumes the system bars before the list
        // composes, so a clearance read through Compose's WindowInsets sees nothing — that
        // is the recurring occlusion bug. Consuming them here must not move the value.
        publishInsets(navigationBarsPx = NAVIGATION_INSET_PX)

        assertEquals(
            "consuming the insets on the Compose side must not shrink the clearance",
            125.dp,
            measureClearance(density = 3f, consumeComposeInsets = true),
        )
    }

    @Test
    fun clearance_recomposesWhenComposeNavigationInsetsArrive() {
        publishInsets(navigationBarsPx = 0)
        var measured: Dp = Dp.Unspecified
        var composeView: View? = null
        composeRule.setContent {
            composeView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                measured = bottomBarClearance()
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            "before navigation insets arrive the clearance is the bar height alone",
            80.dp,
            measured,
        )
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, NAVIGATION_INSET_PX),
                ).build()
        composeRule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(requireNotNull(composeView), insets)
        }
        composeRule.waitForIdle()
        assertEquals(
            "navigation insets arriving after first composition must lift the clearance without a tap",
            125.dp,
            measured,
        )
    }

    @Test
    fun publishedInsetsAreObservableThroughTheViewTheHelperReads() {
        publishInsets(navigationBarsPx = NAVIGATION_INSET_PX)

        assertEquals(
            "the harness cannot characterize the inset term unless the insets published here are " +
                "readable through ViewCompat.getRootWindowInsets, which is what the helper reads",
            NAVIGATION_INSET_PX,
            composeRule.activity.readRootNavigationInset(),
        )
    }

    /**
     * Records the given system insets on the test window before the composition reads
     * them. Zero is published explicitly rather than left alone: what the JVM window
     * reports by default is a Robolectric detail the tests must not depend on.
     */
    private fun publishInsets(
        navigationBarsPx: Int,
        statusBarsPx: Int = 0,
        captionBarPx: Int = 0,
        displayCutoutPx: Int = 0,
    ) {
        composeRule.activity.publishRootWindowInsets(
            navigationBarsPx = navigationBarsPx,
            statusBarsPx = statusBarsPx,
            captionBarPx = captionBarPx,
            displayCutoutPx = displayCutoutPx,
        )
    }

    /**
     * The [Dp] [bottomBarClearance] resolves to at [density], read through a real
     * composition. [density] is republished because the helper converts dp to px with it,
     * and the JVM window's own density is not something a test should rely on.
     *
     * [consumeComposeInsets] wraps the read in the same inset consumption the app's
     * Scaffold performs, for the test that must prove the helper does not read Compose
     * insets at all.
     */
    private fun measureClearance(
        density: Float,
        consumeComposeInsets: Boolean = false,
    ): Dp {
        var measured: Dp = Dp.Unspecified
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                Box(modifier = insetConsumingModifier(consumeComposeInsets)) {
                    measured = bottomBarClearance()
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue("the composition never resolved a clearance", measured != Dp.Unspecified)
        return measured
    }

    /** The host's [Modifier]; inset consumption is the only thing the two hosts differ in. */
    @Composable
    private fun insetConsumingModifier(consumeComposeInsets: Boolean): Modifier =
        if (consumeComposeInsets) {
            Modifier.consumeWindowInsets(WindowInsets.systemBars)
        } else {
            Modifier
        }

    private companion object {
        /** The system navigation strip on the project's 1080x2400 test phone. */
        const val NAVIGATION_INSET_PX = 135
    }
}
