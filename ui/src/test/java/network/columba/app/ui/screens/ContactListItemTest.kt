package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.model.EnrichedContact
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ContactListItem]: Robolectric over the real production composable
 * (`ContactsScreen.kt:1036-1304`), faked only at its seams — the row's whole observable effect is the
 * contact it is handed plus `onClick` / `onPinClick` / `onLongPress`, and the existing
 * `ContactsScreenTest` already pins the name, the hash, the pending and unresolved status lines, the
 * RELAY badge text, the pin/unpin icon swap and all three callbacks on an ACTIVE contact.
 *
 * What is pinned here is the rest of the row's contract, the part a `:ui` extraction loses silently:
 * the ACTIVE-with-no-observation branch ("Never seen", `:1198-1204`) as opposed to the relative-time
 * branch; that only the FIRST tag is rendered (`:1207-1214`) because the badge column has no width for
 * more; the two `contentDescription`-only overlays that carry meaning for screen readers and have no
 * visible text — the location-sharing `LocationOn` icon (`:1227-1234`) and the `Hub` overlay that marks
 * the app's own relay (`:1126-1143`); and the `addedVia` badge, whose label is built from the caller's
 * channel string rather than a constant (`:1271-1276`).
 *
 * The last test is the row's sharpest edge: for `ContactStatus.UNRESOLVED` the trailing `IconButton` is
 * a *retry*, and retry is wired to `onClick` — the row's click, which is what re-arms the identity
 * lookup — not to `onPinClick`, and the pin affordance is gone entirely so a saved-for-later tap cannot
 * land on it (`:1280-1301`). Asserting the click count as well as the sink is what pins that the row's
 * own `combinedClickable` does not double-fire when the retry button consumes the tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactListItemTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * An ACTIVE contact the app has never observed must say so rather than rendering a relative time or
     * leaking one of the two non-active branches: `formatTimeSince` is unreachable for
     * `lastSeenTimestamp == null`, and the `when` in the status line only selects the pending/unresolved
     * strings for those two statuses.
     */
    @Test
    fun activeContactWithoutLastSeenRendersNeverSeenStatus() {
        renderRow(
            TestFactories.createEnrichedContact(
                TestFactories.EnrichedContactConfig(
                    displayName = "Wren",
                    lastSeenTimestamp = null,
                ),
            ),
        )

        composeRule.onNodeWithText("Never seen").assertIsDisplayed()
        composeRule.onNodeWithText("Searching for identity...").assertDoesNotExist()
        composeRule.onNodeWithText("Identity not found - tap to retry").assertDoesNotExist()
    }

    /**
     * The status line renders exactly `"• ${tags.first()}"`: a caller with two tags gets one badge, and a
     * dropped `first()` (rendering the raw JSON column) or a loop over `getTagsList()` both fail here —
     * the first because the `•` prefix and the unquoted tag would not match, the second because the
     * second tag would appear.
     */
    @Test
    fun activeContactRendersOnlyItsFirstTagWithTheBulletPrefix() {
        renderRow(
            TestFactories.createEnrichedContact(
                TestFactories.EnrichedContactConfig(
                    displayName = "Wren",
                    tags = """["repeater site", "north ridge"]""",
                ),
            ),
        )

        composeRule.onNodeWithText("• repeater site", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("north ridge", substring = true).assertDoesNotExist()
    }

    /** The location badge is icon-only, so its `contentDescription` is its entire user-visible content. */
    @Test
    fun contactSharingLocationWithTheUserPublishesTheSharingBadge() {
        renderRow(
            TestFactories
                .createEnrichedContact(
                    TestFactories.EnrichedContactConfig(displayName = "Wren"),
                ).copy(isReceivingLocationFrom = true),
        )

        composeRule.onNodeWithContentDescription("Sharing location with you", substring = false).assertIsDisplayed()
    }

    /** The mirror image of the test above: the badge is a conditional, not always-painted chrome. */
    @Test
    fun contactNotSharingLocationPublishesNoSharingBadge() {
        renderRow(TestFactories.createEnrichedContact(TestFactories.EnrichedContactConfig(displayName = "Wren")))

        composeRule.onNodeWithContentDescription("Sharing location with you", substring = false).assertDoesNotExist()
    }

    /**
     * The source badge names the channel the contact was added through, taken from the row's own data
     * rather than from the icon chosen beside it; `TestFactories` hardcodes `ANNOUNCE`, so the assertion
     * value only matches if `addedVia` is the string that reaches the label.
     */
    @Test
    fun sourceBadgeNamesTheChannelTheContactWasAddedVia() {
        renderRow(
            TestFactories
                .createEnrichedContact(
                    TestFactories.EnrichedContactConfig(displayName = "Wren"),
                ).copy(addedVia = "QR_CODE"),
        )

        composeRule.onNodeWithContentDescription("Added via QR_CODE", substring = false).assertIsDisplayed()
    }

    /**
     * Both relay markers come from one flag: the `Hub` overlay on the avatar and the RELAY chip in the
     * badge column. The existing screen test pins the chip's text; the overlay is pinned here because it
     * is the only relay signal a screen reader gets on the avatar, and it is a separate `if` block
     * (`:1126-1143`) that an extraction can drop while leaving the chip behind.
     */
    @Test
    fun relayContactPublishesBothTheAvatarOverlayAndTheBadgeChip() {
        renderRow(
            TestFactories.createEnrichedContact(
                TestFactories.EnrichedContactConfig(
                    displayName = "Gate",
                    isMyRelay = true,
                ),
            ),
        )

        composeRule.onNodeWithContentDescription("My Relay", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("RELAY").assertIsDisplayed()
    }

    /**
     * For an unresolved contact the trailing button is a retry and retry is the row's `onClick` — that is
     * what the Contacts screen uses to re-issue the identity lookup (`ContactsScreen.kt:1281`). It must
     * fire exactly once (the row's own `combinedClickable` must not also claim the tap), must not touch
     * `onPinClick`, and the pin affordance must be absent so there is no second target to confuse it.
     */
    @Test
    fun unresolvedContactRetryFiresOnClickOnceAndNeverOnPinClick() {
        var cardClicks = 0
        var pinClicks = 0
        val contact =
            TestFactories.createEnrichedContact(
                TestFactories.EnrichedContactConfig(
                    displayName = "Ghost",
                    status = ContactStatus.UNRESOLVED,
                ),
            )

        composeRule.setContent {
            ContactListItem(
                contact = contact,
                onClick = { cardClicks++ },
                onPinClick = { pinClicks++ },
            )
        }

        composeRule.onNodeWithContentDescription("Retry search", substring = false).assertIsDisplayed().performClick()

        assertEquals(1, cardClicks)
        assertEquals(0, pinClicks)
        composeRule.onNodeWithContentDescription("Pin", substring = false).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Unpin", substring = false).assertDoesNotExist()
    }

    private fun renderRow(contact: EnrichedContact) {
        composeRule.setContent {
            ContactListItem(
                contact = contact,
                onClick = {},
                onPinClick = {},
            )
        }
    }
}
