package network.columba.app.test

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.repository.Conversation
import network.columba.app.ui.model.ChatCardThreadsUi
import network.columba.app.viewmodel.ChatsSegment
import network.columba.app.viewmodel.ChatsState
import network.columba.app.viewmodel.ChatsViewModel
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
import network.columba.app.viewmodel.VoiceHistoryState

/**
 * Stand-ins for the three view models [network.columba.app.ui.screens.ChatsScreen] reads.
 *
 * The screen is parameterised on its view models, so a harness test can render it with the
 * state it wants to characterize instead of the live object graph; the defaults here are the
 * states the screen's own tests already use (`ChatsScreenTest`), so both harnesses describe
 * one screen. Everything the screen collects is stubbed explicitly; only the methods a given
 * test never reaches rely on the relaxed mock.
 */
object ChatsScreenTestFixtures {
    /**
     * Everything else the screen reads gets the neutral value its own tests use; a test that
     * characterizes one of the other flows re-stubs the property it cares about on the
     * returned mock (see `ChatsScreenTest`'s thread and call-history cases).
     */
    @Suppress("NoRelaxedMocks") // ChatsViewModel is a complex ViewModel with many properties; explicit stubbing for all would be excessive
    fun chatsViewModel(
        conversations: List<Conversation> = emptyList(),
        searchQuery: String = "",
        isLoading: Boolean = false,
        isContactSaved: Boolean = false,
    ): ChatsViewModel {
        val viewModel = mockk<ChatsViewModel>(relaxed = true)

        every { viewModel.chatsState } returns
            MutableStateFlow(
                ChatsState(conversations = conversations, isLoading = isLoading),
            )
        every { viewModel.searchQuery } returns MutableStateFlow(searchQuery)
        every { viewModel.voiceSearchQuery } returns MutableStateFlow("")
        every { viewModel.selectedSegment } returns MutableStateFlow(ChatsSegment.TEXT)
        every { viewModel.voiceHistoryState } returns MutableStateFlow(VoiceHistoryState(isLoading = false))
        every { viewModel.callHistoryNavigation } returns MutableSharedFlow()
        every { viewModel.isSyncing } returns MutableStateFlow(false)
        every { viewModel.syncProgress } returns
            MutableStateFlow(network.columba.app.service.SyncProgress.Idle)
        every { viewModel.manualSyncResult } returns MutableSharedFlow()
        every { viewModel.contactToggleResult } returns MutableSharedFlow()
        every { viewModel.draftsMap } returns MutableStateFlow(emptyMap())
        every { viewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { viewModel.isContactSaved(any()) } returns MutableStateFlow(isContactSaved)
        coEvery { viewModel.getContactLocation(any()) } returns null
        every { viewModel.threadsEnabled } returns MutableStateFlow(false)
        every { viewModel.expandedCards } returns MutableStateFlow(emptySet())
        every { viewModel.cardThreads(any()) } returns MutableStateFlow(ChatCardThreadsUi())

        return viewModel
    }

    @Suppress("NoRelaxedMocks") // SettingsViewModel exposes the whole settings state; only displayName is read here
    fun settingsViewModel(): SettingsViewModel {
        val viewModel = mockk<SettingsViewModel>(relaxed = true)
        every { viewModel.state } returns MutableStateFlow(SettingsState())
        return viewModel
    }

    @Suppress("NoRelaxedMocks") // DebugViewModel backs the QR dialog, which these tests leave closed
    fun debugViewModel(): network.columba.app.viewmodel.DebugViewModel {
        val viewModel = mockk<network.columba.app.viewmodel.DebugViewModel>(relaxed = true)
        every { viewModel.qrCodeData } returns MutableStateFlow(null)
        every { viewModel.identityHash } returns MutableStateFlow(null)
        every { viewModel.destinationHash } returns MutableStateFlow(null)
        return viewModel
    }
}
