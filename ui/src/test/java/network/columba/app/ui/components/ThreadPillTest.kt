package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ThreadPillUi
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** UI tests for the message header's thread pill (threads-spec §5.1). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThreadPillTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun `main target shows the Main label`() {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(pill = ThreadPillUi(isMain = true), onClick = {})
            }
        }

        composeTestRule.onNodeWithText("Main").assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Switch thread: Main")
            .assertIsDisplayed()
    }

    @Test
    fun `thread target shows its title and unread count in the label`() {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = false, title = "Trip planning", unreadCount = 3),
                    onClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Trip planning").assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Switch thread: Trip planning, 3 unread")
            .assertIsDisplayed()
    }

    @Test
    fun `thread without a title falls back to the new-thread default`() {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(pill = ThreadPillUi(isMain = false, title = null), onClick = {})
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Switch thread: New thread")
            .assertIsDisplayed()
    }

    @Test
    fun `pending route title replaces Main before the projection resolves`() {
        // The route named a thread and carried its title while the pill's
        // DB-backed projection is still at its initial (isMain) state: the
        // first frame must show the thread name, never "Main".
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = true, title = null),
                    onClick = {},
                    pendingTitle = "Trip planning",
                )
            }
        }

        composeTestRule.onNodeWithText("Trip planning").assertIsDisplayed()
        composeTestRule.onNodeWithText("Main").assertDoesNotExist()
    }

    @Test
    fun `resolved projection title wins over the pending route title`() {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = false, title = "Trip planning"),
                    onClick = {},
                    pendingTitle = "Stale route title",
                )
            }
        }

        composeTestRule.onNodeWithText("Trip planning").assertIsDisplayed()
        composeTestRule.onNodeWithText("Stale route title").assertDoesNotExist()
    }

    @Test
    fun `tapping the pill runs the click callback`() {
        var clicks = 0
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(pill = ThreadPillUi(isMain = true), onClick = { clicks++ })
            }
        }

        composeTestRule.onNodeWithContentDescription("Switch thread: Main").performClick()
        assert(clicks == 1)
    }

    @Test
    fun `untitled thread with unread folds the fallback label into the unread description`() {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = false, title = null, unreadCount = 4),
                    onClick = {},
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Switch thread: New thread, 4 unread")
            .assertIsDisplayed()
    }

    @Test
    fun `tapping the unread pill on its leading dot runs the click callback`() {
        var clicks = 0
        composeTestRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = false, title = "Trip planning", unreadCount = 3),
                    onClick = { clicks++ },
                )
            }
        }

        // The unread variant renders the extra leading dot: AssistChip's 16dp
        // content padding plus the 8dp icon, so the dot occupies x = 16..24dp of
        // the pill's bounds. Tap on the dot itself — a dot that intercepted taps
        // would leave `clicks` at 0, which is what this pins.
        composeTestRule
            .onNodeWithContentDescription("Switch thread: Trip planning, 3 unread")
            .performTouchInput {
                down(Offset(20.dp.toPx(), center.y))
                up()
            }
        assert(clicks == 1)
    }
}
