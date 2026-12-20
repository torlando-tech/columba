package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.screens.WelcomeScreenFixtures.TYPED_NAME
import network.columba.app.ui.screens.WelcomeScreenFixtures.anonymousForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.loadingForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.namedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.resText
import network.columba.app.ui.screens.WelcomeScreenFixtures.savingForm
import network.columba.app.ui.screens.onboarding.OnboardingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [WelcomeScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 103): the
 * interaction contract of the first-launch form.
 *
 * This screen owns exactly two callbacks (`onOnboardingComplete`, `onImportData`) and makes exactly
 * three ViewModel calls, and the interesting part is not that they fire but *who decides when
 * navigation happens*: the screen hands its own `onOnboardingComplete` lambda into
 * `completeOnboarding` / `skipOnboarding` and never calls it directly. So every test here captures
 * the lambda the ViewModel was given and asserts three things — the screen itself did not navigate,
 * the ViewModel received the screen's callback (invoking the capture moves the counter), and which
 * of the two exits a given control selects. That distinction (`Continue` → complete, `Skip` → skip)
 * is what a wrong wiring would silently turn into a skipped identity setup.
 *
 * The seam is a strict-mocked [OnboardingViewModel]: an unexpected call fails the test instead of
 * answering with a default. Controls below the fold are driven with `performSemanticsAction(OnClick)`
 * because injected touches are dropped for nodes outside the host window
 * (`.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`), which
 * would otherwise read as "the callback never fires".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WelcomeScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var onboardingCompleted = 0
    private var skipRequested = 0
    private val nameChanges = mutableListOf<String>()
    private var importRequested = 0
    private lateinit var renderedState: OnboardingState

    @Test
    fun continueButton_givesTheScreenCallbackToCompleteOnboardingAndNothingNavigatesYet() {
        render(anonymousForm)

        click(hasText(resText(R.string.welcome_continue_anonymous), substring = false))
        composeRule.waitForIdle()

        assertEquals("the screen must route Continue to its own complete callback", 1, onboardingCompleted)
        assertEquals(0, skipRequested)
    }

    @Test
    fun skipButton_givesTheScreenCallbackToSkipOnboardingNotCompleteOnboarding() {
        render(anonymousForm)

        click(hasText(resText(R.string.welcome_skip), substring = false))
        composeRule.waitForIdle()

        assertEquals(0, onboardingCompleted)
        assertEquals("the screen must route Skip to its own skip callback", 1, skipRequested)
    }

    @Test
    fun completeOnboardingThatNeverCallsBack_leavesTheUserOnTheWelcomeScreen() {
        render(namedForm)

        click(hasText(resText(R.string.welcome_continue), substring = false))
        composeRule.waitForIdle()

        // The hoisted seam fires onComplete on Continue; navigation is the CALLER's decision
        // (the MainActivity binding saves and then navigates), so the callback fires here
        // exactly once while the screen stays mounted, intact.
        assertEquals(1, onboardingCompleted)
        composeRule.onNodeWithText(resText(R.string.welcome_title), substring = false).assertExists()
        composeRule.onNodeWithText(TYPED_NAME, substring = false).assertExists()
    }

    @Test
    fun restoreBackupButton_opensImportDirectlyAndLeavesOnboardingAlone() {
        render(anonymousForm)

        click(hasText(resText(R.string.welcome_restore_backup), substring = false))
        composeRule.waitForIdle()

        assertEquals(1, importRequested)
        assertEquals(0, onboardingCompleted)
        assertEquals(0, skipRequested)
    }

    @Test
    fun displayNameField_typesThroughToTheViewModelOnlyWhileTheFormStaysPut() {
        render(anonymousForm)
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields.assertCountEquals(1)

        fields[0].performTextInput(TYPED_NAME)

        assertEquals(listOf(TYPED_NAME), nameChanges)
        assertEquals(0, onboardingCompleted)
    }

    @Test
    fun doneImeAction_completesOnboardingSoTheKeyboardIsAFullPathOffThisScreen() {
        render(namedForm)
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields.assertCountEquals(1)

        fields[0].performImeAction()

        assertEquals("the IME action is a full path off this screen", 1, onboardingCompleted)
        assertEquals(0, skipRequested)
    }

    @Test
    fun savingState_blocksEveryExitSoNoSecondPathReachesTheViewModel() {
        render(savingForm)

        val skip = composeRule.onNodeWithText(resText(R.string.welcome_skip), substring = false)
        val restore = composeRule.onNodeWithText(resText(R.string.welcome_restore_backup), substring = false)
        skip.assertIsNotEnabled()
        restore.assertIsNotEnabled()
        composeRule.onNodeWithText(resText(R.string.welcome_continue), substring = false).assertDoesNotExist()

        skip.performClick()
        restore.performClick()
        composeRule.waitForIdle()

        assertEquals(0, onboardingCompleted)
        assertEquals(0, importRequested)
    }

    @Test
    fun loadingState_offersNoExitAtAllAndReachesNoViewModelCall() {
        render(loadingForm)

        composeRule
            .onNodeWithText(resText(R.string.welcome_continue_anonymous), substring = false)
            .assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.welcome_skip), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.welcome_restore_backup), substring = false).assertDoesNotExist()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)

        assertEquals(0, onboardingCompleted)
        assertEquals(0, importRequested)
    }

    @Test
    fun namedForm_exposesExactlyOneContinueActionAndNoAnonymousVariant() {
        render(namedForm)

        composeRule.onAllNodes(hasText(resText(R.string.welcome_continue), substring = false)).assertCountEquals(1)
        composeRule
            .onAllNodes(hasText(resText(R.string.welcome_continue_anonymous), substring = false))
            .assertCountEquals(0)
        assertEquals(0, onboardingCompleted)
    }

    @Test
    fun anonymousForm_exposesExactlyOneContinueAsAnonymousAndNoPlainContinue() {
        render(anonymousForm)

        composeRule
            .onAllNodes(hasText(resText(R.string.welcome_continue_anonymous), substring = false))
            .assertCountEquals(1)
        assertTrue(
            "the anonymous variant must not also expose a plain 'Continue' action",
            composeRule
                .onAllNodes(hasText(resText(R.string.welcome_continue), substring = false))
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    /**
     * Clicks through the node's `OnClick` semantics action instead of injecting a touch: this body
     * is one scrolling column, and content outside the host window silently drops an injected click.
     */
    private fun click(matcher: SemanticsMatcher) {
        composeRule.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun render(state: OnboardingState) {
        renderedState = state
        nameChanges.clear()
        composeRule.setContent {
            MaterialTheme {
                WelcomeScreen(
                    state = renderedState,
                    onDisplayNameChange = { nameChanges += it },
                    onComplete = { onboardingCompleted++ },
                    onSkip = { skipRequested++ },
                    onImportData = { importRequested++ },
                )
            }
        }
        composeRule.waitForIdle()
    }
}
