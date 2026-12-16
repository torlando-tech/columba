package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import network.columba.app.test.snapshotTree
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The [VoiceCallPermissionsCard] binding seam: the binding owns the
 * poll and the settings intents the card's grant callbacks resolve to, so the
 * contract that used to live inside the card (`VoiceCallPermissionsCard.kt`
 * pre-hoist `:69-97`, `:242-279`) is pinned here.
 *
 * The platform seam [VoiceCallPermissionsPlatform] is injected explicitly:
 * each method answers from a test field, read at call time so a test can flip
 * a flag mid-poll. Robolectric 4.16.1 cannot satisfy the full-screen check
 * through a shadow (see
 * `.scratch/ui-extraction-harness/findings/robolectric-cannot-satisfy-full-screen-intent-check.md`),
 * which is why those platform reads are behind the seam rather than called
 * directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class VoiceCallPermissionsCardBindingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var micGranted = false
    private var overlayGranted = false
    private var fullScreenGranted = false

    /** `getFullScreenIntentSettingsIntent()` is nullable below Android 14; null exercises the guard. */
    private var fullScreenSettingsIntent: Intent? = FULL_SCREEN_SETTINGS_INTENT

    /** Explicit platform seam: each answer reads a field so tests can flip it mid-poll. */
    private val platform =
        object : VoiceCallPermissionsPlatform {
            override fun canDrawOverlays(context: android.content.Context): Boolean = overlayGranted

            override fun canUseFullScreenIntent(context: android.content.Context): Boolean =
                fullScreenGranted

            override fun overlaySettingsIntent(context: android.content.Context): Intent =
                OVERLAY_SETTINGS_INTENT

            override fun fullScreenIntentSettingsIntent(context: android.content.Context): Intent? =
                fullScreenSettingsIntent
        }

    @Before
    fun denyMicrophone() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).denyPermissions(
            android.Manifest.permission.RECORD_AUDIO,
        )
    }

    @Test
    fun firstPoll_grantsMicrophoneThroughTheRuntimePermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()

        // The card's body flips to the granted copy once every flag the binding
        // polls reports granted; with helper flags denied the mic row alone is
        // granted, which the tree reports once.
        val tree = tree()
        assertEquals(
            "the runtime permission must feed the mic flag directly",
            1,
            tree.split(resText(R.string.settings_voice_granted)).size - 1,
        )
    }

    @Test
    fun threeSecondTick_picksUpPermissionsGrantedWhileTheCardIsOpen() {
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()
        assertEquals(
            "every permission is missing before the grant",
            3,
            actionButtonCount(),
        )

        micGranted = true
        overlayGranted = true
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        composeRule.mainClock.advanceTimeBy(POLL_INTERVAL_MS)
        composeRule.waitForIdle()

        assertEquals(
            "only the permission still missing keeps a settings action after the refresh",
            1,
            actionButtonCount(),
        )
    }

    @Test
    fun microphoneAction_opensThisAppsSystemDetailsPage() {
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()

        actionButton(0).performClick()
        val started = drainStartedIntents()
        assertEquals(
            "the microphone row's action must open this app's system details page, which is where " +
                "RECORD_AUDIO is granted",
            listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            started.map { it.action },
        )
        assertEquals(
            "the details page must be scoped to this package",
            listOf("package:${composeRule.activity.packageName}"),
            started.map { it.dataString },
        )
    }

    @Test
    fun overlayAction_startsThePermissionHelpersOverlayIntent() {
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()

        actionButton(1).performClick()

        assertEquals(
            "the overlay row must start exactly the intent the platform seam provides",
            listOf(OVERLAY_SETTINGS_INTENT),
            drainStartedIntents(),
        )
    }

    @Test
    fun fullScreenAction_startsThePermissionHelpersFullScreenIntent() {
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()

        actionButton(2).performClick()

        assertEquals(
            "the full-screen row must start exactly the intent the platform seam provides",
            listOf(FULL_SCREEN_SETTINGS_INTENT),
            drainStartedIntents(),
        )
    }

    /**
     * `fullScreenIntentSettingsIntent()` is nullable, and the binding guards the call with `?.let`.
     * Without that guard the click would reach `startActivity(null)`.
     */
    @Test
    fun fullScreenActionWithNoSettingsIntent_startsNothing() {
        fullScreenSettingsIntent = null
        render()

        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()

        actionButton(2).performClick()

        assertEquals(
            "with no full-screen settings intent to offer the binding must not start an activity at all",
            emptyList<Intent>(),
            drainStartedIntents(),
        )
    }

    private fun render() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    VoiceCallPermissionsCardBinding(
                        isExpanded = true,
                        onExpandedChange = { },
                        allowVoiceCalls = true,
                        onAllowVoiceCallsChange = { },
                        platform = platform,
                    )
                }
            }
        }
    }

    private fun actionButtonCount(): Int =
        composeRule
            .onAllNodes(
                hasClickAction() and hasText(resText(R.string.settings_voice_open_settings), substring = false),
            )
            .fetchSemanticsNodes()
            .size

    private fun actionButton(index: Int) =
        composeRule
            .onAllNodes(
                hasClickAction() and hasText(resText(R.string.settings_voice_open_settings), substring = false),
            )[index]

    /** Consume the started-activity queue so a second, unexpected intent cannot hide. */
    private fun drainStartedIntents(): List<Intent> =
        generateSequence { shadowOf(composeRule.activity).nextStartedActivity }.toList()

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        /** `VoiceCallPermissionsCardBinding.kt` delays 500 ms before the first read. */
        private const val INITIAL_POLL_DELAY_MS = 600L

        /** The unbounded poll loop's period. */
        private const val POLL_INTERVAL_MS = 3_000L

        val OVERLAY_SETTINGS_INTENT =
            Intent("network.columba.harness.OVERLAY_SETTINGS").apply {
                data = Uri.parse("package:harness-overlay")
            }

        val FULL_SCREEN_SETTINGS_INTENT =
            Intent("network.columba.harness.FULL_SCREEN_INTENT_SETTINGS").apply {
                data = Uri.parse("package:harness-fullscreen")
            }
    }
}
