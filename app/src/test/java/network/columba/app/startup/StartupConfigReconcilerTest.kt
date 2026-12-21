package network.columba.app.startup

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.InterfaceConfigManager.GuardedApplyOutcome
import org.junit.Assert.assertEquals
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
        applyOutcome: GuardedApplyOutcome = GuardedApplyOutcome.APPLIED,
    ): Pair<StartupConfigReconciler, InterfaceConfigManager> {
        val configManager = mockk<InterfaceConfigManager>()
        val flagManager = mockk<ConfigApplyFlagManager>()
        val telephony = mockk<RnsTelephony>()
        val lxmf = mockk<RnsLxmf>()
        every { flagManager.isApplyingConfig() } returns applyingConfig
        every { configManager.currentApplyRevision() } returns currentRevision
        coEvery { telephony.getCallState() } returns callResult
        coEvery { lxmf.getPropagationState() } returns propagationResult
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
}
