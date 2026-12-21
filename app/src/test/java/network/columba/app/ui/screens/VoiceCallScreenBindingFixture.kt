package network.columba.app.ui.screens

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.api.model.CallState
import network.columba.app.viewmodel.CallViewModel
import network.columba.app.viewmodel.PresentationLifetime

/** Strict active-call state shared by the binding tests. Each test owns its lifecycle. */
internal fun activeFullDuplexViewModel(
    destinationHash: String,
    displayName: String,
): CallViewModel =
    mockk<CallViewModel>().apply {
        every { presentation } returns PresentationLifetime()
        every { callState } returns MutableStateFlow(CallState.Active(destinationHash))
        every { isMuted } returns MutableStateFlow(false)
        every { audioRoutes } returns MutableStateFlow(emptyList())
        every { isPttActive } returns MutableStateFlow(false)
        every { callDuration } returns MutableStateFlow(0L)
        every { peerName } returns MutableStateFlow(displayName)
        every { activeProfileCode } returns MutableStateFlow(null)
        every { callMode } returns MutableStateFlow("FDX")
        every { formatDuration(any()) } returns "0:00"
    }
