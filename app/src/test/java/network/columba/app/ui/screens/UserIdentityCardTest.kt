package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [UserIdentityCard] (issue 174, `plan-harness.md` §1).
 *
 * The card is the identity screen's door to the QR sheet: one click, and two hash-shaped rows. Neither
 * the click nor the destination row was pinned. The row is the interesting part, because the card is
 * where a 32-byte hex destination becomes readable text — `formatHashForDisplay` keeps the first and
 * last eight characters and elides the middle — and because the row is conditional: a destination the
 * service has not published yet must leave the row out, since an empty "Destination:" line reads as a
 * broken identity rather than an unpublished one.
 *
 * `identityHash` is a declared parameter the production body never reads (the card shows the
 * destination, which is what a counterparty actually dials). That is pinned as behaviour, not fixed:
 * the harness records what the card does, and the dead parameter is reported in
 * `findings/user-identity-card-identity-hash-parameter-is-unused.md` for the extraction team.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UserIdentityCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val opens = mutableListOf<String>()

    @Test
    fun tappingTheCard_opensTheIdentityDetailsOnce() {
        mount(destinationHash = DESTINATION_HEX)

        val clickable = composeRule.onAllNodes(hasClickAction())
        assertEquals(
            "the card is the click target — its text rows must not each become separately tappable",
            1,
            clickable.fetchSemanticsNodes().size,
        )

        clickable[0].performClick()

        assertEquals(listOf(OPENED), opens)
    }

    @Test
    fun aPublishedDestination_printsTheGroupedHashRatherThanTheRawHex() {
        mount(destinationHash = DESTINATION_HEX)

        assertEquals(
            "the card is where a 32-byte destination becomes readable: first eight, elision, last eight",
            1,
            countText("00112233...ccddeeff"),
        )
        assertEquals(
            "the unformatted 64-character hex must not reach the screen as well",
            0,
            countTextContaining(DESTINATION_HEX),
        )
        assertEquals(1, countText(resText(R.string.identity_destination)))
    }

    @Test
    fun anUnpublishedDestination_leavesOutTheRowRatherThanPrintingItEmpty() {
        mount(destinationHash = null)

        assertEquals(
            "an unpublished destination must not print a blank Destination row, which reads as a " +
                "broken identity rather than an unprovisioned one",
            0,
            countText(resText(R.string.identity_destination)),
        )
        assertEquals("the rest of the card still renders", 1, countText(DISPLAY_NAME))
        assertEquals(1, countText(resText(R.string.identity_qr_title)))
    }

    @Test
    fun theIdentityHashParameterNeverReachesTheRendering() {
        mount(destinationHash = DESTINATION_HEX)

        assertEquals(
            "the card shows the destination it dials, not the raw identity hash — the parameter is " +
                "in the signature but unread, and an extraction that starts rendering it would " +
                "change what the screen exposes",
            0,
            countTextContaining("ffff"),
        )
    }

    @Test
    fun theCardCarriesItsTitleQrAffordanceAndTapHint() {
        mount(destinationHash = DESTINATION_HEX)

        assertEquals(1, countText(resText(R.string.identity_qr_title)))
        assertEquals(1, countText(DISPLAY_NAME))
        assertEquals(1, countText(resText(R.string.identity_tap_to_view_details)))
        assertEquals(
            1,
            composeRule
                .onAllNodesWithContentDescription(resText(R.string.identity_view_qr_code))
                .fetchSemanticsNodes()
                .size,
        )
    }

    private fun mount(destinationHash: String?) {
        opens.clear()
        composeRule.setContent {
            MaterialTheme {
                UserIdentityCard(
                    displayName = DISPLAY_NAME,
                    identityHash = IDENTITY_HEX,
                    destinationHash = destinationHash,
                    onClick = { opens += OPENED },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun countText(value: String): Int = composeRule.onAllNodesWithText(value).fetchSemanticsNodes().size

    private fun countTextContaining(fragment: String): Int =
        composeRule
            .onAllNodes(
                SemanticsMatcher("Text contains \"$fragment\"") { node ->
                    node.config.contains(SemanticsProperties.Text) &&
                        node.config[SemanticsProperties.Text].any { it.text.contains(fragment) }
                },
            ).fetchSemanticsNodes().size

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        const val OPENED = "open"
        const val DISPLAY_NAME = "Aurora Relay"
        const val DESTINATION_HEX = "00112233445566778899aabbccddeeff"
        const val IDENTITY_HEX = "ffffffffffffffffffffffffffffffff"
    }
}
