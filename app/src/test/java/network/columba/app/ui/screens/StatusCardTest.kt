package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [StatusCard] (issue 174, `plan-harness.md` §1).
 *
 * The card has no callbacks — it is the Reticulum-health readout at the top of the identity screen —
 * so the contract here is state in → UI out, and the states are the ones `IdentityScreen` actually
 * hands it: loading, connected, disconnected, reconnecting, and errored. What was never pinned is
 * the withholding: while the status is still loading, the stale `initialized`/`networkStatus` values
 * must be hidden rather than flashed, because a card that shows "Yes / ONLINE" one second before the
 * real answer is worse than one that shows "Loading..." — the user cannot tell which of the two they
 * are reading. `CONNECTING` is matched exactly against the service's own token, which is why
 * `aStatusThatOnlyLooksLikeConnecting…` is part of the contract: the reconnect hint is the signal
 * that the card is waiting for the service, and it must not light up for a merely similar word.
 *
 * The card's container colour and icon (tertiary/primary/error palettes, Refresh/CheckCircle/Warning)
 * are paint only, so the same distinctions are pinned through the hint row and the error line.
 *
 * Loading and reconnecting both mount an indeterminate `CircularProgressIndicator`, which never lets the
 * frame clock settle, so those two states are pumped by hand instead of with `waitForIdle()`
 * (plan §2.1 item 5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StatusCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun aConnectedCard_answersBothRowsWithTheLiveServiceValues() {
        mount(initialized = true, networkStatus = ONLINE)

        assertEquals(1, countText(resText(R.string.identity_yes)))
        assertEquals(1, countText(ONLINE))
        assertEquals(
            "a healthy card must not hint at loading, reconnecting, or an error",
            0,
            countText(resText(R.string.identity_loading)) +
                countText(resText(R.string.identity_reconnecting_service)) +
                countTextStartingWith(errorLinePrefix()),
        )
    }

    @Test
    fun whileTheStatusIsLoading_theStaleServiceValuesAreWithheldOnBothRows() {
        mount(initialized = true, networkStatus = ONLINE, isLoading = true)

        assertEquals(
            "both rows answer Loading... while the fetch is in flight",
            2,
            countText(resText(R.string.identity_loading)),
        )
        assertEquals(
            "the previous \"Yes\" reading must not flash while the fetch is in flight",
            0,
            countText(resText(R.string.identity_yes)),
        )
        assertEquals(
            "the previous network status must not flash either",
            0,
            countText(ONLINE),
        )
        assertEquals(1, countText(resText(R.string.identity_fetching_service_status)))
    }

    @Test
    fun aConnectingService_showsTheReconnectHintWithTheTokenItWasGiven() {
        mount(initialized = true, networkStatus = CONNECTING)

        assertEquals(1, countText(resText(R.string.identity_reconnecting_service)))
        assertEquals(1, countText(CONNECTING))
        assertEquals(
            "the fetching-status hint belongs to the loading path, not to a reconnect in progress",
            0,
            countText(resText(R.string.identity_fetching_service_status)),
        )
    }

    @Test
    fun aStatusThatOnlyLooksLikeConnecting_doesNotClaimTheServiceIsReconnecting() {
        mount(initialized = true, networkStatus = "connecting")

        assertEquals(
            "production compares the service token exactly; a look-alike status must not light up " +
                "the reconnect hint, which is the user's only signal that the card is waiting",
            0,
            countText(resText(R.string.identity_reconnecting_service)),
        )
    }

    @Test
    fun anEmptyNetworkStatusFallsBackToTheGenericUnknownWord() {
        mount(initialized = true, networkStatus = "")

        assertEquals(1, countText(resText(R.string.debug_network_status_unknown)))
        assertEquals(0, countText(resText(R.string.identity_reconnecting_service)))
    }

    @Test
    fun anUninitialisedService_answersNoAndLeavesTheErrorLineOutOfTheCard() {
        mount(initialized = false, networkStatus = OFFLINE)

        assertEquals(1, countText(resText(R.string.identity_no)))
        assertEquals(0, countText(resText(R.string.identity_yes)))
        assertEquals(0, countTextStartingWith(errorLinePrefix()))
    }

    @Test
    fun anErrorPrintsItsPrefixedMessageAndLeavesTheInitializedAnswerItDoesNotGate() {
        mount(initialized = true, networkStatus = OFFLINE, error = UiMessage.Text(R.string.flasher_no_usb_devices))

        assertEquals(
            1,
            countText(resText(R.string.error_prefix, resText(R.string.flasher_no_usb_devices))),
        )
        assertEquals(1, countTextStartingWith(errorLinePrefix()))
        assertEquals(
            "the card turns to the error palette and prints the message, but its Initialized row " +
                "is not gated on the error — an extraction that gated it would change what the " +
                "screen reports for a service that answered and then failed",
            1,
            countText(resText(R.string.identity_yes)),
        )
    }

    @Test
    fun loadingAndConnectingAtOnce_showsTheFetchingHintAndNotTheReconnectOne() {
        mount(initialized = false, networkStatus = CONNECTING, isLoading = true)

        assertEquals(1, countText(resText(R.string.identity_fetching_service_status)))
        assertEquals(
            "the loading branch wins over the connecting branch, so the user is told the app is " +
                "asking the service rather than that the service is coming back",
            0,
            countText(resText(R.string.identity_reconnecting_service)),
        )
    }

    private fun mount(
        initialized: Boolean,
        networkStatus: String,
        isLoading: Boolean = false,
        error: UiMessage? = null,
    ) {
        // Loading and reconnecting both mount an indeterminate CircularProgressIndicator, which never lets
        // the frame clock settle (plan §2.1 item 5), so those states skip waitForIdle entirely.
        val animating = isLoading || networkStatus == CONNECTING
        if (animating) composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                StatusCard(
                    isLoading = isLoading,
                    initialized = initialized,
                    networkStatus = networkStatus,
                    error = error,
                )
            }
        }
        if (animating) repeat(3) { composeRule.mainClock.advanceTimeByFrame() } else composeRule.waitForIdle()
    }

    /** The `error_prefix` wrapper with its slot emptied, i.e. the leading `Error: ` of the line. */
    private fun errorLinePrefix(): String = resText(R.string.error_prefix, "")

    private fun countTextStartingWith(prefix: String): Int =
        composeRule
            .onAllNodes(
                SemanticsMatcher("Text starts with \"$prefix\"") { node ->
                    node.config.contains(SemanticsProperties.Text) &&
                        node.config[SemanticsProperties.Text].any { it.text.startsWith(prefix) }
                },
            ).fetchSemanticsNodes().size

    private fun countText(value: String): Int = composeRule.onAllNodesWithText(value).fetchSemanticsNodes().size

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        const val ONLINE = "ONLINE"
        const val OFFLINE = "OFFLINE"
        const val CONNECTING = "CONNECTING"
    }
}
