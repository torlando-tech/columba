package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import network.columba.app.ui.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.BatteryOptimizationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import network.columba.app.rns.api.R as RnsApiR

/**
 * Layer B for [BatteryOptimizationCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1): state
 * in → UI out, and what each touch target really does.
 *
 * Two parameters carry callbacks — `onExpandedChange` (the whole card header is the toggle,
 * `BatteryOptimizationCard.kt:118-122`) and `onBatteryProfileChange` (one `selectable` row per
 * `BatteryProfile`, `BatteryOptimizationCard.kt:191-199`). Both are recorded by lambdas in a list, the
 * house fixture idiom, so an invocation with the wrong argument fails as loudly as a missing one.
 *
 * The card's other three actions are side effects on the OS, not callbacks: `Request Exemption` calls
 * `BatteryOptimizationManager.recordPromptShown` + `requestBatteryOptimizationExemption`, while
 * `Open Battery Settings Manually` and the exempted branch's `View Battery Settings` go straight to
 * `context.startActivity(createBatterySettingsIntent())`. The exemption state comes from Robolectric's
 * `PowerManager` shadow, and the consequences are read back as the intents the host activity was asked to
 * start plus the prompt timestamp written to `columba_prefs`: `BatteryOptimizationManager` and its OEM
 * fallback (try the direct request, fall back to the settings page when nothing resolves it) run as
 * production code in every test but
 * `requestExemptionClick_delegatesBothManagerEntryPointsWithTheHostContext`, the one place the argument
 * itself is the claim, where the object is swapped with explicit stubs for the three entry points the card
 * reaches (no relaxed mock) and both calls are verified against the host context. `recordPromptShown` is
 * asserted on the request path and asserted *not* to happen on the manual path, which is the only thing
 * that tells the two otherwise identical settings intents apart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BatteryOptimizationCardTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val expandedRequests = mutableListOf<Boolean>()
    private val profileRequests = mutableListOf<BatteryProfile>()

    @Test
    fun collapsedCardHeaderClick_requestsExpansion() {
        renderCard(isExpanded = false)

        clickHeaderChevron(R.string.collapsible_card_expand)

        assertEquals("the header must request expansion with the toggled value", listOf(true), expandedRequests)
    }

    @Test
    fun expandedCardHeaderClick_requestsCollapse() {
        renderCard()

        clickHeaderChevron(R.string.collapsible_card_collapse)

        assertEquals("the header must request collapse with the toggled value", listOf(false), expandedRequests)
    }

    @Test
    fun profileRowClick_reportsTappedProfile() {
        renderCard()

        clickProfileRow(BatteryProfile.PERFORMANCE)

        assertEquals(
            "tapping the Performance row must report exactly that profile",
            listOf(BatteryProfile.PERFORMANCE),
            profileRequests,
        )
    }

    @Test
    fun alreadySelectedProfileRowClick_stillReportsThatProfile() {
        renderCard(profile = BatteryProfile.MAXIMUM_BATTERY)

        clickProfileRow(BatteryProfile.MAXIMUM_BATTERY)

        assertEquals(
            "`selectable` re-invokes for the row that is already selected; the card does not de-dupe, " +
                "so an extraction that adds a guard would change what the settings ViewModel receives",
            listOf(BatteryProfile.MAXIMUM_BATTERY),
            profileRequests,
        )
    }

    @Test
    fun backendWithoutProfileTuning_hasNoSelectableRowsAndReportsNothing() {
        renderCard(caps = PYTHON_CAPS)

        assertEquals(
            "a backend reporting batteryProfileTuning UNSUPPORTED must not render the picker at all",
            0,
            rowNodes().fetchSemanticsNodes().size,
        )
        composeRule
            .onNode(hasText(res(R.string.settings_battery_not_exempted_hint), substring = false))
            .assertExists()

        composeRule.waitForIdle()
        assertEquals("no row means nothing to report", emptyList<BatteryProfile>(), profileRequests)
    }

    @Test
    fun selectedProfileRow_followsTheBatteryProfileParameter() {
        renderCard(profile = BatteryProfile.PERFORMANCE)

        val selected = composeRule.onAllNodes(SELECTABLE_ROW and SELECTED)
        assertEquals("exactly one profile row may be selected", 1, selected.fetchSemanticsNodes().size)
        selected[0].assert(hasText(res(RnsApiR.string.battery_profile_performance_name), substring = false))
        composeRule
            .onNode(
                SELECTABLE_ROW and
                    SELECTED and
                    hasText(res(RnsApiR.string.battery_profile_maximum_name), substring = false),
            ).assertDoesNotExist()
    }

    @Test
    fun requestExemptionClick_recordsPromptAndFallsBackToSettingsWhenNothingResolvesIt() {
        assertEquals("the prompt timestamp must start unset", 0L, lastPromptRecordedAt())
        renderCard()

        clickButton(R.string.settings_battery_request_exemption)

        // Robolectric resolves no component for the direct request, so this pins the manager's OEM
        // fallback: the general battery-optimization settings page, not a silent no-op.
        assertEquals(
            "with no resolver for the direct request the manager must fall back to the settings page",
            listOf(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            startedIntentActions(),
        )
        assertTrue(
            "requesting exemption must stamp the prompt timestamp so the seven-day prompt throttle works",
            lastPromptRecordedAt() > 0L,
        )
    }

    @Test
    fun requestExemptionClick_delegatesBothManagerEntryPointsWithTheHostContext() {
        // What the card owes, independent of which intent branch the manager ends up taking: stamp the
        // prompt AND request the exemption, both against the context the card was composed in. Robolectric
        // resolves no component for `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, so the real-manager test
        // above can only ever observe the OEM fallback page; taking the manager as a strict mock here is
        // what pins the two calls themselves, and the untouched-prefs assertion shows the stub — not the
        // real manager — answered them.
        mockkObject(BatteryOptimizationManager)
        try {
            every { BatteryOptimizationManager.isIgnoringBatteryOptimizations(any()) } returns false
            every { BatteryOptimizationManager.recordPromptShown(any()) } just Runs
            every { BatteryOptimizationManager.requestBatteryOptimizationExemption(any()) } returns true

            renderCard()
            clickButton(R.string.settings_battery_request_exemption)

            verify(exactly = 1) { BatteryOptimizationManager.recordPromptShown(composeRule.activity) }
            verify(exactly = 1) {
                BatteryOptimizationManager.requestBatteryOptimizationExemption(composeRule.activity)
            }
            assertEquals(
                "with the manager stubbed nothing may reach the prefs file for real",
                0L,
                lastPromptRecordedAt(),
            )
        } finally {
            unmockkObject(BatteryOptimizationManager)
        }
    }

    @Test
    fun manualSettingsClick_opensBatterySettingsWithoutRecordingAPrompt() {
        assertEquals(0L, lastPromptRecordedAt())
        renderCard()

        clickButton(R.string.settings_battery_open_manual)

        assertEquals(
            "the manual route opens the same settings page as the fallback, but bypasses the manager",
            listOf(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            startedIntentActions(),
        )
        assertEquals(
            "opening the settings page by hand is not a prompt: stamping it would silence the " +
                "request-exemption button for a week",
            0L,
            lastPromptRecordedAt(),
        )
    }

    @Test
    fun viewSettingsClickWhileExempted_opensBatterySettingsOnly() {
        renderCard(exempted = true)

        clickButton(R.string.settings_battery_view_settings)

        assertEquals(
            "the exempted branch offers only the settings page — no exemption request is possible here",
            listOf(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            startedIntentActions(),
        )
        assertEquals(0L, lastPromptRecordedAt())
    }

    @Test
    fun resumeAfterExemptionIsGranted_showsGrantedStatusWithoutRecreatingTheCard() {
        renderCard()
        composeRule
            .onNode(hasText(res(R.string.settings_battery_not_exempted_hint), substring = false))
            .assertExists()

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        setExemption(exempted = true)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        composeRule
            .onNode(hasText(res(R.string.settings_battery_exempted_hint), substring = false))
            .assertExists()
        composeRule
            .onNode(hasText(res(R.string.settings_battery_not_exempted_hint), substring = false))
            .assertDoesNotExist()
        assertEquals(
            "the ON_RESUME refresh must re-read status only, never mutate expansion",
            emptyList<Boolean>(),
            expandedRequests,
        )
    }

    private fun renderCard(
        isExpanded: Boolean = true,
        profile: BatteryProfile = BatteryProfile.BALANCED,
        caps: BackendCapabilities = KOTLIN_CAPS,
        exempted: Boolean = false,
    ) {
        setExemption(exempted)
        composeRule.setContent {
            ColumbaTheme {
                // The band `SettingsScreen` really gives the card: the card is ~700 dp expanded, and in
                // a bare composition its buttons sit below the test viewport, where a click aimed at them
                // lands on nothing at all.
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CompositionLocalProvider(LocalCapabilities provides caps) {
                        BatteryOptimizationCard(
                            isExpanded = isExpanded,
                            onExpandedChange = { expandedRequests += it },
                            batteryProfile = profile,
                            onBatteryProfileChange = { profileRequests += it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** See the Layer-A test: the shadow must be set on the host activity's own `PowerManager`. */
    private fun setExemption(exempted: Boolean) {
        val powerManager = composeRule.activity.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(composeRule.activity.packageName, exempted)
    }

    /** The three profile rows, and only them: rows are the `selectable` boundaries with a click action. */
    private fun rowNodes() = composeRule.onAllNodes(SELECTABLE_ROW)

    private fun clickProfileRow(profile: BatteryProfile) {
        composeRule
            .onNode(SELECTABLE_ROW and hasText(res(nameRes(profile)), substring = false))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    /**
     * Click the header chevron: the only node whose bounds are guaranteed to be card chrome rather than
     * the scrolling body, so the click cannot land on a row or a button instead of the card's own
     * `clickable { onExpandedChange(!isExpanded) }`.
     */
    private fun clickHeaderChevron(labelRes: Int) {
        composeRule
            .onNode(hasContentDescription(res(labelRes)), useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()
    }

    private fun clickButton(labelRes: Int) {
        composeRule
            .onNode(hasClickAction() and hasText(res(labelRes), substring = false))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    private fun startedIntentActions(): List<String?> = drainStartedIntents().map { it.action }

    /** Consume Robolectric's started-activity queue so a second, unexpected intent cannot hide. */
    private fun drainStartedIntents(): List<Intent> = generateSequence { shadowOf(composeRule.activity).nextStartedActivity }.toList()

    /** `BatteryOptimizationManager.recordPromptShown`'s timestamp, read from the same prefs file. */
    private fun lastPromptRecordedAt(): Long =
        composeRule.activity
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(PREFS_KEY_LAST_PROMPT, 0L)

    private fun nameRes(profile: BatteryProfile): Int =
        when (profile) {
            BatteryProfile.MAXIMUM_BATTERY -> RnsApiR.string.battery_profile_maximum_name
            BatteryProfile.BALANCED -> RnsApiR.string.battery_profile_balanced_name
            BatteryProfile.PERFORMANCE -> RnsApiR.string.battery_profile_performance_name
        }

    private fun res(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    companion object {
        /** A kotlin-backend capability snapshot: the in-app battery profile knob exists. */
        private val KOTLIN_CAPS: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(
                        batteryProfileTuning = BackendCapabilities.Support.FULL,
                    ),
            )

        /** The python backend's snapshot: `batteryProfileTuning` UNSUPPORTED. */
        private val PYTHON_CAPS: BackendCapabilities = BackendCapabilities.UNKNOWN

        /**
         * A `selectable` profile row: the role `Modifier.selectable` publishes plus the click action its
         * `onClick` adds — which is also what separates a row from the presentational `RadioButton` inside
         * it, whose `onClick = null` leaves it without an action.
         */
        private val SELECTABLE_ROW: SemanticsMatcher =
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasClickAction()

        /** Rows publish `Selected = 'false'` too, so this is the only property that tells them apart. */
        private val SELECTED: SemanticsMatcher =
            SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

        /** `BatteryOptimizationManager.kt:20-21` — the prefs file and key the prompt throttle reads. */
        private const val PREFS_NAME = "columba_prefs"
        private const val PREFS_KEY_LAST_PROMPT = "last_battery_prompt_time"
    }
}
