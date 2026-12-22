package network.columba.app.startup

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.service.ApplyCompletion
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.InterfaceConfigManager.GuardedApplyOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupConfigReconcilerTest {
    private fun callState(
        status: String,
        isActive: Boolean = false,
    ) = VoiceCallState(
        status = status,
        isActive = isActive,
        isMuted = false,
        remoteIdentity = null,
        profile = null,
    )

    private fun reconciler(
        applyingConfig: Boolean = false,
        expectedRevision: Long = 5L,
        currentRevision: Long = expectedRevision,
        callResult: Result<VoiceCallState> = Result.success(callState("idle")),
        propagationResult: Result<PropagationState> = Result.success(PropagationState.IDLE),
        transferResult: Result<Boolean> = Result.success(false),
        applyOutcome: GuardedApplyOutcome = GuardedApplyOutcome.APPLIED,
    ): Pair<StartupConfigReconciler, InterfaceConfigManager> {
        val configManager = mockk<InterfaceConfigManager>()
        val flagManager = mockk<ConfigApplyFlagManager>()
        val telephony = mockk<RnsTelephony>()
        val lxmf = mockk<RnsLxmf>()
        every { flagManager.isApplyingConfig() } returns applyingConfig
        every { configManager.currentApplyRevision() } returns currentRevision
        every { configManager.currentApplyCompletionSequence() } returns 0L
        coEvery { telephony.getCallState() } returns callResult
        every { telephony.callState } returns MutableStateFlow(CallState.Idle)
        coEvery { lxmf.getPropagationState() } returns propagationResult
        every { lxmf.propagationStateFlow } returns MutableSharedFlow()
        coEvery { lxmf.hasActiveTransfers() } returns transferResult
        every { lxmf.observeTransferProgress() } returns emptyFlow()
        every { lxmf.observeDeliveryStatus() } returns emptyFlow()
        every { configManager.applyCompletions } returns MutableSharedFlow()
        coEvery {
            configManager.applyInterfaceChangesIfAllowed(any(), any(), any())
        } coAnswers {
            val allowed = firstArg<suspend () -> Boolean>().invoke()
            if (allowed) applyOutcome else GuardedApplyOutcome.SKIPPED
        }

        val subject =
            StartupConfigReconciler(
                interfaceConfigManager = configManager,
                configApplyFlagManager = flagManager,
                rnsTelephony = telephony,
                rnsLxmf = lxmf,
            )
        return subject to configManager
    }

    @Test
    fun `idle session issues one guarded corrective apply`() =
        runTest {
            val (subject, configManager) = reconciler()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, subject.reconcile(expectedRevision = 5L))
            coVerify(exactly = 1) {
                configManager.applyInterfaceChangesIfAllowed(any(), any(), any())
            }
        }

    @Test
    fun `explicit apply in progress skips corrective apply`() =
        runTest {
            val (subject, configManager) = reconciler(applyingConfig = true)

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS, subject.reconcile(expectedRevision = 5L))
            coVerify(exactly = 1) {
                configManager.applyInterfaceChangesIfAllowed(any(), any(), any())
            }
        }

    @Test
    fun `newer apply revision skips corrective apply`() =
        runTest {
            val (subject, configManager) = reconciler(expectedRevision = 5L, currentRevision = 6L)

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_NEWER_APPLY, subject.reconcile(expectedRevision = 5L))
            coVerify(exactly = 1) {
                configManager.applyInterfaceChangesIfAllowed(any(), any(), any())
            }
        }

    @Test
    fun `active call skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(callResult = Result.success(callState("active", isActive = true)))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `connecting call skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(callResult = Result.success(callState("connecting")))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `unknown call state skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(callResult = Result.failure(RuntimeException("service unavailable")))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `in-progress propagation transfer skips corrective apply`() =
        runTest {
            val (subject, _) =
                reconciler(
                    propagationResult =
                        Result.success(
                            PropagationState(
                                PropagationState.STATE_RECEIVING,
                                "receiving",
                                progress = 0.5f,
                                messagesReceived = 0,
                            ),
                        ),
                )

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `unknown propagation transfer skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(propagationResult = Result.failure(RuntimeException("status unavailable")))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `active direct transfer skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(transferResult = Result.success(true))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `unknown direct transfer state skips corrective apply`() =
        runTest {
            val (subject, _) = reconciler(transferResult = Result.failure(RuntimeException("probe unavailable")))

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `completed propagation transfer allows corrective apply`() =
        runTest {
            val (subject, _) =
                reconciler(
                    propagationResult =
                        Result.success(
                            PropagationState(
                                PropagationState.STATE_COMPLETE,
                                "complete",
                                progress = 1f,
                                messagesReceived = 3,
                            ),
                        ),
                )

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `failed corrective apply reports failure`() =
        runTest {
            val (subject, _) = reconciler(applyOutcome = GuardedApplyOutcome.FAILED)

            assertEquals(StartupConfigReconciler.Outcome.FAILED, subject.reconcile(expectedRevision = 5L))
        }

    @Test
    fun `deferred correction applies once after active call ends and never restarts during call`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            var activeCall = true
            coEvery { telephony.getCallState() } coAnswers {
                Result.success(callState(if (activeCall) "active" else "idle", isActive = activeCall))
            }
            val callFlow = MutableStateFlow<CallState>(CallState.Active("remote-identity"))
            every { telephony.callState } returns callFlow
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            assertEquals(
                StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION,
                subject.reconcile(expectedRevision = 5L),
            )
            assertEquals("no restart while call active", 0, allowedApplies)

            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            activeCall = false
            callFlow.value = CallState.Ended
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one correction after call", 1, allowedApplies)
        }

    @Test
    fun `deferred correction skips when explicit apply installs newer config`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            var revision = 5L
            var completionSequence = 0L
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } answers { revision }
            every { configManager.currentApplyCompletionSequence() } answers { completionSequence }
            coEvery { telephony.getCallState() } returns Result.success(callState("active", isActive = true))
            val callFlow = MutableStateFlow<CallState>(CallState.Active("remote-identity"))
            every { telephony.callState } returns callFlow
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            val completionFlow = MutableSharedFlow<ApplyCompletion>(extraBufferCapacity = 16)
            every { configManager.applyCompletions } returns completionFlow
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            assertEquals(
                StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION,
                subject.reconcile(expectedRevision = 5L),
            )
            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            revision = 6L
            completionSequence = 1L
            completionFlow.tryEmit(ApplyCompletion(revision = 6L, success = true, sequence = 1L))
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_NEWER_APPLY, deferred.await())
            assertEquals("explicit apply owns config; no corrective restart", 0, allowedApplies)
        }

    @Test
    fun `deferred correction reconsidered after direct transfer completes`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            coEvery { telephony.getCallState() } returns Result.success(callState("idle"))
            every { telephony.callState } returns MutableStateFlow(CallState.Idle)
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            var transferActive = true
            coEvery { lxmf.hasActiveTransfers() } coAnswers { Result.success(transferActive) }
            val transferFlow = MutableSharedFlow<TransferProgressUpdate>(extraBufferCapacity = 16)
            every { lxmf.observeTransferProgress() } returns transferFlow
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) GuardedApplyOutcome.APPLIED else GuardedApplyOutcome.SKIPPED
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            assertEquals(
                StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION,
                subject.reconcile(expectedRevision = 5L),
            )
            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            transferActive = false
            transferFlow.tryEmit(
                TransferProgressUpdate(
                    transferId = "resource-hash",
                    direction = Direction.OUT,
                    progress = 1f,
                    phase = TransferPhase.COMPLETE,
                ),
            )
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
        }

    @Test
    fun `deferred correction applies once after explicit apply in progress fails`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            var applying = true
            var completionSequence = 0L
            every { flagManager.isApplyingConfig() } answers { applying }
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } answers { completionSequence }
            coEvery { telephony.getCallState() } returns Result.success(callState("idle"))
            every { telephony.callState } returns MutableStateFlow(CallState.Idle)
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            val completionFlow = MutableSharedFlow<ApplyCompletion>(replay = 1, extraBufferCapacity = 16)
            every { configManager.applyCompletions } returns completionFlow
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            assertEquals(
                StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS,
                subject.reconcile(expectedRevision = 5L),
            )
            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            assertEquals("explicit apply still owns the restart", 0, allowedApplies)

            applying = false
            completionSequence = 1L
            completionFlow.tryEmit(ApplyCompletion(revision = 5L, success = false, sequence = 1L))
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one corrective apply after explicit apply fails", 1, allowedApplies)
        }

    @Test
    fun `deferred correction catches call ending right after active probe`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()

            val callFlow = MutableStateFlow<CallState>(CallState.Active("remote-identity"))
            every { telephony.callState } returns callFlow
            var probes = 0
            coEvery { telephony.getCallState() } coAnswers {
                // First probe reports active, but the call ends before the
                // next reconcile subscription would have started in the old order.
                probes++
                if (probes == 1) {
                    callFlow.value = CallState.Ended
                    Result.success(callState("active", isActive = true))
                } else {
                    Result.success(callState("idle", isActive = false))
                }
            }
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one correction after missed call ending", 1, allowedApplies)
        }

    @Test
    fun `repeated idle propagation status reads do not exhaust deferred retries`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L

            val callFlow = MutableStateFlow<CallState>(CallState.Active("remote-identity"))
            every { telephony.callState } returns callFlow
            coEvery { telephony.getCallState() } coAnswers {
                val live = callFlow.value is CallState.Active
                Result.success(callState(if (live) "active" else "idle", isActive = live))
            }

            // Mirrors PythonRnsLxmf.getPropagationState(): every status read emits
            // the current idle snapshot into propagationStateFlow.
            val propagationFlow =
                MutableSharedFlow<PropagationState>(replay = 1, extraBufferCapacity = 16)
            propagationFlow.tryEmit(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns propagationFlow
            coEvery { lxmf.getPropagationState() } coAnswers {
                propagationFlow.tryEmit(PropagationState.IDLE)
                Result.success(PropagationState.IDLE)
            }
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()

            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            assertFalse("deferred correction must keep waiting for the call to end", deferred.isCompleted)
            assertEquals("no restart while call active", 0, allowedApplies)

            callFlow.value = CallState.Ended
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one corrective apply after call ends", 1, allowedApplies)
        }

    @Test
    fun `first propagation completion without observed active state is not discarded`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            coEvery { telephony.getCallState() } returns Result.success(callState("idle"))
            every { telephony.callState } returns MutableStateFlow(CallState.Idle)

            val propagationActiveState =
                PropagationState(
                    state = PropagationState.STATE_RECEIVING,
                    stateName = "receiving",
                    progress = 0.5f,
                    messagesReceived = 0,
                )
            val propagationCompleteState =
                PropagationState(
                    state = PropagationState.STATE_COMPLETE,
                    stateName = "complete",
                    progress = 1f,
                    messagesReceived = 3,
                )
            val propagationFlow =
                MutableSharedFlow<PropagationState>(replay = 1, extraBufferCapacity = 16)
            propagationFlow.tryEmit(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns propagationFlow
            var propagationActive = true
            coEvery { lxmf.getPropagationState() } coAnswers {
                Result.success(if (propagationActive) propagationActiveState else propagationCompleteState)
            }
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()

            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            val deferred = async { subject.reconcileDeferred(expectedRevision = 5L) }
            runCurrent()
            assertFalse("deferred correction must wait while propagation is active", deferred.isCompleted)

            // Kotlin getPropagationState() reports active without publishing; the
            // poll emits only the completed state after the transfer finishes.
            propagationActive = false
            propagationFlow.tryEmit(propagationCompleteState)
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one corrective apply after propagation completes", 1, allowedApplies)
        }

    @Test
    fun `deferred correction retries when transfer completion flow is empty`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            coEvery { telephony.getCallState() } returns Result.success(callState("idle"))
            every { telephony.callState } returns MutableStateFlow(CallState.Idle)
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            var transferActive = true
            coEvery { lxmf.hasActiveTransfers() } coAnswers { Result.success(transferActive) }
            // Kotlin backend inherits the default empty progress flow; only
            // the one-shot probe sees the active-to-idle transition.
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            val deferred =
                async {
                    subject.reconcileDeferred(
                        expectedRevision = 5L,
                        retryIntervalMs = 5_000L,
                    )
                }
            runCurrent()
            assertFalse("deferred correction must wait while transfer is active", deferred.isCompleted)
            assertEquals("no restart while transfer active", 0, allowedApplies)

            transferActive = false
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, deferred.await())
            assertEquals("exactly one corrective apply after bounded retry", 1, allowedApplies)
        }

    @Test
    fun `deferred correction stops after bounded retries when transfer never clears`() =
        runTest {
            val configManager = mockk<InterfaceConfigManager>()
            val flagManager = mockk<ConfigApplyFlagManager>()
            val telephony = mockk<RnsTelephony>()
            val lxmf = mockk<RnsLxmf>()
            every { flagManager.isApplyingConfig() } returns false
            every { configManager.currentApplyRevision() } returns 5L
            every { configManager.currentApplyCompletionSequence() } returns 0L
            coEvery { telephony.getCallState() } returns Result.success(callState("idle"))
            every { telephony.callState } returns MutableStateFlow(CallState.Idle)
            coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
            every { lxmf.propagationStateFlow } returns MutableSharedFlow()
            coEvery { lxmf.hasActiveTransfers() } returns Result.success(true)
            every { lxmf.observeTransferProgress() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { configManager.applyCompletions } returns MutableSharedFlow<ApplyCompletion>()
            var allowedApplies = 0
            coEvery { configManager.applyInterfaceChangesIfAllowed(any(), any(), any()) } coAnswers {
                val allowed = firstArg<suspend () -> Boolean>().invoke()
                if (allowed) {
                    allowedApplies++
                    GuardedApplyOutcome.APPLIED
                } else {
                    GuardedApplyOutcome.SKIPPED
                }
            }
            val subject =
                StartupConfigReconciler(
                    interfaceConfigManager = configManager,
                    configApplyFlagManager = flagManager,
                    rnsTelephony = telephony,
                    rnsLxmf = lxmf,
                )

            val deferred =
                async {
                    subject.reconcileDeferred(
                        expectedRevision = 5L,
                        maxAttempts = 3,
                        retryIntervalMs = 1_000L,
                    )
                }
            advanceUntilIdle()

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, deferred.await())
            assertTrue("bounded retries must not wait indefinitely", deferred.isCompleted)
            coVerify(exactly = 4) { lxmf.hasActiveTransfers() }
            assertEquals("no restart while transfer stays active", 0, allowedApplies)
        }
}
