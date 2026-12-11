// MIGRATED-COPY of ui/src/test/java/network/columba/app/test/ChatsScreenTestFixtures.kt; dedupe in cleanup wave
package network.columba.app.test

/** Settings stand-in still used by the IdentityScreen harness tests (:app-resident). */
object ChatsScreenTestFixtures {
    @Suppress("NoRelaxedMocks") // SettingsViewModel exposes the whole settings state; only displayName is read here
    fun settingsViewModel(): network.columba.app.viewmodel.SettingsViewModel {
        val viewModel = io.mockk.mockk<network.columba.app.viewmodel.SettingsViewModel>(relaxed = true)
        io.mockk.every { viewModel.state } returns
            kotlinx.coroutines.flow.MutableStateFlow(network.columba.app.viewmodel.SettingsState())
        return viewModel
    }
}
