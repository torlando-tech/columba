package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.test.MessageDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.model.MessageUi
import network.columba.app.viewmodel.MessageDetailViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * Layer A of the UI extraction harness for [MessageDetailScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * screen as committed text, one golden per top-level state the screen can be in.
 *
 * The screen's meaning is entirely plain `Text` — every card icon passes
 * `contentDescription = null`. Which timestamp is authoritative (received vs the sender's
 * claimed one), whether a message arrived through three relays or arrived directly, whether
 * the sender's identity key is unknown vs verified — a screen-reader user learns all of it
 * from the card texts alone. Layer B asserts individual labels exist; only the golden shows
 * what the whole accessibility walk sounds like, so dropping the clock-skew note, the hop
 * count, or the signature card's distinction fails here even if every B assertion still
 * passes.
 *
 * The four goldens are the states the screen is actually in: loading (`message == null`),
 * a sent message that was delivered (status/method/sent-via cards), a sent message that
 * failed (error card with the raw cause), and a received message carrying every optional
 * card the received branch renders (skew note, signature, propagated method, hops,
 * interface, RSSI, SNR).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageDetailScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var defaultTimeZone: TimeZone? = null
    private var defaultLocale: Locale? = null

    /**
     * The detail cards format fixed epoch values through `formatFullTimestamp`, which uses the
     * default time zone and locale, so the goldens would otherwise record different text per
     * machine. Both are pinned here and put back afterwards, because this JVM is shared with
     * the rest of the module's tests (same pattern as `CallDetailsScreenSemanticsTest`).
     */
    @Before
    fun pinFormattingEnvironment() {
        defaultTimeZone = TimeZone.getDefault()
        defaultLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreFormattingEnvironment() {
        defaultTimeZone?.let(TimeZone::setDefault)
        defaultLocale?.let(Locale::setDefault)
    }

    private fun render(message: MessageUi?) {
        val viewModel = mockk<MessageDetailViewModel>()
        every { viewModel.loadMessage(any()) } just Runs
        every { viewModel.message } returns MutableStateFlow(message)
        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = MessageDetailTestFixtures.TEST_MESSAGE_ID,
                onBackClick = {},
                viewModel = viewModel,
            )
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun loading_recordsTitleAndPlaceholder() {
        render(null)

        val tree = screenTree()
        assertSemanticsSnapshot("MessageDetailScreen-loading", "no message resolved yet", tree)
        for (expected in LOADING_STRINGS) {
            assertTrue("loading tree missing: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun sentDelivered_recordsSentStatusAndMethodCards() {
        render(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    status = "delivered",
                    deliveryMethod = "direct",
                    sentInterface = "AutoInterface",
                ),
            ),
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            "MessageDetailScreen-sentDelivered",
            "outgoing message, delivered over a direct link",
            tree,
        )
        for (expected in SENT_DELIVERED_STRINGS) {
            assertTrue("sent/delivered tree missing: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun failedWithError_recordsErrorCardWithRawCause() {
        render(MessageDetailTestFixtures.failedMessage("Connection timeout"))

        val tree = screenTree()
        assertSemanticsSnapshot(
            "MessageDetailScreen-failedWithError",
            "outgoing message failed, cause surfaced verbatim",
            tree,
        )
        for (expected in FAILED_STRINGS) {
            assertTrue("failed tree missing: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun receivedRich_recordsEveryReceivedCard() {
        render(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedAt = MessageDetailTestFixtures.TEST_TIMESTAMP + 60_000L,
                    signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                    deliveryMethod = "propagated",
                    receivedHopCount = 3,
                    receivedInterface = "AutoInterface",
                    receivedRssi = -65,
                    receivedSnr = 2.5f,
                ),
            ),
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            "MessageDetailScreen-receivedRich",
            "incoming propagated message with an unknown sender key and full radio metrics",
            tree,
        )
        for (expected in RECEIVED_RICH_STRINGS) {
            assertTrue("received tree missing: $expected\n$tree", tree.contains(expected))
        }
    }

    /** The merged tree — what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        val LOADING_STRINGS = listOf("Message Details", "Loading...")

        val SENT_DELIVERED_STRINGS =
            listOf("Sent", "Status", "Delivered", "Delivery Method", "Direct", "Sent Via", "AutoInterface")

        val FAILED_STRINGS = listOf("Failed", "Error Details", "Connection timeout")

        val RECEIVED_RICH_STRINGS =
            listOf(
                "Received",
                "Sent by Sender",
                "Sender's local time (may differ from yours)",
                "Signature",
                "Sender identity unknown",
                "Delivery Method",
                "Propagated",
                "Hop Count",
                "3 hops",
                "Received Via",
                "AutoInterface",
                "Signal Strength",
                "Good (-65 dBm)",
                "Signal Quality",
                "Fair (2.5 dB)",
            )
    }
}
