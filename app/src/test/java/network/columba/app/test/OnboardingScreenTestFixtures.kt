package network.columba.app.test

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingState
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.OnboardingViewModel

/**
 * Stand-ins for the two view models
 * [network.columba.app.ui.screens.onboarding.OnboardingPagerScreen] reads.
 *
 * The pager screen is parameterised on both, so the harness classes can put the flow on any page
 * with any interface selection, without the live object graph. The stubs mirror
 * `OnboardingPagerScreenTest`'s private builders - same state defaults, same debug identity - so
 * the harness and that suite describe one screen; anything a test needs beyond these parameters is
 * re-stubbed on the returned mock.
 */
object OnboardingScreenTestFixtures {
    // Android ViewModels - relaxed mocks are appropriate for UI harnesses
    @Suppress("NoRelaxedMocks")
    fun onboardingViewModel(
        currentPage: Int = 0,
        selectedInterfaces: Set<OnboardingInterfaceType> = setOf(OnboardingInterfaceType.AUTO),
        isLoading: Boolean = false,
    ): OnboardingViewModel {
        val viewModel = mockk<OnboardingViewModel>(relaxed = true)
        every { viewModel.state } returns
            MutableStateFlow(
                OnboardingState(
                    currentPage = currentPage,
                    selectedInterfaces = selectedInterfaces,
                    isLoading = isLoading,
                ),
            )
        return viewModel
    }

    // Android ViewModel - relaxed mock is appropriate for UI harnesses
    @Suppress("NoRelaxedMocks")
    fun debugViewModel(): DebugViewModel {
        val viewModel = mockk<DebugViewModel>(relaxed = true)
        every { viewModel.identityHash } returns MutableStateFlow("test_identity_hash")
        every { viewModel.destinationHash } returns MutableStateFlow("test_destination_hash")
        every { viewModel.qrCodeData } returns MutableStateFlow("test_qr_data")
        return viewModel
    }
}
