package network.columba.app.test

/** Settings stand-in for the IdentityScreen harness tests (:app-resident until IdentityScreen migrates to :ui). */
object IdentityScreenTestFixtures {
    @Suppress("NoRelaxedMocks") // SettingsViewModel exposes the whole settings state; only displayName is read here
    fun settingsViewModel(): network.columba.app.viewmodel.SettingsViewModel {
        val viewModel = io.mockk.mockk<network.columba.app.viewmodel.SettingsViewModel>(relaxed = true)
        io.mockk.every { viewModel.state } returns
            kotlinx.coroutines.flow.MutableStateFlow(network.columba.app.viewmodel.SettingsState())
        return viewModel
    }
}
