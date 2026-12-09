package network.columba.app.ui.theme

import android.app.Application
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.material3.Typography as M3Typography

/**
 * Layer B (contract) for [ColumbaTheme], the wrapper every screen in the app is mounted in
 * (`ui/theme/Theme.kt:16`), so this is the harness file whose subject is not a widget (issue 175,
 * `plan-harness.md` §1). The wrapper owns four things, and each is pinned from inside the composition
 * rather than by calling the palette helpers beside it:
 *
 * - the light and dark variants of a preset really are different palettes, and each role holds the color
 *   the app defines for it — a hard-coded `darkTheme`, or a role dropped from a scheme builder, changes
 *   what every screen in the app paints;
 * - the *selected* preset drives the whole palette: Ocean has to move primary, tertiary, outline and
 *   surface variant together, so a switch that leaves a Vibrant role behind cannot pass;
 * - a user-created [CustomTheme] reaches the composition through the same `getColorScheme` route as a
 *   preset, which is what makes the theme editor worth having at all;
 * - the wrapped content composes, and the app's own type scale — not a fresh Material 3 default — is the
 *   one installed.
 *
 * The appearance is driven through state and one composition (the `SignalStrengthIndicatorTest` idiom)
 * rather than by mounting twice, because a test that mounts twice proves nothing about re-theming: that
 * is the path a settings-screen theme switch actually takes.
 *
 * `PresetTheme.DYNAMIC` is the one branch that cannot be characterized end to end: it extracts wallpaper
 * colors on the device. What is pinned instead is its gate — below Android 12 the preset must fall back
 * to the static Vibrant palette (`Theme.kt:22-29`), which is the part of that branch that is app logic
 * rather than platform output.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ColumbaThemeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val isDark = mutableStateOf(false)
    private val theme = mutableStateOf<AppTheme>(PresetTheme.VIBRANT)

    /** What the composition actually saw. Null until the wrapped content has run. */
    private var installedScheme: ColorScheme? = null
    private var installedTypography: M3Typography? = null

    @Before
    fun mountThemedContent() {
        composeRule.setContent {
            ColumbaTheme(darkTheme = isDark.value, selectedTheme = theme.value) {
                installedScheme = MaterialTheme.colorScheme
                installedTypography = MaterialTheme.typography
                Text(
                    text = PROBE_LABEL,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun lightModeInstallsTheSelectedPresetsLightRoles() {
        applyAppearance(darkTheme = false, theme = PresetTheme.VIBRANT)

        val scheme = requireNotNull(installedScheme) { "the wrapped content never composed" }
        assertRole("primary", VIBRANT_LIGHT_PRIMARY, scheme.primary)
        assertRole("tertiary", VIBRANT_LIGHT_TERTIARY, scheme.tertiary)
        assertRole("outline", VIBRANT_LIGHT_OUTLINE, scheme.outline)
        assertRole("surfaceVariant", VIBRANT_LIGHT_SURFACE_VARIANT, scheme.surfaceVariant)
    }

    @Test
    fun darkModeInstallsTheSamePresetsDarkRoles() {
        applyAppearance(darkTheme = true, theme = PresetTheme.VIBRANT)

        val scheme = requireNotNull(installedScheme) { "the wrapped content never composed" }
        assertRole("primary", VIBRANT_DARK_PRIMARY, scheme.primary)
        assertRole("tertiary", VIBRANT_DARK_TERTIARY, scheme.tertiary)
        assertRole("outline", VIBRANT_DARK_OUTLINE, scheme.outline)
        assertRole("surfaceVariant", VIBRANT_DARK_SURFACE_VARIANT, scheme.surfaceVariant)

        assertNotEquals(
            "a hard-coded `darkTheme = false` inside the wrapper would keep every role readable but wrong",
            VIBRANT_LIGHT_PRIMARY.hex(),
            scheme.primary.hex(),
        )
    }

    @Test
    fun choosingAnotherPresetReplacesEveryPinnedRole() {
        applyAppearance(darkTheme = false, theme = PresetTheme.OCEAN)

        val ocean = requireNotNull(installedScheme) { "the wrapped content never composed" }
        assertRole("primary", OCEAN_LIGHT_PRIMARY, ocean.primary)
        assertRole("tertiary", OCEAN_LIGHT_TERTIARY, ocean.tertiary)
        assertRole("outline", OCEAN_LIGHT_OUTLINE, ocean.outline)
        assertRole("surfaceVariant", OCEAN_LIGHT_SURFACE_VARIANT, ocean.surfaceVariant)

        val leftovers =
            listOf(
                "primary" to ocean.primary,
                "tertiary" to ocean.tertiary,
                "outline" to ocean.outline,
                "surfaceVariant" to ocean.surfaceVariant,
            ).filter { (_, actual) -> actual == VIBRANT_LIGHT_PRIMARY || actual == VIBRANT_LIGHT_TERTIARY }
        assertEquals(
            "an Ocean theme must not keep a Vibrant role: ${leftovers.map { it.first }}",
            emptyList<Pair<String, Color>>(),
            leftovers,
        )
    }

    @Test
    fun aUserCreatedThemeReachesTheCompositionInBothModes() {
        applyAppearance(darkTheme = false, theme = HARNESS_CUSTOM_THEME)

        val light = requireNotNull(installedScheme) { "the wrapped content never composed" }
        assertRole("primary", CUSTOM_PRIMARY, light.primary)
        assertRole("outline", CUSTOM_OUTLINE, light.outline)

        applyAppearance(darkTheme = true, theme = HARNESS_CUSTOM_THEME)

        val dark = requireNotNull(installedScheme) { "the wrapped content never re-composed" }
        assertRole("primary", CUSTOM_DARK_PRIMARY, dark.primary)
        assertRole("outline", CUSTOM_DARK_OUTLINE, dark.outline)
    }

    @Test
    fun theThemeInstallsTheAppsOwnTypeScale() {
        applyAppearance(darkTheme = false, theme = PresetTheme.VIBRANT)

        val typography = requireNotNull(installedTypography) { "the wrapped content never composed" }
        assertSame("the app's own scale, not a fresh Material 3 default", Typography, typography)
        assertEquals(16.sp, typography.bodyLarge.fontSize)
        assertEquals(24.sp, typography.bodyLarge.lineHeight)
        assertEquals(0.5.sp, typography.bodyLarge.letterSpacing)
        assertEquals(22.sp, typography.titleLarge.fontSize)
        assertEquals(FontWeight.Medium, typography.labelSmall.fontWeight)
    }

    @Test
    fun theWrappedContentComposesInsideTheInstalledTheme() {
        applyAppearance(darkTheme = false, theme = PresetTheme.VIBRANT)

        composeRule.onNodeWithText(PROBE_LABEL, substring = false).assertIsDisplayed()
        // The palette the content resolved is the app's, not Material 3's default: proof that the
        // content sits inside `MaterialTheme(...)` rather than beside it.
        assertRole("primary", VIBRANT_LIGHT_PRIMARY, requireNotNull(installedScheme).primary)
    }

    @Config(sdk = [30])
    @Test
    fun dynamicPresetFallsBackToTheStaticPaletteBelowAndroidTwelve() {
        applyAppearance(darkTheme = false, theme = PresetTheme.DYNAMIC)

        val scheme = requireNotNull(installedScheme) { "the wrapped content never composed" }
        assertRole("primary", VIBRANT_LIGHT_PRIMARY, scheme.primary)
        assertRole("outline", VIBRANT_LIGHT_OUTLINE, scheme.outline)
    }

    @Test
    fun dynamicPresetStopsHandingBackTheStaticPaletteOnAndroidTwelveAndNewer() {
        applyAppearance(darkTheme = false, theme = PresetTheme.DYNAMIC)

        val scheme = requireNotNull(installedScheme) { "the wrapped content never composed" }
        // The observable trace of the wallpaper branch is `Theme.kt:26-28` copying `outline` over
        // `outlineVariant` (the extracted variant is too faint for OutlinedButton borders). The static
        // fallback never makes those two roles equal, so matching roles plus a not-Vibrant outline
        // prove the dynamic branch ran at this API level.
        assertRole("outlineVariant mirrors outline", scheme.outline, scheme.outlineVariant)
        assertNotEquals(
            "API 31+ must extract a palette, not reuse Vibrant",
            VIBRANT_LIGHT_OUTLINE.hex(),
            scheme.outline.hex(),
        )
    }

    private fun applyAppearance(
        darkTheme: Boolean,
        theme: AppTheme,
    ) {
        composeRule.runOnIdle {
            isDark.value = darkTheme
            this.theme.value = theme
        }
        composeRule.waitForIdle()
    }

    private fun assertRole(
        role: String,
        expected: Color,
        actual: Color,
    ) {
        assertEquals("$role role of the installed scheme", expected.toArgb().hex(), actual.toArgb().hex())
    }

    private fun Color.hex(): String = toArgb().hex()

    private fun Int.hex(): String = "0x%08X".format(this)

    private companion object {
        const val PROBE_LABEL = "columba-theme-probe"

        // Vibrant, as `theme/Color.kt` defines it: `Purple40`/`Pink40` plus the two outline roles.
        val VIBRANT_LIGHT_PRIMARY = Color(0xFFB844C8)
        val VIBRANT_LIGHT_TERTIARY = Color(0xFFE85577)
        val VIBRANT_LIGHT_OUTLINE = Color(0xFF5C5660)
        val VIBRANT_LIGHT_SURFACE_VARIANT = Color(0xFFE7E0EC)
        val VIBRANT_DARK_PRIMARY = Color(0xFFE8B4F0)
        val VIBRANT_DARK_TERTIARY = Color(0xFFFFB3C6)
        val VIBRANT_DARK_OUTLINE = Color(0xFFADA6B0)
        val VIBRANT_DARK_SURFACE_VARIANT = Color(0xFF4A454F)

        // Ocean, same roles, so the preset switch is measured rather than asserted by identity.
        val OCEAN_LIGHT_PRIMARY = Color(0xFF0277BD)
        val OCEAN_LIGHT_TERTIARY = Color(0xFF0097A7)
        val OCEAN_LIGHT_OUTLINE = Color(0xFF4A5458)
        val OCEAN_LIGHT_SURFACE_VARIANT = Color(0xFFDCE3E9)

        // A palette this test owns, so the custom-theme route pins values no production preset could
        // coincidentally supply.
        val CUSTOM_PRIMARY = Color(0xFF123456)
        val CUSTOM_OUTLINE = Color(0xFF654321)
        val CUSTOM_DARK_PRIMARY = Color(0xFF9ABC01)
        val CUSTOM_DARK_OUTLINE = Color(0xFF10EF23)

        val HARNESS_CUSTOM_THEME =
            CustomTheme(
                id = 175_001L,
                displayName = "Harness custom",
                description = "Test-owned palette",
                lightColorScheme =
                    lightColorScheme(
                        primary = CUSTOM_PRIMARY,
                        outline = CUSTOM_OUTLINE,
                    ),
                darkColorScheme =
                    darkColorScheme(
                        primary = CUSTOM_DARK_PRIMARY,
                        outline = CUSTOM_DARK_OUTLINE,
                    ),
            )
    }
}
