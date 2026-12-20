package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShareColumbaCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun `displays card title`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Share Columba").assertIsDisplayed()
    }

    @Test
    fun `displays description when expanded`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText("Share the Columba app with someone nearby.", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun `displays share button when expanded`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Share Columba APK").assertIsDisplayed()
    }

    @Test
    fun `hides content when collapsed`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = false,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Share Columba APK").assertDoesNotExist()
    }

    @Test
    fun `share button triggers navigation callback`() {
        var navigated = false
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onNavigateToApkSharing = { navigated = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Share Columba APK").performClick()
        assertTrue(navigated)
    }

    @Test
    fun `expand change callback is invoked`() {
        var expandedValue: Boolean? = null
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = false,
                    onExpandedChange = { expandedValue = it },
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Share Columba").performClick()
        assertEquals(true, expandedValue)
    }

    /**
     * `displays description when expanded` matches a substring of the first sentence, so a card that rendered
     * only part of the copy would still pass it. The seam's contract is that the paragraph shown is the whole
     * resource string, matched as one node's exact text (and read from the resources rather than restated
     * here, so the assertion cannot go stale alongside the copy).
     */
    @Test
    fun `expanded card shows the entire description text`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_share_columba_description), substring = false)
            .assertExists()
    }

    /**
     * `hides content when collapsed` proves the action is gone; the description is the body's other row, and
     * the one that would survive an extraction that replaced `AnimatedVisibility`
     * (`CollapsibleSettingsCard.kt:136-145`) with an alpha or zero-height animation, because those keep the
     * node in the semantics tree.
     */
    @Test
    fun `collapsed card does not compose its description`() {
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = false,
                    onExpandedChange = {},
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_share_columba_description), substring = false)
            .assertDoesNotExist()
    }

    /**
     * The chevron is this card's second touch surface — the header row's `clickable` and the chevron's
     * `IconButton` are separate controls (`CollapsibleSettingsCard.kt:91` and `:115`), and no existing test
     * had invoked the latter. Recorded as a list so a card that fired twice, or reported its own state
     * instead of the inverted one, fails as loudly as one that never reported: `SettingsScreen` persists
     * expansion in `state.cardExpansionStates` (`SettingsScreen.kt:618`), so a wrong argument leaves the page
     * out of sync rather than looking broken.
     */
    @Test
    fun `tapping the collapse chevron requests the collapsed state`() {
        val expansions = mutableListOf<Boolean>()
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = { expansions += it },
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)).performClick()

        assertEquals(listOf(false), expansions)
    }

    /** The other direction of the same contract, through the same chevron. */
    @Test
    fun `tapping the expand chevron requests the expanded state`() {
        val expansions = mutableListOf<Boolean>()
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = false,
                    onExpandedChange = { expansions += it },
                    onNavigateToApkSharing = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.collapsible_card_expand)).performClick()

        assertEquals(listOf(true), expansions)
    }

    /**
     * The action belongs to the card body, not to the header's clickable region
     * (`CollapsibleSettingsCard.kt:85-104` versus `ShareColumbaCard.kt:38-49`): tapping "Share Columba APK"
     * navigates and nothing else. An extraction that moved the button inside the clickable header — or made
     * the card one tap target — would still navigate, and would silently start collapsing the card every time
     * somebody shares the APK.
     */
    @Test
    fun `tapping the share action navigates without touching expansion`() {
        val expansions = mutableListOf<Boolean>()
        var navigations = 0
        composeTestRule.setContent {
            ColumbaTheme {
                ShareColumbaCard(
                    isExpanded = true,
                    onExpandedChange = { expansions += it },
                    onNavigateToApkSharing = { navigations++ },
                )
            }
        }

        composeTestRule.onNodeWithText(resText(R.string.settings_share_columba_apk)).performClick()

        assertEquals(1, navigations)
        assertTrue("tapping the body action must leave expansion alone, got $expansions", expansions.isEmpty())
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)
}
