package network.columba.app.ui.screens

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.R
import network.columba.app.call.PttMediaSessionManager
import network.columba.app.ui.components.CallAudioRouteSheet
import network.columba.app.ui.components.CallProfileSheet
import network.columba.app.ui.components.callAudioRouteIcon
import network.columba.app.ui.components.callAudioRouteShortLabel
import network.columba.app.ui.components.findActivity
import network.columba.app.ui.components.FullScreenScreen
import network.columba.app.ui.components.LocalWindowSize
import network.columba.app.ui.model.CodecProfile
import network.columba.app.viewmodel.CallViewModel
import network.columba.app.rns.api.model.CallState

/**
 * Voice call screen for active/outgoing calls.
 *
 * Material 3 full-screen UI with:
 * - Avatar and peer name
 * - Call status/duration
 * - Mute, speaker, and PTT controls
 * - Hold-to-talk button when PTT mode is active
 * - End call button
 */
@Composable
fun VoiceCallScreen(
    destinationHash: String,
    onEndCall: () -> Unit,
    autoAnswer: Boolean = false,
    profileCode: Int? = null,
    viewModel: CallViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
    val audioRoutes by viewModel.audioRoutes.collectAsStateWithLifecycle()
    val isPttActive by viewModel.isPttActive.collectAsStateWithLifecycle()
    val callDuration by viewModel.callDuration.collectAsStateWithLifecycle()
    val peerName by viewModel.peerName.collectAsStateWithLifecycle()
    val activeProfileCode by viewModel.activeProfileCode.collectAsStateWithLifecycle()
    val callMode by viewModel.callMode.collectAsStateWithLifecycle()

    // Current profile resolved from the backend id; the compact control shows
    // its LXST abbreviation, the sheet shows the full label. Null until the
    // backend reports a profile for this call.
    val activeProfile = activeProfileCode?.let { code -> CodecProfile.fromCode(code) }

    // Audio profile picker: a deliberate second tap to open, one tap on a row
    // to switch. Nothing else on the call screen is blocked by it beyond the
    // M3 modal scrim, and it closes as soon as the call leaves Active.
    var showProfileSheet by remember { mutableStateOf(false) }

    // Audio-output picker: opens a sheet of the platform's selectable call
    // audio devices (earpiece, speaker, Bluetooth, wired...). The current
    // route labels the button, so the user sees where audio actually plays.
    var showAudioSheet by remember { mutableStateOf(false) }
    val activeAudioRoute = audioRoutes.firstOrNull { it.isActive }

    // Half duplex (the PTT transport mode). The PTT hold button and the
    // Bluetooth-headset PTT capture are active only in HDX; in FDX the call is
    // continuous both directions and the PTT button is hidden.
    val isHalfDuplex = callMode == "HDX"

    // Short window (landscape / 320 dp): the fixed 48 dp top padding, the 120 dp
    // decorative avatar and the PTT center block cannot fit alongside the
    // controls, and the wrapper keeps the controls whole instead — drop the
    // decorative chrome and the PTT button (both reappear in a taller window)
    // so the peer name and status stay visible.
    val isShortWindow = LocalWindowSize.current.heightSizeClass == WindowHeightSizeClass.Compact

    // Lock the host activity to portrait while the call UI is on screen: the PTT hold
    // gesture and the control layout are portrait-designed, and a landscape window
    // cannot keep the PTT button whole (the short-window branch above drops it — a
    // remote HDX switch would otherwise leave the user unable to transmit until they
    // rotate back). The activity's previous orientation is restored when this screen
    // leaves composition. Best-effort: multi-window may ignore it, which is why the
    // short-window degradation stays.
    DisposableEffect(Unit) {
        val activity = runCatching { context.findActivity() }.getOrNull()
        if (activity == null) {
            onDispose { }
        } else {
            val previous = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            onDispose { activity.requestedOrientation = previous }
        }
    }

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

    // Permission state
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }

    // Permission launcher
    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { isGranted ->
            hasAudioPermission = isGranted
            if (isGranted && callState is CallState.Idle) {
                android.util.Log.w("VoiceCallScreen", "📞 Permission granted, initiating call...")
                viewModel.initiateCall(destinationHash, profileCode)
            } else if (!isGranted) {
                android.util.Log.w("VoiceCallScreen", "📞 Permission denied, cannot make call")
            }
        }

    // Request permission and initiate/answer call when screen opens
    LaunchedEffect(destinationHash, autoAnswer) {
        android.util.Log.w("VoiceCallScreen", "📞 VoiceCallScreen opened! destHash=${destinationHash.take(16)}..., autoAnswer=$autoAnswer")
        android.util.Log.w("VoiceCallScreen", "📞 Current callState=$callState, hasAudioPermission=$hasAudioPermission")

        // Auto-answer incoming call from notification or IncomingCallScreen
        if (autoAnswer && callState is CallState.Incoming) {
            android.util.Log.w("VoiceCallScreen", "📞 Auto-answering incoming call (callState=$callState)...")
            viewModel.answerCall()
            return@LaunchedEffect
        }

        if (callState is CallState.Idle) {
            if (hasAudioPermission) {
                android.util.Log.w("VoiceCallScreen", "📞 Permission already granted, calling initiateCall()...")
                viewModel.initiateCall(destinationHash, profileCode)
            } else if (!permissionRequested) {
                android.util.Log.w("VoiceCallScreen", "📞 Requesting microphone permission...")
                permissionRequested = true
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        } else {
            android.util.Log.w("VoiceCallScreen", "📞 CallState is NOT Idle, NOT calling initiateCall()")
        }
    }

    // Handle call ended - navigate back
    LaunchedEffect(callState) {
        android.util.Log.w("VoiceCallScreen", "📞 callState changed to: $callState")
        when (callState) {
            is CallState.Ended,
            is CallState.Rejected,
            is CallState.Busy,
            -> {
                android.util.Log.w("VoiceCallScreen", "📞 Call ended/rejected/busy, navigating back in 1.5s...")
                // Small delay to show the end state
                kotlinx.coroutines.delay(1500)
                android.util.Log.w("VoiceCallScreen", "📞 Calling onEndCall()...")
                onEndCall()
            }
            else -> {}
        }
    }

    // The picker only exists for an established call; drop it if the call
    // stops being active (peer hung up, declined, ...) so the sheet does not
    // linger over the post-call state while the screen navigates away.
    LaunchedEffect(callState) {
        if (callState !is CallState.Active) {
            showProfileSheet = false
            showAudioSheet = false
        }
    }

    // Full-screen call UI
    FullScreenScreen(
        testTag = "voiceCallScreen",
        topContent = {
            // Top: Call Status
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = if (isShortWindow) 0.dp else 48.dp),
            ) {
                // Avatar placeholder — decorative, so it drops in a short window:
                // the top block is clipped to whatever the controls leave, and the
                // name and status are what identify the call.
                if (!isShortWindow) {
                    Box(
                        modifier =
                            Modifier
                                .size(120.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }

                // Peer name
                Text(
                    text = peerName ?: formatHash(destinationHash),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Call status or duration
                Text(
                    text =
                        when (callState) {
                            is CallState.Connecting -> stringResource(R.string.call_status_connecting_long)
                            is CallState.Ringing -> stringResource(R.string.call_status_ringing_long)
                            is CallState.Active ->
                                if (isHalfDuplex) {
                                    if (isPttActive) {
                                        stringResource(R.string.call_status_transmitting)
                                    } else {
                                        stringResource(R.string.call_status_listening)
                                    }
                                } else {
                                    viewModel.formatDuration(callDuration)
                                }
                            is CallState.Busy -> stringResource(R.string.call_status_line_busy)
                            is CallState.Rejected -> stringResource(R.string.call_status_call_rejected)
                            is CallState.Ended -> stringResource(R.string.call_status_call_ended)
                            else -> stringResource(R.string.call_status_calling_long)
                        },
                    style = MaterialTheme.typography.bodyLarge,
                    color =
                        if (isHalfDuplex && isPttActive && callState is CallState.Active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )

                // Show duration below PTT status when in half duplex
                if (isHalfDuplex && callState is CallState.Active) {
                    Text(
                        text = viewModel.formatDuration(callDuration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },

        centerContent = {
            // Center: PTT hold-to-talk button (only in half duplex during active
            // call; omitted in short windows — it cannot be kept whole beside
            // the controls)
            if (isHalfDuplex && callState is CallState.Active && !isShortWindow) {
                // The PTT button's release is signalled by the press handler's
                // onPttStateChanged(false) *after* tryAwaitRelease() returns. If a
                // remote mode negotiation flips HDX→FDX while PTT is held, this
                // branch removes the button and cancels the in-flight press
                // coroutine in tryAwaitRelease(), so that trailing release call is
                // skipped and the local/wire PTT transmit state stays latched
                // (returning to HDX would then show "Transmitting" with no live
                // press). Clear PTT on disposal so release is guaranteed however
                // the button leaves composition. Harmless on the normal path (the
                // press handler already released, or the call is ending) and in
                // full duplex (setPttActive is a no-op there).
                DisposableEffect(Unit) {
                    onDispose { viewModel.setPttActive(false) }
                }
                PttButton(
                    isActive = isPttActive,
                    onPttStateChanged = { active -> viewModel.setPttActive(active) },
                    modifier = Modifier.testTag("pttButton"),
                )
            }
        },
        bottomContent = {
            // Bottom: Control buttons. No `modifier.padding(bottom = …)` on this
            // Column: it collapses the weighted top block and floats the
            // controls above the bottom edge. Bottom clearance comes from the
            // inner Spacer below.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Secondary controls row (mute + ptt + speaker)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.padding(bottom = if (isShortWindow) 16.dp else 32.dp),
                ) {
                    // Mute button (disabled in half duplex since PTT controls transmit)
                    CallControlButton(
                        icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        label = if (isMuted) stringResource(R.string.call_unmute) else stringResource(R.string.call_mute),
                        isActive = isMuted,
                        onClick = { viewModel.toggleMute() },
                        enabled = callState is CallState.Active && !isHalfDuplex,
                        testTag = "muteButton",
                    )

                    // LXST call-mode cycle button (Call Mode Negotiation).
                    // Shows the active duplex mode abbreviation (FDX/HDX); tapping
                    // cycles to the other mode and signals it to the peer. In HDX
                    // the transmit is squelched and the PTT button becomes the
                    // transport. Disabled until a call is established
                    // (switchMode is a no-op otherwise).
                    CallControlButton(
                        icon = Icons.Default.SwapVert,
                        label = (callMode ?: "FDX").uppercase(),
                        isActive = isHalfDuplex,
                        onClick = { viewModel.cycleMode() },
                        enabled = callState is CallState.Active,
                        testTag = "modeCycleButton",
                    )

                    // Audio output control: opens a device picker instead of
                    // toggling earpiece/speaker, so Bluetooth, wired and (on
                    // Android 14+) hearing-aid/LE-audio routes are choosable.
                    // The label follows the active route; tapping refreshes the
                    // snapshot so a headset connected mid-call appears.
                    CallControlButton(
                        icon = activeAudioRoute?.let { callAudioRouteIcon(it.type) } ?: Icons.Default.VolumeUp,
                        label = activeAudioRoute?.let { callAudioRouteShortLabel(it) } ?: stringResource(R.string.call_audio_control),
                        contentDescription = stringResource(R.string.call_audio_control_content_description),
                        isActive = activeAudioRoute != null,
                        onClick = {
                            viewModel.refreshAudioRoutes()
                            showAudioSheet = true
                        },
                        enabled = callState is CallState.Active,
                        testTag = "audioRouteButton",
                    )

                    // LXST audio profile control (Profile Negotiation).
                    // Opens the profile picker instead of cycling: one
                    // deliberate tap to open, one tap on a row to switch, and
                    // the exact codec is chosen directly. Disabled until a
                    // call is established (switchProfile is a no-op
                    // otherwise); the label carries the active profile's
                    // LXST abbreviation, falling back to "Audio" until the
                    // backend reports one.
                    CallControlButton(
                        icon = Icons.Default.AudioFile,
                        label = activeProfile?.abbreviation ?: stringResource(R.string.call_profile_control),
                        contentDescription = stringResource(R.string.call_profile_control_content_description),
                        isActive = false,
                        onClick = { showProfileSheet = true },
                        enabled = callState is CallState.Active,
                        testTag = "profileButton",
                    )
                }

                // End call button
                FilledIconButton(
                    onClick = { viewModel.endCall() },
                    modifier =
                        Modifier
                            .size(72.dp)
                            .testTag("endCallButton"),
                    colors =
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                        ),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Default.CallEnd,
                        contentDescription = stringResource(R.string.call_end_call_content_description),
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.onError,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.call_end_call),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(if (isShortWindow) 16.dp else 48.dp))
            }
        },
        overlayContent = {
            if (showAudioSheet) {
                CallAudioRouteSheet(
                    routes = audioRoutes,
                    onRouteSelected = { deviceId ->
                        showAudioSheet = false
                        viewModel.selectAudioRoute(deviceId)
                    },
                    onDismiss = { showAudioSheet = false },
                )
            }

            if (showProfileSheet) {
                CallProfileSheet(
                    activeProfileCode = activeProfileCode,
                    onProfileSelected = { profile ->
                        showProfileSheet = false
                        viewModel.switchProfile(profile)
                    },
                    onDismiss = { showProfileSheet = false },
                )
            }
        },
    )
}

/**
 * Hold-to-talk button for PTT mode.
 *
 * Press and hold to transmit, release to listen.
 * Visual feedback: scales up and changes color when active.
 */
@Composable
private fun PttButton(
    isActive: Boolean,
    onPttStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.1f else 1.0f,
        animationSpec = tween(durationMillis = 100),
        label = "ptt_scale",
    )

    val backgroundColor by animateColorAsState(
        targetValue =
            if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        animationSpec = tween(durationMillis = 100),
        label = "ptt_bg",
    )

    val contentColor by animateColorAsState(
        targetValue =
            if (isActive) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        animationSpec = tween(durationMillis = 100),
        label = "ptt_content",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(140.dp)
                .scale(scale)
                .clip(CircleShape)
                .background(backgroundColor)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            onPttStateChanged(true)
                            tryAwaitRelease()
                            onPttStateChanged(false)
                        },
                    )
                },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = if (isActive) stringResource(R.string.call_status_transmitting) else stringResource(R.string.call_hold_to_talk),
                modifier = Modifier.size(48.dp),
                tint = contentColor,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isActive) stringResource(R.string.call_talking) else stringResource(R.string.call_hold_talk_multiline),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CallControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    testTag: String = "",
    contentDescription: String = label,
) {
    val backgroundColor by animateColorAsState(
        targetValue =
            if (isActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        animationSpec = tween(durationMillis = 200),
        label = "button_bg",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FilledTonalIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier =
                Modifier
                    .size(56.dp)
                    .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
            colors =
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = backgroundColor,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                ),
            shape = CircleShape,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(24.dp),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color =
                if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
            // Keep one long device name from widening the control and pushing
            // its neighbours off the row.
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 64.dp),
        )
    }
}

private fun formatHash(hash: String): String =
    if (hash.length > 12) {
        "${hash.take(6)}...${hash.takeLast(6)}"
    } else {
        hash
    }
