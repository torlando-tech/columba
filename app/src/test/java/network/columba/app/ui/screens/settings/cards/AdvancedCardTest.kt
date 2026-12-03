package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [AdvancedCard], the power-user card of the Settings screen.
 * Robolectric over the real production composable, faked only where the card has a seam: recording
 * lambdas for its callbacks, and a republished `LocalCapabilities` for the two capability gates it reads.
 *
 * Covered: the expand/collapse callback handed to `CollapsibleSettingsCard`, the five switches (Transport
 * Node, Share Instance, Filter Announces, Threads, Start on boot) each firing with the value the user
 * turned it to, the `Filter Options` navigation callback, the pending-restart row with its inline Restart
 * button — including that the button is inert while a restart is in flight — and the guarded paths: the
 * two sections `LocalCapabilities` gates out, and the `Filter Options` button that disappears when the
 * filter master toggle is off.
 *
 * Tests that reach the lower half of the card render it inside [InSettingsBand] — the scrolling column
 * `SettingsScreen` hosts its cards in (`SettingsScreen.kt:328-330`) — and call `performScrollTo()` first:
 * `performClick()` on a node outside the host window does not reach its action and silently no-ops
 * (finding `robolectric-verticalscroll-scroll-execution.md`), and the Robolectric window is a few hundred
 * dp tall against a card that runs past 1000.
 *
 * Crash reporting is not exercised: `BuildConfig.CRASH_REPORTING_AVAILABLE` is false in the flavour these
 * tests run in, so that switch is not composed at all; its absence is pinned by the layer-A goldens.
 *
 * Four of the five switches carry a `testTag`, which is the locator used here and in the goldens. The
 * Share Instance switch carries none, so it is found as the only untagged switch — asserted to be exactly
 * one, so the locator cannot quietly become "whichever switch comes first".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AdvancedCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Header and Content Tests ==========

    @Test
    fun advancedCard_displaysHeader() {
        composeTestRule.setContent {
            AdvancedCard(isExpanded = true, onExpandedChange = {})
        }
        composeTestRule.onNodeWithText("Advanced").assertIsDisplayed()
    }

    // ========== Transport Node Toggle Tests ==========

    @Test
    fun transportNodeToggle_displaysLabel() {
        composeTestRule.setContent {
            AdvancedCard(isExpanded = true, onExpandedChange = {})
        }
        composeTestRule.onNodeWithText("Transport Node").assertIsDisplayed()
    }

    @Test
    fun transportNodeToggle_displaysDescription() {
        composeTestRule.setContent {
            AdvancedCard(isExpanded = true, onExpandedChange = {})
        }
        composeTestRule
            .onNodeWithText(
                "Forward traffic for the mesh network. When disabled, this device will only " +
                    "handle its own traffic and won't relay messages for other peers. " +
                    "It's generally not recommended for mobile devices to be transport nodes. " +
                    "They are less likely to maintain a fixed position in the network, and thus " +
                    "can negatively impact multihop routing. Enabling this will increase data " +
                    "usage and battery drain. However, in a BLE-only mesh, it's required for " +
                    "multi-hop messaging.",
            ).assertIsDisplayed()
    }

    @Test
    fun transportNodeToggle_isOn_whenEnabled() {
        composeTestRule.setContent {
            AdvancedCard(
                isExpanded = true,
                onExpandedChange = {},
                transportNodeEnabled = true,
            )
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").assertIsOn()
    }

    @Test
    fun transportNodeToggle_isOff_whenDisabled() {
        composeTestRule.setContent {
            AdvancedCard(
                isExpanded = true,
                onExpandedChange = {},
                transportNodeEnabled = false,
            )
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").assertIsOff()
    }

    @Test
    fun transportNodeToggle_callsCallback_withFalse_whenTurningOff() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            AdvancedCard(
                isExpanded = true,
                onExpandedChange = {},
                transportNodeEnabled = true,
                onTransportNodeToggle = { receivedValue = it },
            )
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").performClick()
        assertEquals(false, receivedValue)
    }

    @Test
    fun transportNodeToggle_callsCallback_withTrue_whenTurningOn() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            AdvancedCard(
                isExpanded = true,
                onExpandedChange = {},
                transportNodeEnabled = false,
                onTransportNodeToggle = { receivedValue = it },
            )
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").performClick()
        assertEquals(true, receivedValue)
    }

    @Test
    fun transportNodeToggle_callbackCalledOnce() {
        var callCount = 0
        composeTestRule.setContent {
            AdvancedCard(
                isExpanded = true,
                onExpandedChange = {},
                transportNodeEnabled = true,
                onTransportNodeToggle = { callCount++ },
            )
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").performClick()
        assertEquals("Callback should be called exactly once", 1, callCount)
    }

    // ========== Expansion Callback (CollapsibleSettingsCard wiring) ==========

    @Test
    fun expandChevron_callsCallback_withTrue_whenCollapsed() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            AdvancedCard(isExpanded = false, onExpandedChange = { receivedValue = it })
        }
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_expand))
            .performClick()
        assertEquals(true, receivedValue)
    }

    @Test
    fun collapseChevron_callsCallback_withFalse_whenExpanded() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            AdvancedCard(isExpanded = true, onExpandedChange = { receivedValue = it })
        }
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .performClick()
        assertEquals(false, receivedValue)
    }

    @Test
    fun collapsedCard_hidesEverySectionToggle() {
        composeTestRule.setContent {
            AdvancedCard(isExpanded = false, onExpandedChange = {})
        }
        ALL_TOGGLE_TAGS.forEach { tag -> composeTestRule.onNodeWithTag(tag).assertDoesNotExist() }
    }

    // ========== Capability Gates ==========

    @Test
    fun capabilityGatedSections_areAbsentWithoutBackendSupport() {
        // No `LocalCapabilities` provider: the card sees the local's default, `UNKNOWN`.
        composeTestRule.setContent {
            AdvancedCard(isExpanded = true, onExpandedChange = {})
        }
        composeTestRule.onNodeWithTag("transport_node_toggle").assertExists()
        composeTestRule.onNodeWithTag("threads_enabled_toggle").assertExists()
        composeTestRule.onNodeWithTag("auto_start_on_boot_toggle").assertExists()
        composeTestRule.onNodeWithTag("announce_filter_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.settings_advanced_share_title)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.settings_advanced_filter_options)).assertDoesNotExist()
    }

    @Test
    fun shareInstanceSwitch_callsCallback_withTrue_whenTurningOn() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingEnabled = false,
                    onShareInstanceHostingToggle = { receivedValue = it },
                )
            }
        }
        shareInstanceSwitch().performScrollTo().performClick()
        assertEquals(true, receivedValue)
    }

    @Test
    fun shareInstanceSwitch_callsCallback_withFalse_whenTurningOff() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingEnabled = true,
                    onShareInstanceHostingToggle = { receivedValue = it },
                )
            }
        }
        shareInstanceSwitch().performScrollTo().performClick()
        assertEquals(false, receivedValue)
    }

    @Test
    fun announceFilterSwitch_callsCallback_withFalse_whenTurningOff() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    announceFilterEnabled = true,
                    onAnnounceFilterToggle = { receivedValue = it },
                )
            }
        }
        composeTestRule.onNodeWithTag("announce_filter_toggle").performScrollTo().performClick()
        assertEquals(false, receivedValue)
    }

    // ========== Filter Options Navigation (guarded by the master toggle) ==========

    @Test
    fun filterOptionsButton_callsCallbackOnce_whenTapped() {
        var callCount = 0
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    announceFilterEnabled = true,
                    onOpenAnnounceFilter = { callCount++ },
                )
            }
        }
        composeTestRule
            .onNodeWithText(resText(R.string.settings_advanced_filter_options), substring = false)
            .performScrollTo()
            .performClick()
        assertEquals("Filter Options should navigate exactly once", 1, callCount)
    }

    @Test
    fun filterOptionsButton_absent_whenAnnounceFilterDisabled() {
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    announceFilterEnabled = false,
                )
            }
        }
        // The section itself stays (its toggle still reports the state); only the affordance goes.
        composeTestRule.onNodeWithTag("announce_filter_toggle").assertIsOff()
        composeTestRule
            .onNodeWithText(resText(R.string.settings_advanced_filter_options), substring = false)
            .assertDoesNotExist()
    }

    // ========== Pending Restart ==========

    @Test
    fun restartHint_shownWithOneRestartButton_whenShareInstanceChangePending() {
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingEnabled = true,
                    shareInstanceHostingPending = true,
                    announceFilterPending = false,
                )
            }
        }
        composeTestRule
            .onNodeWithText(resText(R.string.settings_advanced_restart_pending), substring = false)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule
            .onAllNodes(hasRestartLabel())
            .assertCountEquals(1)
    }

    @Test
    fun restartButton_callsCallbackOnce_whenTapped() {
        var callCount = 0
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingPending = true,
                    onRestartReticulum = { callCount++ },
                )
            }
        }
        composeTestRule
            .onNode(hasRestartLabel())
            .performScrollTo()
            .performClick()
        assertEquals("Restart should invoke the service restart exactly once", 1, callCount)
    }

    @Test
    fun restartButton_callsCallbackOnce_whenTappedOnTheAnnounceFilterRow() {
        // The card wires a Restart button per pending row — `AdvancedCard.kt:181` for the Share Instance
        // row and `:262` for the announce-filter row — so each wiring is proved on its own button. With
        // only the filter change pending this is the only button the user can press, so a disconnected
        // `:262` cannot hide behind the Share Instance row's test.
        var callCount = 0
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    announceFilterPending = true,
                    onRestartReticulum = { callCount++ },
                )
            }
        }
        composeTestRule
            .onNode(hasRestartLabel())
            .performScrollTo()
            .performClick()
        assertEquals("the filter row's Restart should invoke the service restart once", 1, callCount)
    }

    @Test
    fun restartButton_absent_whenNothingPending() {
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingPending = false,
                    announceFilterPending = false,
                )
            }
        }
        composeTestRule.onAllNodes(hasRestartLabel()).assertCountEquals(0)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_advanced_restart_pending), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun restartButton_isDisabledWhileRestarting() {
        // The state's indeterminate `CircularProgressIndicator` never idles, so the clock stays parked
        // and frames are pumped by hand (plan §2.1 note 5).
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    shareInstanceHostingPending = true,
                    isRestarting = true,
                )
            }
        }
        repeat(SETTLING_FRAMES) { composeTestRule.mainClock.advanceTimeByFrame() }
        composeTestRule
            .onNodeWithText(resText(R.string.settings_advanced_restarting), substring = false)
            .performScrollTo()
            .assertIsNotEnabled()
        // The tappable "Restart" label is gone, replaced by the in-flight one. What is deliberately NOT
        // asserted is that a tap is ignored: `SemanticsActions.OnClick` runs a Material button's handler
        // even while it is disabled (measured — the callback fired), and injected touch input does not
        // reach content this far below the host window's fold, so no honest click is available here.
        composeTestRule.onAllNodes(hasRestartLabel()).assertCountEquals(0)
    }

    // ========== Threads And Auto-Start Toggles ==========

    @Test
    fun threadsSwitch_callsCallback_withTrue_whenTurningOn() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    threadsEnabled = false,
                    onThreadsToggle = { receivedValue = it },
                )
            }
        }
        composeTestRule.onNodeWithTag("threads_enabled_toggle").performScrollTo().performClick()
        assertEquals(true, receivedValue)
    }

    @Test
    fun autoStartSwitch_callsCallback_withFalse_whenTurningOff() {
        var receivedValue: Boolean? = null
        composeTestRule.setContent {
            InSettingsBand {
                AdvancedCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    autoStartOnBoot = true,
                    onAutoStartOnBootChange = { receivedValue = it },
                )
            }
        }
        composeTestRule.onNodeWithTag("auto_start_on_boot_toggle").performScrollTo().performClick()
        assertEquals(false, receivedValue)
    }

    // ========== Rig ==========

    /**
     * The card as the Settings screen hosts it — inside the screen's single scrolling column, with both
     * capability gates open — so the tests above can reach the rows below the fold of the Robolectric
     * window. See the class KDoc for why that is not optional.
     */
    @Composable
    private fun InSettingsBand(content: @Composable () -> Unit) {
        ColumbaTheme {
            CompositionLocalProvider(LocalCapabilities provides CAPABLE_BACKEND) {
                // `SettingsScreen.kt:329-331`: the scrolling column is the outer modifier and the 16 dp
                // padding sits inside it, so the card is given the width the user gets.
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    content()
                }
            }
        }
    }

    /**
     * The Share Instance switch, which the card gives no `testTag` (`AdvancedCard.kt:157-160`). Found as
     * the only switch whose semantics carry no tag, and asserted to be the only one: a locator that would
     * also match one of the four tagged switches would let these tests pass on the wrong control.
     */
    private fun shareInstanceSwitch(): SemanticsNodeInteraction {
        val switches = composeTestRule.onAllNodes(isToggleable())
        val total = switches.fetchSemanticsNodes().size
        val untagged =
            (0 until total).filter { index ->
                val config = switches[index].fetchSemanticsNode("switch $index").config
                config.getOrNull(SemanticsProperties.Role) == Role.Switch &&
                    !config.contains(SemanticsProperties.TestTag)
            }
        assertEquals(
            "expected the card's $total switches to leave exactly one untagged (the Share Instance " +
                "switch), found $untagged of $total",
            1,
            untagged.size,
        )
        return switches[untagged.first()]
    }

    /** The inline Restart button: a clickable node whose whole label is the restart string. */
    private fun hasRestartLabel(): SemanticsMatcher = hasClickAction() and hasText(resText(R.string.settings_advanced_restart), substring = false)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** A backend that supports both gated sections, so the card renders its complete body. */
        private val CAPABLE_BACKEND: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(
                        shareInstanceHosting = true,
                        announceIngressFilter = true,
                    ),
            )

        /** Every switch locator, for the collapsed-state assertion. */
        private val ALL_TOGGLE_TAGS =
            listOf(
                "transport_node_toggle",
                "announce_filter_toggle",
                "threads_enabled_toggle",
                "auto_start_on_boot_toggle",
            )

        /** Enough frames to finish the expand animation with the clock parked. */
        private const val SETTLING_FRAMES = 30
    }
}
