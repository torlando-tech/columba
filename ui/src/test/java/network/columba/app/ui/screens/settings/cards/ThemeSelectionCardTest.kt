package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.ui.theme.CustomTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ThemeSelectionCard] and [ThemeColorPreview]: Robolectric over the
 * real production composables, faked only at their seams — recorders for `onExpandedChange`,
 * `onThemeChange`, `onThemeModeChange` and `onNavigateToCustomThemes`, which together are the card's whole
 * observable effect (`ThemeSelectionCard.kt:41-50`: no ViewModel, no capability lookup, no navigation host
 * behind them). The caller's half — `SettingsScreen.kt:593-602` routes those four to
 * `viewModel.setTheme` / `setThemeMode` / `toggleCardExpanded` and a navigation lambda — is deliberately
 * not modeled: pinning that the card hands over the exact selected [AppTheme] object, once, is what keeps a
 * `:ui` extraction from persisting the wrong theme or swallowing the tap.
 *
 * Covered, per callback: `onThemeChange` from an unselected built-in chip, from the already-selected chip
 * (production has no de-dup guard — `ThemeChipRow` passes `onClick = { onSelect(option) }` unconditionally,
 * `:219`, and the Settings screen writes the same value back), and from a custom chip, where the argument
 * must be the caller's [CustomTheme] instance rather than the preset it was duplicated from;
 * `onThemeModeChange` from an unselected mode chip and from the selected one, never crossing into
 * `onThemeChange`; `onNavigateToCustomThemes` from the header route button, including the case where the
 * caller leaves it out and takes the default no-op (`:49`); and `onExpandedChange` from both of the two
 * surfaces that raise it — the header row's `clickable` and the chevron `IconButton`
 * (`CollapsibleSettingsCard.kt:91` and `:115`) — each carrying the negation of the flag the card was given.
 *
 * States, beyond the callbacks: which group holds the one selected chip (built-in vs custom — the card
 * compares `selected == option` across two separate `ThemeChipRow`s, so a custom selection must leave all
 * eight built-ins unselected), that `customThemes.isEmpty` removes the whole custom section including its
 * heading (`:117`), that a collapsed card composes no chips, no description and no preview row at all while
 * its header route survives, and that both `selectedTheme` and `themeMode` are rendered rather than latched:
 * the live-composition tests change those parameters inside one composition — which is what the Settings
 * screen does when a repository update or another card moves them — and require the check mark, the
 * description line and the preview's appearance word to follow without a single callback firing.
 *
 * `ThemeColorPreview`'s three swatches are `Box(Modifier.background(...))` with no semantics of their own,
 * so their colors are paint-only and no test here can see them; what the preview *does* publish — the
 * "Preview:" label and the appearance word `isDark` selects (`:196`) — is pinned with both flags rendered
 * side by side, so the coupling is measured rather than recorded twice against one constant.
 *
 * Every tap is a real `performClick()`, on a node first brought into the rig's phone-sized viewport with
 * `performScrollTo()` where it starts below the fold, so an affordance that had drifted
 * out of frame fails here instead of no-oping the way an injected tap on an off-window node does (finding
 * `robolectric-verticalscroll-scroll-execution.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeSelectionCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the card raises, in call order, per sink. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        val themeChanges = mutableListOf<AppTheme>()
        val themeModeChanges = mutableListOf<ThemeMode>()
        var customThemesRouteCalls = 0
    }

    // ========== onThemeChange ==========

    /**
     * The card's central claim: the chip the user tapped is handed over as the object, once, and nothing
     * else fires — neither the mode sink nor the collapse. The Settings screen turns that single value into
     * a persisted theme, so a card that passed the chip's *label*, the currently selected theme, or its own
     * first preset would apply the wrong colors and still look right.
     */
    @Test
    fun expandedCard_builtInChipClickHandsOverThatPresetOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList(), recorder = recorder)

        presetChip(PresetTheme.OCEAN).assertIsDisplayed().performClick()

        assertEquals(listOf(PresetTheme.OCEAN), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    /**
     * Re-tapping the selected chip re-raises it: `ThemeChipRow` wires `onClick = { onSelect(option) }`
     * with no comparison against `selected` (`ThemeSelectionCard.kt:219`). That redundancy is the
     * characterized behavior, and pinning it is what stops an "optimization" during extraction from
     * deciding which taps matter — here the write is idempotent in the caller, but the card is not the
     * place to decide that.
     */
    @Test
    fun expandedCard_alreadySelectedChipClickStillHandsOverTheSelectedPreset() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.OCEAN, customThemes = emptyList(), recorder = recorder)

        presetChip(PresetTheme.OCEAN).assertIsSelected().performClick()

        assertEquals(listOf<AppTheme>(PresetTheme.OCEAN), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
    }

    /**
     * A custom chip's argument must be the caller's own [CustomTheme], not a preset with the same label
     * and not the `baseTheme` it was duplicated from: [assertSame] pins object identity, because
     * `CustomTheme` is a data class and an equality check would also pass on a re-parsed copy the
     * Settings screen would treat as a different theme when deleting it.
     */
    @Test
    fun expandedCard_customThemeChipClickHandsOverThatCustomThemeAndNotAnother() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = listOf(AURORA, SLATE), recorder = recorder)

        chipWithLabel(AURORA.displayName).intoView().performClick()

        val handed = recorder.themeChanges.single()
        assertSame(AURORA, handed)
        assertEquals(41L, (handed as CustomTheme).id)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    // ========== onThemeModeChange ==========

    /**
     * The mode chips feed a different sink than the theme chips, and hand over the enum constant — the
     * Settings screen persists `themeMode.name`, so handing over a resolved boolean or the currently
     * rendered mode would corrupt what the next launch reads back.
     */
    @Test
    fun expandedCard_modeChipClickHandsOverDarkAndNeverTouchesTheTheme() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList(), recorder = recorder)

        modeChip(ThemeMode.DARK).assertIsNotSelected().performClick()

        assertEquals(listOf(ThemeMode.DARK), recorder.themeModeChanges)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    /** Same no-de-dup rule as the theme chips: the selected mode chip re-raises its own mode. */
    @Test
    fun expandedCard_alreadySelectedModeChipClickStillHandsOverTheSameMode() {
        val recorder = Recorder()
        renderCard(isExpanded = true, themeMode = ThemeMode.SYSTEM, recorder = recorder)

        modeChip(ThemeMode.SYSTEM).assertIsSelected().performClick()

        assertEquals(listOf(ThemeMode.SYSTEM), recorder.themeModeChanges)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
    }

    // ========== onNavigateToCustomThemes ==========

    /**
     * The header route button is `headerAction` (`ThemeSelectionCard.kt:56-66`), not part of the body, and
     * its one job is to open the custom-theme screen: once, with no theme change, no mode change and no
     * collapse — the button sits between the title's `clickable` and the chevron in the same header `Row`,
     * which is exactly where an extraction can cross-wire it into `onExpandedChange`.
     */
    @Test
    fun expandedCard_headerRouteButtonOpensTheCustomThemeScreenOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = listOf(AURORA), recorder = recorder)

        routeButton().assertIsDisplayed().performClick()

        assertEquals(1, recorder.customThemesRouteCalls)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /**
     * `onNavigateToCustomThemes` carries a default (`ThemeSelectionCard.kt:49`), and the Settings screen
     * always passes one, so the default arm is only reachable through this card's other callers. The rig
     * renders this case by leaving the argument out entirely — the default is what runs, so removing it or
     * making it throw breaks this rig rather than passing quietly. Tapping the button with the default in
     * place must be inert on every *other* sink: the route itself cannot be observed through a no-op, but a
     * card that routed the button to `onThemeModeChange` or `onExpandedChange` when no callback was supplied
     * fails here.
     */
    @Test
    fun expandedCard_omittedRouteCallbackStillRendersTheButtonAndTappingItChangesNothingElse() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            selectedTheme = PresetTheme.VIBRANT,
            customThemes = emptyList(),
            recorder = recorder,
            withRouteCallback = false,
        )

        routeButton().assertIsDisplayed().performClick()

        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    // ========== onExpandedChange (two surfaces) ==========

    /**
     * The chevron is an `IconButton` inside the header's action `Row`
     * (`CollapsibleSettingsCard.kt:115-131`), a sibling of the route button, and it raises the *negated*
     * flag — `onExpandedChange(!isExpanded)` — so an expanded card must ask to collapse.
     */
    @Test
    fun expandedCard_chevronClickRequestsCollapseAndNeverChangesThemeModeOrRoute() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList(), recorder = recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    /**
     * The whole title half of the header is clickable too (`CollapsibleSettingsCard.kt:85-91`): collapsed,
     * tapping the card's title asks to expand, and — as with the chevron — touches no theme seam.
     */
    @Test
    fun collapsedCard_headerTitleClickRequestsExpansionAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = false, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList(), recorder = recorder)

        titleRow().assertIsDisplayed().performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    /** …and expanded, the same surface asks to collapse: the value tracks the flag it was handed. */
    @Test
    fun expandedCard_headerTitleClickRequestsCollapseAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList(), recorder = recorder)

        titleRow().assertIsDisplayed().performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
    }

    // ========== Which group holds the selection ==========

    /**
     * Exactly two chips read as selected in an expanded card — one mode chip and one theme chip — and they
     * are the ones the parameters name. Counting the selected chips is the part of this that a label
     * comparison cannot do: `ThemeSelectionCard` feeds `selectedTheme` to *two* different `ThemeChipRow`s
     * (built-ins at `:105-114`, customs at `:125-134`), so an extraction that dropped the equality
     * comparison, or compared per group, would light up a chip with no test naming it.
     */
    @Test
    fun expandedCard_withBuiltInSelected_marksOnlyThatChipAndItsModeChipSelected() {
        renderCard(isExpanded = true, selectedTheme = PresetTheme.SUNSET, customThemes = listOf(AURORA), themeMode = ThemeMode.DARK)

        selectedChips().assertCountEquals(2)
        presetChip(PresetTheme.SUNSET).assertIsSelected()
        presetChip(PresetTheme.VIBRANT).assertIsNotSelected()
        presetChip(PresetTheme.MONOCHROME).assertIsNotSelected()
        chipWithLabel(AURORA.displayName).assertIsNotSelected()
        modeChip(ThemeMode.DARK).assertIsSelected()
        modeChip(ThemeMode.LIGHT).assertIsNotSelected()
    }

    /**
     * A custom selection leaves all eight built-ins unselected and lights the custom chip instead — the
     * same `selected` value reaches both rows, and the rows are the only place the comparison happens.
     * The second "Custom Themes" text is the section heading the same state composes (`:118-123`), so the
     * heading and the route button are counted together here to pin that both exist at once.
     */
    @Test
    fun expandedCard_withCustomThemeSelected_leavesEveryBuiltInChipUnselected() {
        renderCard(isExpanded = true, selectedTheme = AURORA, customThemes = listOf(AURORA, SLATE), themeMode = ThemeMode.SYSTEM)

        selectedChips().assertCountEquals(2)
        chipWithLabel(AURORA.displayName).assertIsSelected()
        chipWithLabel(SLATE.displayName).assertIsNotSelected()
        PresetTheme.entries.forEach { preset -> presetChip(preset).assertIsNotSelected() }
        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_custom_themes_button), substring = false)
            .assertCountEquals(2) // the header route button and the custom-section heading
    }

    // ========== Guarded path: the custom section ==========

    /**
     * `if (customThemes.isNotEmpty())` (`ThemeSelectionCard.kt:117`) gates the whole section: with an empty
     * list neither the heading nor any custom chip is composed, so only the header's route button still
     * carries the words "Custom Themes" — one node, not two. The built-in row must be untouched by the
     * guard, which is what the chip count keeps honest.
     */
    @Test
    fun emptyCustomThemeList_omitsTheCustomSectionAndItsChipsEntirely() {
        renderCard(isExpanded = true, selectedTheme = PresetTheme.VIBRANT, customThemes = emptyList())

        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_custom_themes_button), substring = false)
            .assertCountEquals(1)
        chipWithLabel(AURORA.displayName).assertDoesNotExist()
        presetChip(PresetTheme.EXPRESSIVE).intoView()
    }

    // ========== Guarded path: collapsed ==========

    /**
     * Collapsed, the body lives in the `AnimatedVisibility` of `CollapsibleSettingsCard.kt:136-145`, which
     * does not compose its content when hidden — so description, all eleven chips and the preview row are
     * *absent* from the tree, not clipped or off-screen, and no chip can be tapped into a callback.
     * Absence is the claim: a paint-time clip would survive an extraction that made theme selection
     * possible through a collapsed card.
     */
    @Test
    fun collapsedCard_doesNotComposeChipsDescriptionOrPreviewAtAll() {
        val recorder = Recorder()
        renderCard(isExpanded = false, selectedTheme = PresetTheme.VIBRANT, customThemes = listOf(AURORA), recorder = recorder)

        composeRule.onNodeWithText(resText(R.string.theme_selection_description), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.theme_mode_title), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_theme_builtin_themes), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_theme_preview_label), substring = false).assertDoesNotExist()
        presetChip(PresetTheme.OCEAN).assertDoesNotExist()
        chipWithLabel(AURORA.displayName).assertDoesNotExist()
        selectedChips().assertCountEquals(0)

        // …while the header route (its `headerAction`) survives, and still opens the custom-theme screen.
        routeButton().assertIsDisplayed().performClick()

        assertEquals(1, recorder.customThemesRouteCalls)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
    }

    // ========== Parameters are rendered, not latched ==========

    /**
     * The hole every state-per-test above leaves open, closed on its own: a card that latched
     * `selectedTheme` into its own `remember` would pass all of them, because each hands one constant to a
     * fresh composition. Here the caller's selection changes *inside* a live composition — which is what the
     * Settings screen does when the theme is changed elsewhere or a repository update moves it
     * (`SettingsScreen.kt:596`) — and the card must follow: the check mark moves to the new chip, the
     * description line swaps and the old one leaves the tree, and no sink fires, because a recomposition is
     * not a user action.
     */
    @Test
    fun callerSwapsTheSelectedTheme_liveCompositionMovesSelectionAndDescriptionWithoutAnyCallback() {
        val recorder = Recorder()
        val selection = mutableStateOf<AppTheme>(PresetTheme.FOREST)
        renderCardReadingState(selectedTheme = { selection.value }, customThemes = { listOf(AURORA) }, recorder = recorder)

        presetChip(PresetTheme.FOREST).assertIsSelected()
        composeRule
            .onNodeWithText(resText(PresetTheme.FOREST.descriptionRes), substring = false)
            .intoView()

        composeRule.runOnIdle { selection.value = AURORA }
        composeRule.waitForIdle()

        chipWithLabel(AURORA.displayName).assertIsSelected()
        presetChip(PresetTheme.FOREST).assertIsNotSelected()
        composeRule.onNodeWithText(AURORA.description, substring = false).intoView()
        composeRule
            .onNodeWithText(resText(PresetTheme.FOREST.descriptionRes), substring = false)
            .assertDoesNotExist()

        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(0, recorder.customThemesRouteCalls)
    }

    /**
     * `themeMode` likewise drives the preview row rather than being sampled once:
     * `ThemeColorPreview(theme, themeMode.resolveDark(isSystemInDarkTheme()))` (`:150`) means a forced mode
     * switch must change the appearance word the card prints even though `isSystemInDarkTheme()` never
     * moved. Both words are named so the claim is the swap, not one rendering of one constant.
     */
    @Test
    fun callerSwitchesThemeMode_liveCompositionSwapsThePreviewAppearanceWithoutAnyCallback() {
        val recorder = Recorder()
        val mode = mutableStateOf(ThemeMode.LIGHT)
        renderCardReadingState(themeMode = { mode.value }, recorder = recorder)

        composeRule.onNodeWithText(resText(R.string.settings_theme_light_mode), substring = false).intoView()
        composeRule.onNodeWithText(resText(R.string.settings_theme_dark_mode), substring = false).assertDoesNotExist()

        composeRule.runOnIdle { mode.value = ThemeMode.DARK }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.settings_theme_dark_mode), substring = false).intoView()
        composeRule.onNodeWithText(resText(R.string.settings_theme_light_mode), substring = false).assertDoesNotExist()
        modeChip(ThemeMode.DARK).assertIsSelected()

        assertEquals(emptyList<ThemeMode>(), recorder.themeModeChanges)
        assertEquals(emptyList<AppTheme>(), recorder.themeChanges)
    }

    // ========== ThemeColorPreview on its own ==========

    /**
     * The preview composable's only published behavior is its label and the appearance word chosen from
     * `isDark` (`ThemeSelectionCard.kt:196`), so both flags are rendered in one composition and each word
     * counted once: rendering the pair side by side is what makes the assertion about the flag rather than
     * about Robolectric's system appearance, which the card's own `isSystemInDarkTheme()` fallback would
     * otherwise fold into the result.
     *
     * The three swatches themselves are semantics-less `Box`es — their colors are paint-only and outside
     * what a Robolectric semantics test can see; the layer-A goldens pin the same label line byte-for-byte.
     */
    @Test
    fun colorPreview_isDarkFlagSelectsTheAppearanceWordItNames() {
        composeRule.setContent {
            ColumbaTheme {
                Column {
                    ThemeColorPreview(theme = PresetTheme.VIBRANT, isDark = true)
                    ThemeColorPreview(theme = PresetTheme.VIBRANT, isDark = false)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_preview_label), substring = false)
            .assertCountEquals(2)
        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_dark_mode), substring = false)
            .assertCountEquals(1)
        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_light_mode), substring = false)
            .assertCountEquals(1)
    }

    /**
     * A custom theme's preview row is the same seam as a preset's — its label and appearance word — with
     * its own color scheme behind the swatches (`AppTheme.kt:165-169`). The words are the observable part,
     * and they must not depend on which theme is handed in.
     */
    @Test
    fun colorPreview_customThemeRendersTheSameLabelsAsAPreset() {
        composeRule.setContent {
            ColumbaTheme {
                Column {
                    ThemeColorPreview(theme = AURORA, isDark = false)
                    ThemeColorPreview(theme = PresetTheme.VIBRANT, isDark = false)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_preview_label), substring = false)
            .assertCountEquals(2)
        composeRule
            .onAllNodesWithText(resText(R.string.settings_theme_light_mode), substring = false)
            .assertCountEquals(2)
        composeRule.onAllNodesWithText(resText(R.string.settings_theme_dark_mode), substring = false).assertCountEquals(0)
    }

    // ========== Rig ==========

    /**
     * The card inside the scrolling column `SettingsScreen` hosts its cards in (`SettingsScreen.kt:325-332`:
     * scroll modifier outermost, the 16 dp padding inside it), so the card gets the width the user gets and
     * no affordance is measured in a frame the app never gives it.
     */
    private fun renderCard(
        isExpanded: Boolean,
        selectedTheme: AppTheme = PresetTheme.VIBRANT,
        customThemes: List<AppTheme> = emptyList(),
        themeMode: ThemeMode = ThemeMode.SYSTEM,
        recorder: Recorder = Recorder(),
        withRouteCallback: Boolean = true,
    ) {
        renderCardReadingState(
            isExpanded = { isExpanded },
            selectedTheme = { selectedTheme },
            customThemes = { customThemes },
            themeMode = { themeMode },
            recorder = recorder,
            withRouteCallback = withRouteCallback,
        )
    }

    /**
     * Same rig with every parameter handed in lazily, so a test can pass a snapshot state holder instead of
     * a constant and drive a recomposition through the live composition — the one transition the
     * state-per-test renders above cannot express.
     */
    private fun renderCardReadingState(
        isExpanded: () -> Boolean = { true },
        selectedTheme: () -> AppTheme = { PresetTheme.VIBRANT },
        customThemes: () -> List<AppTheme> = { emptyList() },
        themeMode: () -> ThemeMode = { ThemeMode.SYSTEM },
        recorder: Recorder = Recorder(),
        withRouteCallback: Boolean = true,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    if (withRouteCallback) {
                        ThemeSelectionCard(
                            isExpanded = isExpanded(),
                            onExpandedChange = { recorder.expansionRequests += it },
                            selectedTheme = selectedTheme(),
                            customThemes = customThemes(),
                            themeMode = themeMode(),
                            onThemeChange = { recorder.themeChanges += it },
                            onThemeModeChange = { recorder.themeModeChanges += it },
                            onNavigateToCustomThemes = { recorder.customThemesRouteCalls++ },
                        )
                    } else {
                        // No route argument at all, so the production default
                        // (`onNavigateToCustomThemes: () -> Unit = {}`, `ThemeSelectionCard.kt:49`) is the code
                        // under test: a rig that stood in for it with a harness no-op would keep passing if
                        // that default were removed or made to throw.
                        ThemeSelectionCard(
                            isExpanded = isExpanded(),
                            onExpandedChange = { recorder.expansionRequests += it },
                            selectedTheme = selectedTheme(),
                            customThemes = customThemes(),
                            themeMode = themeMode(),
                            onThemeChange = { recorder.themeChanges += it },
                            onThemeModeChange = { recorder.themeModeChanges += it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * A chip: `FilterChip` puts its `selectable` state on the same node its `onClick` drives, so matching
     * the click action together with the label taps the chip rather than the text inside it.
     */
    private fun chipWithLabel(label: String): SemanticsNodeInteraction = composeRule.onNode(hasClickAction() and hasText(label, substring = false))

    private fun presetChip(theme: PresetTheme): SemanticsNodeInteraction = chipWithLabel(resText(theme.displayNameRes))

    private fun modeChip(mode: ThemeMode): SemanticsNodeInteraction = chipWithLabel(resText(modeLabelRes(mode)))

    private fun modeLabelRes(mode: ThemeMode): Int =
        when (mode) {
            ThemeMode.SYSTEM -> R.string.theme_mode_system
            ThemeMode.LIGHT -> R.string.theme_mode_light
            ThemeMode.DARK -> R.string.theme_mode_dark
        }

    /**
     * The header's route affordance. Qualified with `hasClickAction()` because the card renders the same
     * words twice when custom themes exist — once in the section heading (`ThemeSelectionCard.kt:119`) and
     * once in this button — and the heading is not clickable.
     */
    private fun routeButton(): SemanticsNodeInteraction = chipWithLabel(resText(R.string.settings_theme_custom_themes_button))

    /** The header's icon-plus-title half, which `CollapsibleSettingsCard.kt:85-91` makes clickable. */
    private fun titleRow(): SemanticsNodeInteraction = chipWithLabel(resText(R.string.settings_theme_title))

    /** Every chip currently reporting `Selected = true`, across both theme rows and the mode row. */
    private fun selectedChips() = composeRule.onAllNodes(SELECTED_TRUE)

    /**
     * Scroll this node into the rig's viewport and require it painted. `SettingsScreen` hosts the card in a
     * scrolling column and the harness viewport is a phone screen, so the custom-theme row and the
     * description and preview lines below the eight built-in chips start out below the fold — an injected tap
     * there is a no-op (finding `robolectric-verticalscroll-scroll-execution.md`), so lower rows are scrolled
     * in first exactly as the Settings screen's user scrolls them (the idiom issue 124's layer-B tests use).
     */
    private fun SemanticsNodeInteraction.intoView(): SemanticsNodeInteraction {
        performScrollTo()
        composeRule.waitForIdle()
        return assertIsDisplayed()
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** The semantics property `FilterChip` sets on the selected option. */
        private val SELECTED_TRUE: SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

        /**
         * Two user-created themes with ids and text that appear nowhere in the app's resources, so a chip
         * this file locates by name cannot silently be matching a built-in theme's label.
         */
        private val AURORA =
            CustomTheme(
                id = 41L,
                displayName = "Aurora Borealis",
                description = "Hand-picked green and violet from a night sky",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )

        private val SLATE =
            CustomTheme(
                id = 42L,
                displayName = "Slate Grey",
                description = "Flat grey tones for e-ink displays",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )
    }
}
