package network.columba.app.ui.screens.settings.cards

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import network.columba.app.R
import network.columba.app.notifications.CallNotificationHelper
import org.robolectric.Shadows.shadowOf

/**
 * The permission flags [VoiceCallPermissionsCard] reads, spelled as a state object shared by all three
 * characterization layers of issue 134 (plan `.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The card has no ViewModel: its entire body is decided by three OS reads plus one unbounded poll
 * (`VoiceCallPermissionsCard.kt:69-97`). Two of them are genuinely reachable from Robolectric and run as
 * production code in every test — the microphone flag through `ContextCompat.checkSelfPermission`
 * (`:80-83`, driven here by Robolectric's permission shadow) and the pre-Q / pre-Android-14 branches
 * through the runner's `@Config(sdk)`. The other two live behind [CallNotificationHelper]
 * (`helper.canDrawOverlays()`, `helper.canUseFullScreenIntent()`), and the full-screen check cannot be
 * satisfied by a shadow at all: Robolectric 4.16.1 shadows neither
 * `NotificationManager.canUseFullScreenIntent` nor the `android:use_full_screen_intent` appop it ANDs with
 * (see `.scratch/ui-extraction-harness/findings/robolectric-cannot-satisfy-full-screen-intent-check.md`),
 * so an unmocked helper reports that permission denied in every state, and the card's all-granted shape —
 * green container, no buttons, its own body copy — would be uncharacterizable. The helper is therefore the
 * seam, strict-typed: every method the card touches is stubbed with an explicit answer (no relaxed mock),
 * and the answers are read at call time so a test can flip one flag and re-render.
 *
 * What the seam therefore does NOT pin belongs to `CallNotificationHelper`'s own unit: that the overlay
 * settings page is `ACTION_MANAGE_OVERLAY_PERMISSION` or that the full-screen settings page is
 * `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`. The two intent providers answer with the distinct sentinels
 * below so that a card-layer assertion can only pass by starting what the helper handed it — which is the
 * card's real contract (`:257-279`), including the `?.let` guard that keeps a null full-screen intent from
 * starting anything.
 *
 * Named without a `Test` suffix on purpose (plan §0 rule 11): CI derives shard membership from the file
 * name pattern, so a rig in a test-suffixed file would never run.
 */
class VoiceCallPermissionsCardState {
    var micGranted: Boolean = false
    var overlayGranted: Boolean = false
    var fullScreenGranted: Boolean = false

    /** `getFullScreenIntentSettingsIntent()` is nullable below Android 14; null exercises the card's guard. */
    var fullScreenSettingsIntent: Intent? = FULL_SCREEN_SETTINGS_INTENT

    /**
     * The microphone flag as the card will read it, through the real
     * `ContextCompat.checkSelfPermission(LocalContext.current, …)`.
     *
     * Robolectric grants the manifest's permissions by default, so the denied case has to be denied
     * explicitly — a test that only ever granted would silently characterize the granted state twice.
     */
    fun applyPermissionShadow(context: Context) {
        val shadow = shadowOf(context.applicationContext as Application)
        if (micGranted) {
            shadow.grantPermissions(Manifest.permission.RECORD_AUDIO)
        } else {
            shadow.denyPermissions(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Install the strict helper seam. Call once per test, before any composition; [clearSeams] in teardown. */
    fun stubConstructedHelper() {
        mockkConstructor(CallNotificationHelper::class)
        every { anyConstructed<CallNotificationHelper>().canDrawOverlays() } answers { overlayGranted }
        every { anyConstructed<CallNotificationHelper>().canUseFullScreenIntent() } answers { fullScreenGranted }
        every { anyConstructed<CallNotificationHelper>().getOverlayPermissionSettingsIntent() } answers {
            OVERLAY_SETTINGS_INTENT
        }
        every { anyConstructed<CallNotificationHelper>().getFullScreenIntentSettingsIntent() } answers {
            fullScreenSettingsIntent
        }
    }

    fun clearSeams() {
        unmockkConstructor(CallNotificationHelper::class)
    }

    companion object {
        /**
         * Distinct actions rather than the framework's, so "the card started the overlay row's intent"
         * cannot be satisfied by the app-details intent the card builds itself.
         */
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

/**
 * [VoiceCallPermissionsCard]'s two callbacks, each recording the argument it was given, so a wrong value
 * fails as loudly as a missing call (the house fixture idiom, `LocationSharingCardHarness.kt:60-123`).
 */
class VoiceCallPermissionsCardRecorder {
    val expansionRequests = mutableListOf<Boolean>()
    val allowVoiceCallsRequests = mutableListOf<Boolean>()

    @Composable
    fun Card(
        isExpanded: Boolean = true,
        allowVoiceCalls: Boolean = true,
    ) {
        VoiceCallPermissionsCard(
            isExpanded = isExpanded,
            onExpandedChange = { expansionRequests += it },
            allowVoiceCalls = allowVoiceCalls,
            onAllowVoiceCallsChange = { allowVoiceCallsRequests += it },
        )
    }
}

/** Any of the card's per-row `Open Settings` buttons — all three rows share one label. */
fun voiceCallPermActionButton(): SemanticsMatcher =
    hasClickAction() and hasText(harnessResText(R.string.settings_voice_open_settings), substring = false)

/**
 * The card's `Open Settings` buttons, topmost first.
 *
 * Position rather than label is the only way to address them: microphone, overlay and full-screen rows all
 * carry the same button text (`VoiceCallPermissionsCard.kt:312-321`), and the row order is production
 * order — mic, overlay, full-screen (`:242-279`). A row that moved or disappeared shows up as a mismatched
 * intent on the index, which is a behavior change, not a false alarm.
 */
fun voiceCallPermActionButtonsByPosition(provider: SemanticsNodeInteractionsProvider): List<SemanticsNodeInteraction> {
    val matches = provider.onAllNodes(voiceCallPermActionButton())
    val found = matches.fetchSemanticsNodes().size
    return (0 until found)
        .map { index -> matches[index] to matches[index].getUnclippedBoundsInRoot().top }
        .sortedBy { (_, top) -> top }
        .map { (interaction, _) -> interaction }
}
