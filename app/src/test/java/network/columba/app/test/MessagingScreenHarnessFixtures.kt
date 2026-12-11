package network.columba.app.test

import network.columba.app.ui.model.MessageUi

/**
 * Builds the [MessagingScreenFixture] the MessagingScreen harness classes render with.
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are wired at the
 * navigation call site), so the harness classes render it in the state they want to
 * characterize. The four parameters are the states the characterization goldens and
 * reachability tests branch on; anything a test needs beyond those is set on the returned
 * fixture's flows.
 */
object MessagingScreenHarnessFixtures {
    fun messagingScreen(
        messages: List<MessageUi> = emptyList(),
        hasContactLocation: Boolean = false,
        isVoiceMessageSupported: Boolean = true,
        voiceRecordingBlockedByCall: Boolean = false,
    ): MessagingScreenFixture =
        MessagingScreenFixture().apply {
            this.messages = MessagingTestFixtures.completedMessagesFlow(messages)
            this.hasContactLocation.value = hasContactLocation
            this.isVoiceMessageSupported = isVoiceMessageSupported
            this.isVoiceRecordingBlockedByCall.value = voiceRecordingBlockedByCall
        }
}
