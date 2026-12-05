package network.columba.app.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.screens.onboarding.OnboardingState
import network.columba.app.viewmodel.OnboardingViewModel
import network.columba.app.viewmodel.UiMessage

/**
 * Fixtures shared by the three harness layers of [WelcomeScreen] (issue 103), so the semantics
 * goldens, the interaction contract and the reachability variants all characterize the same four
 * states of the first-launch form instead of three hand-copied approximations.
 *
 * The seam is a strict-mocked [OnboardingViewModel] — nothing relaxed. That is deliberate and it is
 * the one place this screen's contract lives: `WelcomeScreen` does not navigate by itself, it hands
 * its own `onOnboardingComplete` lambda to `completeOnboarding` / `skipOnboarding` and lets the
 * ViewModel decide. A relaxed mock would answer every unexpected call silently, so a screen that
 * wired Skip to `completeOnboarding`, or that navigated without the ViewModel, would still pass.
 * `app/src/test/.../test/OnboardingScreenTestFixtures.kt` backs the pager harness with relaxed mocks
 * and the pager's defaults; it is not reused here because that relaxation is exactly what this
 * screen's contract cannot tolerate, and its states carry none of the name/saving/error fields the
 * welcome form renders.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
object WelcomeScreenFixtures {
    const val TYPED_NAME = "Mesh Mouse"
    const val ERROR_TEXT = "Could not save your settings"

    /** First frame after `checkOnboardingStatus` returns: fresh install, no name typed yet. */
    val anonymousForm: OnboardingState = OnboardingState(isLoading = false)

    /** The same form with a name typed in, which is what switches the primary action's label. */
    val namedForm: OnboardingState = anonymousForm.copy(displayName = TYPED_NAME)

    /** While the ViewModel persists the choice: every exit must be blocked and its label hidden. */
    val savingForm: OnboardingState = namedForm.copy(isSaving = true)

    /** A rejected save: the supporting line under the field is the only place this can be read. */
    val rejectedForm: OnboardingState = namedForm.copy(error = UiMessage.Raw(ERROR_TEXT))

    /** The very first frame, before the persisted onboarding flag has been read. */
    val loadingForm: OnboardingState = OnboardingState()

    /** Strict mock: the state flow plus the three calls this screen makes, and nothing else. */
    fun strictViewModel(state: OnboardingState): OnboardingViewModel {
        val viewModel = mockk<OnboardingViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.updateDisplayName(any()) } just Runs
        every { viewModel.completeOnboarding(any()) } just Runs
        every { viewModel.skipOnboarding(any()) } just Runs
        return viewModel
    }

    /** Screen text, read from the resources the screen itself reads. */
    fun resText(
        id: Int,
        vararg formatArgs: Any?,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *formatArgs)
}
