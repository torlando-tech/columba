package network.columba.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.call.PttMediaSessionManager
import network.columba.app.rns.api.model.CallState
import network.columba.app.viewmodel.CallViewModel

/**
 * :app binding for [VoiceCallScreen]: collects the call view model's state,
 * owns the Bluetooth PTT MediaSession wiring (hoisted out of the screen so it
 * can live in :ui without Android MediaSession machinery), and forwards every
 * screen callback to the view model.
 */
@Composable
fun VoiceCallScreenBinding(
    destinationHash: String,
    onEndCall: () -> Unit,
    autoAnswer: Boolean = false,
    profileCode: Int? = null,
    viewModel: CallViewModel = hiltViewModel(),
) {
    viewModel.presentation.Bind()
    val context = LocalContext.current
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
    val audioRoutes by viewModel.audioRoutes.collectAsStateWithLifecycle()
    val isPttActive by viewModel.isPttActive.collectAsStateWithLifecycle()
    val callDuration by viewModel.callDuration.collectAsStateWithLifecycle()
    val peerName by viewModel.peerName.collectAsStateWithLifecycle()
    val activeProfileCode by viewModel.activeProfileCode.collectAsStateWithLifecycle()
    val callMode by viewModel.callMode.collectAsStateWithLifecycle()

    // Half duplex (the PTT transport mode): the MediaSession is active only in
    // HDX while the call is established; in FDX the call is continuous both
    // directions and the session is deactivated.
    val isHalfDuplex = callMode == "HDX"

    // PTT MediaSession for Bluetooth headset button capture
    val pttManager =
        remember {
            PttMediaSessionManager(context) { active ->
                viewModel.setPttActive(active)
            }
        }

    // Activate/deactivate MediaSession based on half-duplex mode and call state
    LaunchedEffect(isHalfDuplex, callState) {
        if (isHalfDuplex && callState is CallState.Active) {
            pttManager.activate()
        } else {
            pttManager.deactivate()
        }
    }

    // Cleanup MediaSession when leaving the screen
    DisposableEffect(Unit) {
        onDispose { pttManager.release() }
    }

    VoiceCallScreen(
        destinationHash = destinationHash,
        callState = callState,
        isMuted = isMuted,
        audioRoutes = audioRoutes,
        isPttActive = isPttActive,
        callDurationSeconds = callDuration,
        peerName = peerName,
        activeProfileCode = activeProfileCode,
        callMode = callMode,
        formatDuration = viewModel::formatDuration,
        onEndCall = onEndCall,
        onHangUp = viewModel::endCall,
        onAnswerCall = viewModel::answerCall,
        onInitiateCall = { code -> viewModel.initiateCall(destinationHash, code) },
        onToggleMute = viewModel::toggleMute,
        onCycleMode = viewModel::cycleMode,
        onRefreshAudioRoutes = viewModel::refreshAudioRoutes,
        onSelectAudioRoute = viewModel::selectAudioRoute,
        onSwitchProfile = viewModel::switchProfile,
        onSetPttActive = viewModel::setPttActive,
        autoAnswer = autoAnswer,
        profileCode = profileCode,
    )
}
