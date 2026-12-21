package network.columba.app.startup

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.service.InterfaceConfigManager
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupConfigReconcilerTest {
    private fun reconciler(
        applyingConfig: Boolean,
        callState: CallState,
        propagationState: PropagationState?,
        applyResult: Result<Unit> = Result.success(Unit),
    ): Pair<StartupConfigReconciler, InterfaceConfigManager> {
        val configManager = mockk<InterfaceConfigManager>()
        val flagManager = mockk<ConfigApplyFlagManager>()
        val telephony = mockk<RnsTelephony>()
        val lxmf = mockk<RnsLxmf>()
        every { flagManager.isApplyingConfig() } returns applyingConfig
        every { telephony.callState } returns MutableStateFlow(callState)
        coEvery { lxmf.getPropagationState() } returns
            if (propagationState == null) {
                Result.failure(RuntimeException("unavailable"))
            } else {
                Result.success(propagationState)
            }
        coEvery { configManager.applyInterfaceChanges() } returns applyResult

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
    fun `idle session issues one corrective apply`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = false,
                    callState = CallState.Idle,
                    propagationState = PropagationState.IDLE,
                )

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, subject.reconcile())
            coVerify(exactly = 1) { configManager.applyInterfaceChanges() }
        }

    @Test
    fun `explicit apply in progress skips corrective apply`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = true,
                    callState = CallState.Idle,
                    propagationState = PropagationState.IDLE,
                )

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS, subject.reconcile())
            coVerify(exactly = 0) { configManager.applyInterfaceChanges() }
        }

    @Test
    fun `active call skips corrective apply`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = false,
                    callState = CallState.Active("peer"),
                    propagationState = PropagationState.IDLE,
                )

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile())
            coVerify(exactly = 0) { configManager.applyInterfaceChanges() }
        }

    @Test
    fun `in-progress propagation transfer skips corrective apply`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = false,
                    callState = CallState.Idle,
                    propagationState =
                        PropagationState(
                            PropagationState.STATE_RECEIVING,
                            "receiving",
                            progress = 0.5f,
                            messagesReceived = 0,
                        ),
                )

            assertEquals(StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION, subject.reconcile())
            coVerify(exactly = 0) { configManager.applyInterfaceChanges() }
        }

    @Test
    fun `completed propagation transfer allows corrective apply`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = false,
                    callState = CallState.Idle,
                    propagationState =
                        PropagationState(
                            PropagationState.STATE_COMPLETE,
                            "complete",
                            progress = 1f,
                            messagesReceived = 3,
                        ),
                )

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, subject.reconcile())
            coVerify(exactly = 1) { configManager.applyInterfaceChanges() }
        }

    @Test
    fun `failed corrective apply reports failure`() =
        runTest {
            val (subject, configManager) =
                reconciler(
                    applyingConfig = false,
                    callState = CallState.Idle,
                    propagationState = PropagationState.IDLE,
                    applyResult = Result.failure(RuntimeException("restart failed")),
                )

            assertEquals(StartupConfigReconciler.Outcome.FAILED, subject.reconcile())
            coVerify(exactly = 1) { configManager.applyInterfaceChanges() }
        }
}
