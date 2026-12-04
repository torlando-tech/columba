package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.CrashReport
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val testCrashReport =
        CrashReport(
            timestamp = 1705591935000L,
            exceptionClass = "java.lang.NullPointerException",
            message = "Attempt to invoke method on null object",
            stackTrace = "java.lang.NullPointerException\n\tat Test.method(Test.kt:42)",
            logsAtCrash = null,
        )

    private lateinit var savedLocale: Locale

    private lateinit var savedTimeZone: TimeZone

    /**
     * The crash-time row ([crashTimeRendersZeroPaddedInWallClockFormat]) is rendered through
     * `SimpleDateFormat` against the JVM's default zone (CrashReportDialog.kt:43-44), so the zone belongs to
     * the fixture and not to each machine's environment. Released afterwards so this class cannot leak it
     * into another test in the same fork.
     */
    @Before
    fun pinZoneAndLocale() {
        savedLocale = Locale.getDefault()
        savedTimeZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun releaseZoneAndLocale() {
        Locale.setDefault(savedLocale)
        TimeZone.setDefault(savedTimeZone)
    }

    @Test
    fun `displays crash dialog title`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("App Crashed").assertExists()
    }

    @Test
    fun `displays crash dialog description`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText(
            "The app crashed unexpectedly. Would you like to report this issue?",
        ).assertExists()
    }

    @Test
    fun `displays exception name without package`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // Should show just the class name, not the full package
        composeTestRule.onNodeWithText("Exception: NullPointerException").assertExists()
    }

    @Test
    fun `displays truncated message when message is long`() {
        val longMessageCrash =
            testCrashReport.copy(
                message = "A".repeat(150),
            )

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = longMessageCrash,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // Should truncate to 100 chars + "..."
        composeTestRule.onNodeWithText("A".repeat(100) + "...").assertExists()
    }

    @Test
    fun `displays report bug button`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Report Bug").assertExists()
    }

    @Test
    fun `displays dismiss button`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Dismiss").assertExists()
    }

    @Test
    fun `displays privacy notice`() {
        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText(
            "Your bug report will include system info and recent logs. " +
                "Sensitive data like identity hashes and IP addresses are automatically redacted.",
        ).assertExists()
    }

    @Test
    fun `calls onDismiss when dismiss button clicked`() {
        var dismissed = false
        var reportBugCalled = false

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = { dismissed = true },
                    onReportBug = { reportBugCalled = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Dismiss").performClick()
        assertTrue(dismissed)
        assertFalse(
            "dismissing the prompt must not also hand the report off — the host clears the stored crash " +
                "report on the report path only",
            reportBugCalled,
        )
    }

    @Test
    fun `calls onReportBug when report bug button clicked`() {
        var reportBugCalled = false

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = {},
                    onReportBug = { reportBugCalled = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Report Bug").performClick()
        assertTrue(reportBugCalled)
    }

    @Test
    fun `handles crash report with null message`() {
        val crashWithNullMessage = testCrashReport.copy(message = null)

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = crashWithNullMessage,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // Should render without crashing
        composeTestRule.onNodeWithText("App Crashed").assertExists()
        composeTestRule.onNodeWithText("Exception: NullPointerException").assertExists()
    }

    @Test
    fun `renders with different exception types`() {
        val runtimeException =
            testCrashReport.copy(
                exceptionClass = "java.lang.RuntimeException",
                message = "Something went wrong",
            )

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = runtimeException,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Exception: RuntimeException").assertExists()
    }

    @Test
    fun crashTimeRendersZeroPaddedInWallClockFormat() {
        val earlyJanuaryCrash = testCrashReport.copy(timestamp = EARLY_JANUARY_MILLIS)

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = earlyJanuaryCrash,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // No existing test names this row, and it is the only line of the dialog whose text is derived rather
        // than chosen: a pattern that drops its zero padding (`yyyy-M-d H:m:s`) or its seconds would leave a
        // crash at three minutes past three reading "Time: 2024-1-2 3:4".
        composeTestRule.onNodeWithText("Time: 2024-01-02 03:04:05", substring = false).assertExists()
    }

    @Test
    fun messageExactlyAtTheTruncationLimitKeepsEveryCharacter() {
        val atLimit = "A".repeat(TRUNCATION_LIMIT)

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport.copy(message = atLimit),
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // `displays truncated message when message is long` exercises 150 characters, so the cut could have
        // been `>= ${TRUNCATION_LIMIT}` — one character shorter than the documented limit — and no test in
        // the file would have noticed. Right at the limit nothing may be dropped and no ellipsis may appear.
        composeTestRule.onNodeWithText(atLimit, substring = false).assertExists()
        composeTestRule.onNodeWithText("$atLimit...", substring = false).assertDoesNotExist()
    }

    @Test
    fun messageOneCharacterPastTheLimitIsCutAndMarked() {
        val pastLimit = "C".repeat(TRUNCATION_LIMIT + 1)

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport.copy(message = pastLimit),
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // The other side of the same comparison: the very first character that has to go is the one that
        // earns the ellipsis. Together with [messageExactlyAtTheTruncationLimitKeepsEveryCharacter] this
        // pins the threshold, so moving it to anything but ${TRUNCATION_LIMIT} reddens one of the two.
        composeTestRule.onNodeWithText("C".repeat(TRUNCATION_LIMIT) + "...", substring = false).assertExists()
        composeTestRule.onNodeWithText(pastLimit, substring = false).assertDoesNotExist()
    }

    @Test
    fun exceptionClassWithNoPackageRendersUnchanged() {
        val unpackage = testCrashReport.copy(exceptionClass = "IllegalStateException")

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = unpackage,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }

        // `substringAfterLast('.')` keeps the whole name when there is no package, which is what a crash from
        // the default package or a hand-written report needs; a variant with a default value ("" ) would
        // render "Exception: " and drop the one fact this row exists to state.
        composeTestRule.onNodeWithText("Exception: IllegalStateException", substring = false).assertExists()
    }

    @Test
    fun reportBugClickFiresTheReportCallbackOnly() {
        var dismissed = false
        var reported = false

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = { dismissed = true },
                    onReportBug = { reported = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Report Bug").performClick()

        assertTrue(reported)
        assertFalse(
            "reporting must not be conflated with dismissing: the host leaves the stored report in place for " +
                "a second attempt when only the report callback runs",
            dismissed,
        )
    }

    @Test
    fun dialogWindowDismissRequestFiresTheDismissCallbackOnly() {
        var dismissed = false
        var reported = false

        composeTestRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = testCrashReport,
                    onDismiss = { dismissed = true },
                    onReportBug = { reported = true },
                )
            }
        }

        // The dialog's own dismiss request (back / scrim tap, wired at CrashReportDialog.kt:50) is a second
        // path to onDismiss that no existing test drives: `calls onDismiss when dismiss button clicked` only
        // presses the button, so `onDismissRequest = {}` — a prompt that cannot be dismissed by the back
        // button — passed the file unchanged.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("the crash prompt must be hosted in a dialog window", dialog != null)
        dialog?.onBackPressed()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertFalse("the dismiss request must not start a bug report", reported)
    }

    private companion object {
        /** `CrashReportDialog.kt:88-89` keeps this many characters of the crash message, then adds "…". */
        const val TRUNCATION_LIMIT = 100

        /** 2024-01-02 03:04:05 UTC: every field single-digit, so padding is the only thing that fits. */
        const val EARLY_JANUARY_MILLIS = 1704164645000L
    }
}
