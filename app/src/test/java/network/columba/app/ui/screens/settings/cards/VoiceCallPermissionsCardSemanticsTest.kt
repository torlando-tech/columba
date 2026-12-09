package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import network.columba.app.R
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer A for [VoiceCallPermissionsCard] (plan `.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over every seam it reads.
 *
 * The card has four inputs and three OS reads and no ViewModel: `isExpanded`/`onExpandedChange` and
 * `allowVoiceCalls`/`onAllowVoiceCallsChange` (`VoiceCallPermissionsCard.kt:56-61`), then microphone,
 * overlay and full-screen permission flags polled by one `LaunchedEffect` (`:78-97`). Those three flags
 * decide everything visible below the header — the container colour and leading icon (`:99-110`), whether
 * the body is a spinner, an all-granted list, or a per-permission list with a settings action per missing
 * one (`:207-280`) — and they are installed through the shared [VoiceCallPermissionsCardState] seams.
 *
 * The Android-version branches are recorded, not assumed: below Android 10 the composable returns before
 * rendering anything (`:62-64`), and below Android 14 the full-screen row is absent from both bodies
 * (`:74`, `:228-234`, `:267-279`). That gate is `Build.VERSION.SDK_INT`, so the shape is characterized with
 * a method-level `@Config(sdk = [33])` rather than by stubbing the version out.
 *
 * Trees are captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the
 * frame (plan §2.1 item 4) and a reviewer sees the card rather than a viewport slice. Composition happens
 * with `mainClock.autoAdvance = false`: the card's poll ends in an unbounded `delay(3000)` loop
 * (`:88-96`), and with auto-advance on, `waitForIdle()` keeps pumping it — the 20-minute no-output run plan
 * §2.1 item 5 records. The initial `delay(500)` is therefore advanced explicitly
 * ([settleFirstPermissionPoll]); one state ([checkingStatus]) deliberately leaves it unadvanced, which is
 * also the only way to see the pre-poll body.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/`; compare runs must omit the flag entirely (plan §7.0,
 * vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallPermissionsCardSemanticsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val permissions = VoiceCallPermissionsCardState()
    private val recorder = VoiceCallPermissionsCardRecorder()

    @Before
    fun installSeams() {
        permissions.stubConstructedHelper()
    }

    @After
    fun removeSeams() {
        permissions.clearSeams()
    }

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_title),
            harnessResText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.collapsible_card_collapse),
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_all_granted),
            harnessResText(R.string.settings_voice_open_settings),
            harnessResText(R.string.settings_voice_desc_microphone),
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-collapsed",
            "collapsed card with every voice permission missing: title, the voice-call switch and the " +
                "expand chevron only, the animated body absent",
            tree,
        )
    }

    /**
     * The pre-poll body: the card starts with `isCheckingStatus = true` (`VoiceCallPermissionsCard.kt:72`)
     * and shows a spinner until the first poll lands 500 ms later. Nothing in the other layers would catch
     * an extraction that dropped the gate and flashed the action list for half a second.
     */
    @Test
    fun permissionCheckStillRunning_matchesSemanticsSnapshot() {
        renderCard(settleFirstPoll = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_title),
            PROGRESS_ROLE,
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_all_granted),
            harnessResText(R.string.settings_voice_open_settings),
            harnessResText(R.string.settings_voice_perm_microphone),
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-checkingStatus",
            "expanded card 500 ms before its first permission poll lands: the spinner branch, so no " +
                "permission row, no description and no settings action exists yet",
            tree,
        )
    }

    @Test
    fun expandedCardWithEveryPermissionMissing_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_title),
            harnessResText(R.string.collapsible_card_collapse),
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_perm_microphone),
            harnessResText(R.string.settings_voice_desc_microphone),
            harnessResText(R.string.settings_voice_perm_overlay),
            harnessResText(R.string.settings_voice_desc_overlay),
            harnessResText(R.string.settings_voice_perm_fullscreen),
            harnessResText(R.string.settings_voice_desc_fullscreen),
            harnessResText(R.string.settings_voice_not_granted),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_all_granted),
            harnessResText(R.string.settings_voice_granted),
            harnessResText(R.string.settings_voice_calls_disabled),
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-expandedMissingPermissions",
            "expanded card with microphone, overlay and full-screen all denied: the missing-permissions " +
                "line, one row per permission with its description, a not-granted icon and an Open " +
                "Settings action on each",
            tree,
        )
    }

    /**
     * The guarded shape: two permissions granted, one missing. The card keeps saying "missing", keeps every
     * row's description (`PermissionRow` gates only its `Button`, `VoiceCallPermissionsCard.kt:311-322`),
     * and marks the two granted rows granted — so the only structural difference from all-denied is which
     * rows carry an action. That pair-wise rule is exactly what an extraction is likely to flatten.
     */
    @Test
    fun expandedCardWithFullScreenStillMissing_matchesSemanticsSnapshot() {
        permissions.micGranted = true
        permissions.overlayGranted = true

        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_granted),
            harnessResText(R.string.settings_voice_not_granted),
            harnessResText(R.string.settings_voice_perm_fullscreen),
            harnessResText(R.string.settings_voice_desc_fullscreen),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_all_granted),
        )
        assertEquals(
            "the two granted rows carry a granted icon and the remaining one a not-granted icon",
            2,
            tree.split(harnessResText(R.string.settings_voice_granted)).size - 1,
        )
        assertEquals(
            "only the one still-missing permission may carry a settings action",
            1,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-expandedFullScreenMissing",
            "expanded card with microphone and overlay granted and only full-screen denied: still the " +
                "missing-permissions line and all three descriptions, two rows marked granted, and the " +
                "settings action only on the permission still missing",
            tree,
        )
    }

    @Test
    fun expandedCardWithEveryPermissionGranted_matchesSemanticsSnapshot() {
        permissions.micGranted = true
        permissions.overlayGranted = true
        permissions.fullScreenGranted = true

        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_all_granted),
            harnessResText(R.string.settings_voice_granted),
            harnessResText(R.string.settings_voice_perm_microphone),
            harnessResText(R.string.settings_voice_perm_overlay),
            harnessResText(R.string.settings_voice_perm_fullscreen),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_not_granted),
            harnessResText(R.string.settings_voice_open_settings),
            harnessResText(R.string.settings_voice_desc_microphone),
        )
        assertEquals(
            "nothing to grant means no settings action anywhere",
            0,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-expandedAllGranted",
            "expanded card with microphone, overlay and full-screen all granted: the all-granted line and " +
                "three granted status rows, no description and no settings action",
            tree,
        )
    }

    /**
     * `allowVoiceCalls = false` adds its own line above the body without replacing it
     * (`VoiceCallPermissionsCard.kt:196-206`): the permission list stays, because inbound calls being off
     * does not make the permissions irrelevant.
     */
    @Test
    fun expandedCardWithVoiceCallsDisabled_matchesSemanticsSnapshot() {
        renderCard(allowVoiceCalls = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_calls_disabled),
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_open_settings),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_all_granted),
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-expandedCallsDisabled",
            "expanded card with allowVoiceCalls = false and permissions missing: the calls-disabled line " +
                "above the unchanged missing-permission list",
            tree,
        )
    }

    /**
     * The pre-Android-14 shape: `needsFullScreenPermission` is false below `UPSIDE_DOWN_CAKE`
     * (`VoiceCallPermissionsCard.kt:74`), so both bodies carry two rows and neither mentions full-screen.
     */
    @Test
    @Config(sdk = [33])
    fun expandedCardOnAndroid13_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            harnessResText(R.string.settings_voice_missing_permissions),
            harnessResText(R.string.settings_voice_perm_microphone),
            harnessResText(R.string.settings_voice_perm_overlay),
        )
        assertTreeLacksContent(
            tree,
            harnessResText(R.string.settings_voice_perm_fullscreen),
            harnessResText(R.string.settings_voice_desc_fullscreen),
        )
        assertEquals(
            "on API 33 the card offers one action per row it actually renders",
            2,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
        assertSemanticsSnapshot(
            "VoiceCallPermissionsCard-android13MissingPermissions",
            "expanded card on Android 13 with microphone and overlay denied: two rows and two actions, " +
                "no full-screen permission mentioned anywhere",
            tree,
        )
    }

    /**
     * Render the real card in a frame tall enough to hold it, with [permissions] already installed.
     *
     * [settleFirstPoll] = false leaves the composition parked on the spinner branch (see the class doc for
     * why the clock is never on auto-advance here).
     */
    private fun renderCard(
        isExpanded: Boolean = true,
        allowVoiceCalls: Boolean = true,
        settleFirstPoll: Boolean = true,
    ) {
        permissions.applyPermissionShadow(composeRule.activity)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    recorder.Card(
                        isExpanded = isExpanded,
                        allowVoiceCalls = allowVoiceCalls,
                    )
                }
            }
        }
        if (settleFirstPoll) {
            settleFirstPermissionPoll()
        } else {
            composeRule.waitForIdle()
        }
    }

    /** Advance exactly the card's initial 500 ms poll delay, so the first status read lands. */
    private fun settleFirstPermissionPoll() {
        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** `VoiceCallPermissionsCard.kt:79` — the first poll's delay. */
        private const val INITIAL_POLL_DELAY_MS = 600L

        /** The semantics role `CircularProgressIndicator` publishes in the spinner branch. */
        private const val PROGRESS_ROLE = "ProgressBar"
    }
}
