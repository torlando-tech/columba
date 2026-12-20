package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.util.validation.ValidationConstants
import network.columba.app.ui.model.InterfaceConfigState
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [AndroidBLEFields]: Robolectric over the real production composable,
 * with a recorder at its single seam (`onConfigUpdate`, `InterfaceConfigDialog.kt:592-596`). The section is
 * stateless — every field it renders is read back out of [InterfaceConfigState] and every edit is a `copy()`
 * handed to the caller — so the recorder plus a hoisted caller state captures the whole observable behavior,
 * including the half the ViewModel does: which fields a preset click is allowed to rewrite.
 *
 * Per callback and guard:
 *  - the device-name field's length guard (`:607-612`) accepts exactly `MAX_DEVICE_NAME_LENGTH` characters
 *    and swallows the one past it, and its counter line exists only while the name is non-empty (`:621`);
 *  - `maxConnections` forwards the typed text verbatim (no numeric coercion here) without disturbing the
 *    sibling fields in the same `copy()`;
 *  - each preset button either rewrites *all four* intervals to `BlePowerPreset.getSettings` values
 *    (`:682-691`) — pinned against the numbers in `BlePowerSettings.kt:25-27`, not against the section — or,
 *    for `custom`, changes only `blePowerPreset` and leaves the user's intervals alone (`:693`);
 *  - the four sliders are the only nodes gated by `enabled = isCustom` (`:742`, `:762`, `:782`, `:813`), and
 *    an interactive one converts seconds back to milliseconds into its own field and no other (`:739`);
 *  - the duty-cycle warning needs both `isCustom` and `scanDuration >= activeInterval` (`:788`);
 *  - the optional `scrollState` (`:595`) is honored on the `custom` path, because the sliders it unlocks sit
 *    below the fold of the dialog's scrolling column.
 *
 * Two harness choices are load-bearing and follow the house idiom (`ThemeSelectionCardTest.kt:96-104`):
 * the section is hosted in a `verticalScroll` column exactly as `InterfaceConfigDialog.kt:78-84` hosts it,
 * and every affordance is pulled into the viewport with `performScrollTo()` before it is touched — this
 * section is far taller than the Robolectric window, and an injected tap on an off-window node no-ops (see
 * the finding referenced from `PropagationNodeReorderListTest.kt:41-48`).
 *
 * Material 3 1.4 stopped publishing `ProgressBarRangeInfo` for `Slider` (only `disabled`, a
 * `stateDescription` holding the raw value, and a `SetProgress` accessibility action survive —
 * `SliderKt.sliderSemantics`), so the sliders are addressed by that pair: `SetProgress` marks them as
 * sliders, and the state description — the same number the seconds label above them prints — picks one out.
 * The tests therefore use four interval values whose seconds differ (7/45/12/90 for custom, 5/30/10/60 for
 * the shipped defaults), so an ambiguous selection fails loudly with "2 nodes found" instead of quietly
 * exercising the wrong field. The drag test asserts a landing *region* rather than one tick, because the
 * tick it reaches depends on the pixel width the rig gives the track.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AndroidBLEFieldsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every state the section handed to its caller, in call order. */
    private class Recorder {
        val updates = mutableListOf<InterfaceConfigState>()
    }

    // ========== device name ==========

    /**
     * The field's own length guard, not a caller that happens to drop long names: the hoisted state tracks
     * what the section reports, so an accepted 30-character name re-renders at the cap and the 31st character
     * produces no report at all — the value the caller already has stays at 30.
     */
    @Test
    fun deviceNameField_acceptsUpToTheCapAndNeverReportsOneCharacterPastIt() {
        val recorder = Recorder()
        renderSection(Android, recorder)
        val cap = ValidationConstants.MAX_DEVICE_NAME_LENGTH

        deviceNameField().performTextInput("a".repeat(cap))

        assertEquals(1, recorder.updates.size)
        assertEquals("a".repeat(cap), recorder.updates.last().deviceName)
        composeRule.onNodeWithText(resText(R.string.iface_cfg_device_name_counter, cap, cap)).assertIsDisplayed()

        deviceNameField().performTextInput("x")

        assertEquals(1, recorder.updates.size)
        composeRule.onNodeWithText(resText(R.string.iface_cfg_device_name_counter, cap, cap)).assertIsDisplayed()
    }

    /**
     * An empty name renders the advice line but no counter (`:621` gates it on `deviceName.isNotEmpty()`), so
     * the counter is a real state read rather than a static caption.
     */
    @Test
    fun emptyDeviceName_omitsTheCharacterCounterAndKeepsTheAdviceLine() {
        renderSection(Android)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_device_name_support)).assertIsDisplayed()
        composeRule.onAllNodes(hasText("characters", substring = true)).assertCountEquals(0)
    }

    /**
     * An error from the ViewModel is additive here: the supporting block is a `Column` that keeps the counter
     * and the advice line next to the error (`:618-637`), unlike the proxy fields in `TCPClientFields`, whose
     * support line the error replaces.
     */
    @Test
    fun deviceNameError_rendersAlongsideTheCounterAndAdviceLine() {
        renderSection(Android.copy(deviceName = "overlongname", deviceNameError = UiMessage.Raw("Device name is too long")))

        composeRule.onNodeWithText("Device name is too long").assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_device_name_counter, 12, 30)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_device_name_support)).assertIsDisplayed()
    }

    // ========== max connections ==========

    /**
     * The text is forwarded exactly as typed (`:642`): no parse, no clamp, no trim, and the sibling
     * `deviceName` survives the `copy()`, so the caller can attribute the edit to one field.
     */
    @Test
    fun maxConnectionsField_reportsTypedTextAndLeavesTheDeviceNameAlone() {
        val recorder = Recorder()
        val given = Android.copy(deviceName = "columba-x", maxConnections = "")
        renderSection(given, recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_max_connections_label))
            .performScrollTo()
            .performTextInput("12")

        assertEquals(1, recorder.updates.size)
        assertEquals(given.copy(maxConnections = "12"), recorder.updates.last())
    }

    // ========== power presets ==========

    /**
     * Selection is a pure read of `blePowerPreset` (`:680`): the state names one preset and exactly that
     * button carries the selected flag.
     */
    @Test
    fun presetRow_marksOnlyThePresetNamedByTheStateAsSelected() {
        renderSection(Android.copy(blePowerPreset = "battery_saver"))

        presetButton(R.string.iface_cfg_preset_battery_saver).assertIsSelected()
        presetButton(R.string.iface_cfg_preset_performance).assertIsNotSelected()
        presetButton(R.string.iface_cfg_preset_balanced).assertIsNotSelected()
        presetButton(R.string.iface_cfg_preset_custom).assertIsNotSelected()
    }

    /**
     * `performance` is not just a label: the click hands over the four interval values from
     * `BlePowerPreset.getSettings(PERFORMANCE)` (3000 / 15000 / 5000 / 30000 ms, `BlePowerSettings.kt:25`) on
     * top of the preset name, and the seconds labels follow the new state. Pinning the numbers here is what
     * makes an extraction that forgot the fan-out visible.
     */
    @Test
    fun tappingPerformance_rewritesEveryIntervalToThePerformancePresetValues() {
        val recorder = Recorder()
        renderSection(Android, recorder)

        tapPreset(R.string.iface_cfg_preset_performance)

        assertEquals(1, recorder.updates.size)
        val applied = recorder.updates.last()
        assertEquals("performance", applied.blePowerPreset)
        assertEquals("3000", applied.bleDiscoveryIntervalMs)
        assertEquals("15000", applied.bleDiscoveryIntervalIdleMs)
        assertEquals("5000", applied.bleScanDurationMs)
        assertEquals("30000", applied.bleAdvertisingRefreshIntervalMs)
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_interval_active, 3)).assertIsDisplayed()
    }

    /**
     * A second preset rewrites to *its* own numbers (15000 / 120000 / 8000 / 90000), so the fan-out cannot be
     * a hardcoded copy of one profile: `scanDuration` even moves the wrong way (10000 → 8000), which is the
     * non-monotonic profile table the model documents.
     */
    @Test
    fun tappingBatterySaver_rewritesEveryIntervalToTheBatterySaverPresetValues() {
        val recorder = Recorder()
        renderSection(Android, recorder)

        tapPreset(R.string.iface_cfg_preset_battery_saver)

        assertEquals(1, recorder.updates.size)
        val applied = recorder.updates.last()
        assertEquals("battery_saver", applied.blePowerPreset)
        assertEquals("15000", applied.bleDiscoveryIntervalMs)
        assertEquals("120000", applied.bleDiscoveryIntervalIdleMs)
        assertEquals("8000", applied.bleScanDurationMs)
        assertEquals("90000", applied.bleAdvertisingRefreshIntervalMs)
    }

    /**
     * `custom` is the guarded branch (`:693`): only the preset name changes. A caller that had dialled in
     * 7s / 45s / 12s / 90s must keep them, because that is the whole point of switching to custom.
     */
    @Test
    fun tappingCustom_changesOnlyThePresetAndKeepsEveryIntervalTheCallerSupplied() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        tapPreset(R.string.iface_cfg_preset_custom)

        assertEquals(1, recorder.updates.size)
        assertEquals(CustomDial.copy(blePowerPreset = "custom"), recorder.updates.last())
    }

    /**
     * The helper line is chosen by the same preset string (`:711-717`), and only one line is on screen — a
     * `when` that fell through to `else -> ""` would leave an empty text node, so the other three lines are
     * asserted absent rather than the shown one alone.
     */
    @Test
    fun helperLine_showsOnlyTheSelectedPresetsDescription() {
        renderSection(Android.copy(blePowerPreset = "battery_saver"))

        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_desc_battery_saver)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_desc_performance)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_desc_balanced)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_desc_custom)).assertDoesNotExist()
    }

    // ========== sliders ==========

    /**
     * All four sliders are gated by `enabled = isCustom` (`:742`/`:762`/`:782`/`:813`), so with any other
     * preset none of them is interactive — the count is pinned first so a slider that had quietly disappeared
     * could not pass by leaving nothing to assert about.
     */
    @Test
    fun intervalSliders_areAllDisabledWhileThePresetIsNotCustom() {
        renderSection(Android)

        composeRule.onAllNodes(SLIDER).assertCountEquals(4)
        for (index in 0 until 4) {
            composeRule.onAllNodes(SLIDER)[index].assertIsNotEnabled()
        }
    }

    /** The same four become interactive once the caller reports `custom`. */
    @Test
    fun intervalSliders_areAllEnabledOnceThePresetIsCustom() {
        renderSection(CustomDial)

        composeRule.onAllNodes(SLIDER).assertCountEquals(4)
        for (index in 0 until 4) {
            composeRule.onAllNodes(SLIDER)[index].assertIsEnabled()
        }
    }

    /**
     * The active-interval slider converts seconds back to milliseconds (`:739`) into *its own* field: the
     * whole reported state is compared, so an update that landed on the idle slider (or rewrote two fields)
     * is a failure, and the seconds label follows without the caller having to ask.
     */
    @Test
    fun customActiveScanIntervalSlider_reportsItsSecondsBackAsMillisecondsIntoItsOwnField() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_interval_active, 7)).assertIsDisplayed()
        sliderAt("7.0").performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(12f) }

        assertEquals(1, recorder.updates.size)
        assertEquals(CustomDial.copy(bleDiscoveryIntervalMs = "12000"), recorder.updates.last())
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_interval_active, 12)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_interval_active, 7)).assertDoesNotExist()
    }

    /**
     * The idle-interval slider is its own sink (`:762`): driving it reports into
     * `bleDiscoveryIntervalIdleMs` only — the active interval, scan duration and advertising refresh the caller
     * handed in ride along — and its own seconds label follows. The enabled/disabled counts above cannot make
     * that claim; a report aimed at the wrong slider fails on the whole-state comparison.
     */
    @Test
    fun customIdleIntervalSlider_reportsItsSecondsBackAsMillisecondsIntoItsOwnField() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        sliderAt("45.0").performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(60f) }

        assertEquals(1, recorder.updates.size)
        assertEquals(CustomDial.copy(bleDiscoveryIntervalIdleMs = "60000"), recorder.updates.last())
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scan_interval_idle, 60))
            .performScrollTo()
            .assertIsDisplayed()
    }

    /** The third sink, `bleScanDurationMs` (`:782`), same contract: whole state, own field, own label. */
    @Test
    fun customScanDurationSlider_reportsItsSecondsBackAsMillisecondsIntoItsOwnField() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        sliderAt("12.0").performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(5f) }

        assertEquals(1, recorder.updates.size)
        assertEquals(CustomDial.copy(bleScanDurationMs = "5000"), recorder.updates.last())
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scan_duration, 5))
            .performScrollTo()
            .assertIsDisplayed()
    }

    /** The fourth sink, `bleAdvertisingRefreshIntervalMs` (`:813`), completes the four-slider table. */
    @Test
    fun customAdvertisingRefreshSlider_reportsItsSecondsBackAsMillisecondsIntoItsOwnField() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        sliderAt("90.0").performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(120f) }

        assertEquals(1, recorder.updates.size)
        assertEquals(CustomDial.copy(bleAdvertisingRefreshIntervalMs = "120000"), recorder.updates.last())
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_ad_refresh_interval, 120))
            .performScrollTo()
            .assertIsDisplayed()
    }

    /**
     * The same field driven by a finger instead of an accessibility action, and the control that keeps the
     * disabled case below honest: the drag runs from the middle of the track past its right end, so the last
     * report must carry a value near the top of the 3–30 s range in the active-interval field — as whole
     * seconds, since the slider is stepped — and no report along the way may have moved any other field. A
     * gesture that never reached the slider fails on the empty list instead of silently proving nothing.
     */
    @Test
    fun customActiveScanIntervalSlider_draggingItRightwardsReportsWholeSecondsIntoItsOwnFieldOnly() {
        val recorder = Recorder()
        renderSection(CustomDial, recorder)

        sliderAt("7.0").performScrollTo().dragRightwards()

        assertTrue("the drag must report at least once", recorder.updates.isNotEmpty())
        val landed = recorder.updates.last().bleDiscoveryIntervalMs.toLongOrNull()
        assertTrue(
            "expected a whole number of milliseconds, got ${recorder.updates.last().bleDiscoveryIntervalMs}",
            landed != null,
        )
        assertTrue("the stepped slider may only report whole seconds, got $landed", landed!! % 1000L == 0L)
        assertTrue(
            "the drag must land on the 3 s..30 s range, towards its maximum, got $landed",
            landed in 25000L..30000L,
        )
        assertTrue(
            "only the active interval may move during the drag",
            recorder.updates.all {
                it.blePowerPreset == "custom" &&
                    it.bleDiscoveryIntervalIdleMs == "45000" &&
                    it.bleScanDurationMs == "12000" &&
                    it.bleAdvertisingRefreshIntervalMs == "90000"
            },
        )
    }

    /**
     * The gate has to hold against a finger, not only against the accessibility flag: dragging the
     * idle-interval slider of a `balanced` section across its full width must report nothing and leave the
     * label where it was. [customActiveScanIntervalSlider_draggingItRightwardsReportsWholeSecondsIntoItsOwnFieldOnly]
     * runs the identical gesture on an enabled slider, so the silence here can only come from the gate.
     */
    @Test
    fun disabledIdleIntervalSlider_swallowsADragAndReportsNothing() {
        val recorder = Recorder()
        renderSection(Android, recorder)

        val slider = sliderAt("30.0").performScrollTo()
        slider.assertIsNotEnabled()
        slider.dragRightwards()

        assertEquals(emptyList<InterfaceConfigState>(), recorder.updates)
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_interval_idle, 30)).assertIsDisplayed()
    }

    // ========== duty-cycle warning ==========

    /** `custom` plus `scanDuration >= activeInterval` is the warning's condition (`:788`). */
    @Test
    fun customPresetWithScanDurationReachingTheActiveInterval_showsTheDutyCycleWarning() {
        renderSection(CustomDial.copy(bleDiscoveryIntervalMs = "5000", bleScanDurationMs = "10000"))

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scan_duty_warning))
            .performScrollTo()
            .assertIsDisplayed()
    }

    /** The other half of the comparison: a short scan under the interval is not warned about. */
    @Test
    fun customPresetWithScanDurationBelowTheActiveInterval_hidesTheDutyCycleWarning() {
        renderSection(CustomDial.copy(bleDiscoveryIntervalMs = "8000", bleScanDurationMs = "4000"))

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_duty_warning)).assertDoesNotExist()
    }

    /**
     * And the `isCustom` half: these are the same overlapping durations as the warned case, and a non-custom
     * preset must not show the warning, because the sliders behind it are not editable anyway.
     */
    @Test
    fun nonCustomPresetWithOverlappingDurations_hidesTheDutyCycleWarning() {
        renderSection(Android.copy(bleDiscoveryIntervalMs = "5000", bleScanDurationMs = "10000"))

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scan_duty_warning)).assertDoesNotExist()
    }

    // ========== scroll affordance ==========

    /**
     * The optional `scrollState` (`:595`) exists because the custom sliders sit at the bottom of a scrolling
     * dialog: choosing `custom` must scroll the caller's column to the end, or the sliders the user just
     * unlocked are off-screen. The click is driven through `OnClick` rather than [tapPreset] so that the only
     * thing able to move [scrollState] here is the click handler itself; the preset fan-out is asserted in the
     * same breath, since both happen in one handler.
     *
     * Characterized, not endorsed: the handler scrolls to the end the column had when it ran, and selecting
     * `custom` simultaneously reveals the four sliders, which extend the column past that point — so the last
     * slider is still below the fold after the very click that unlocked it.
     */
    @Test
    fun customPresetClickWithAScrollHost_appliesThePresetAndScrollsTheSectionToEnd() {
        val recorder = Recorder()
        val scrollState = ScrollState(0)
        renderSection(Android, recorder, scrollState)
        val endBeforeReveal = scrollState.maxValue
        assertTrue("the section must overflow the window", endBeforeReveal > 0)

        presetButton(R.string.iface_cfg_preset_custom).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, recorder.updates.size)
        assertEquals("custom", recorder.updates.last().blePowerPreset)
        assertEquals(endBeforeReveal, scrollState.value)
        assertTrue(
            "revealing the custom sliders must extend the scrollable range",
            scrollState.maxValue > endBeforeReveal,
        )
    }

    // ========== Rig ==========

    /**
     * The section inside a caller that keeps what it is told, inside the scrolling column
     * `InterfaceConfigDialog.kt:78-84` gives it: one recorder for the reports, and the reported state fed back
     * in, so every assertion below observes the section rendering what it just handed out. [scrollState] is
     * passed through to the section for the tests that need to observe the scroll affordance.
     */
    private fun renderSection(
        initial: InterfaceConfigState,
        recorder: Recorder = Recorder(),
        scrollState: ScrollState = ScrollState(0),
    ) {
        composeRule.setContent {
            var state by remember { mutableStateOf(initial) }
            Column(modifier = Modifier.verticalScroll(scrollState)) {
                AndroidBLEFields(
                    configState = state,
                    onConfigUpdate = { updated ->
                        recorder.updates += updated
                        state = updated
                    },
                    scrollState = scrollState,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** One preset's segmented button, addressed by its own resource label rather than a copy of it. */
    private fun presetButton(labelRes: Int) = composeRule.onNodeWithText(resText(labelRes))

    /** Scrolls a preset into the rig's viewport before tapping it, the way the dialog's column does. */
    private fun tapPreset(labelRes: Int) {
        presetButton(labelRes).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun deviceNameField(): SemanticsNodeInteraction =
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_device_name_label))
            .performScrollTo()

    private fun sliderAt(stateDescription: String) = composeRule.onNode(sliderShowing(stateDescription))

    /**
     * A finger drag from the middle of the node to beyond its right edge, which is past the track's end and
     * therefore drives whatever range the slider declares towards its maximum. Built from the low-level
     * injection primitives because BOM 2026.05.01 hides the old named swipe helpers — the same rename
     * `PropagationNodeReorderListTest.kt:41-48` records.
     */
    private fun SemanticsNodeInteraction.dragRightwards(): SemanticsNodeInteraction {
        performTouchInput {
            down(center)
            advanceEventTime(100L)
            moveTo(percentOffset(1.2f, 0.5f))
            advanceEventTime(100L)
            up()
        }
        composeRule.waitForIdle()
        return this
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        /** An `AndroidBLE` interface with the shipped `balanced` intervals (5s / 30s / 10s / 60s). */
        private val Android =
            InterfaceConfigState(
                type = "AndroidBLE",
                blePowerPreset = "balanced",
                bleDiscoveryIntervalMs = "5000",
                bleDiscoveryIntervalIdleMs = "30000",
                bleScanDurationMs = "10000",
                bleAdvertisingRefreshIntervalMs = "60000",
            )

        /** A hand-dialled `custom` state; the four seconds values differ so each slider is addressable. */
        private val CustomDial =
            InterfaceConfigState(
                type = "AndroidBLE",
                blePowerPreset = "custom",
                bleDiscoveryIntervalMs = "7000",
                bleDiscoveryIntervalIdleMs = "45000",
                bleScanDurationMs = "12000",
                bleAdvertisingRefreshIntervalMs = "90000",
            )

        /** The only semantics `Slider` still publishes: an accessibility action to set its value. */
        private val SLIDER: SemanticsMatcher =
            SemanticsMatcher("IsSlider") { it.config.contains(SemanticsActions.SetProgress) }

        /**
         * One slider by the value it renders. Material 3 1.4 publishes no range for a `Slider`, so this is the
         * only handle available — valid only while the section's four intervals are distinct seconds, which
         * [CustomDial] and [Android] both guarantee.
         */
        private fun sliderShowing(stateDescription: String): SemanticsMatcher =
            SLIDER and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateDescription)
    }
}
