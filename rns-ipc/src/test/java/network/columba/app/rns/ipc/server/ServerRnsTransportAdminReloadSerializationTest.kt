package network.columba.app.rns.ipc.server

import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.ipc.callback.IRnsResultCallback
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression test for the review P1 "Reloads can save stale settings": the
 * reload request and the restart-snapshot update it drives must run as one
 * serialized unit. Two concurrent requests applied A then B but saved B then A
 * would make a later service restart restore the stale list A and resurrect
 * interfaces the user just disabled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ServerRnsTransportAdminReloadSerializationTest {

    private class FakeResultCallback : IRnsResultCallback.Stub() {
        var succeeded = false
        override fun onSuccess(result: Bundle?) {
            succeeded = true
        }

        override fun onError(error: RnsError?) {
            throw AssertionError("unexpected reload failure: $error")
        }
    }

    /** Records call order; the first reload blocks until released. */
    private class RecordingImpl : RnsTransportAdmin {
        val events = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) {
            events += "impl:${configs.first().name}"
            gate?.await()
        }

        override val interfaceStatusChanged: SharedFlow<Unit> get() = throw UnsupportedOperationException()
        override val bleConnectionsFlow: SharedFlow<String> get() = throw UnsupportedOperationException()
        override val debugInfoFlow: SharedFlow<String> get() = throw UnsupportedOperationException()
        override val interfaceStatusFlow: SharedFlow<String> get() = throw UnsupportedOperationException()
        override val reactionReceivedFlow: SharedFlow<String> get() = throw UnsupportedOperationException()

        override fun setBatteryProfile(profile: BatteryProfile) = throw UnsupportedOperationException()
        override suspend fun setDiscoveryEnabled(enabled: Boolean) = throw UnsupportedOperationException()
        override suspend fun setAutoconnectLimit(count: Int) = throw UnsupportedOperationException()
        override suspend fun setAutoconnectIfacOnly(enabled: Boolean) = throw UnsupportedOperationException()
        override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> =
            throw UnsupportedOperationException()

        override suspend fun isDiscoveryEnabled(): Boolean = throw UnsupportedOperationException()
        override suspend fun getAutoconnectedEndpoints(): Set<String> =
            throw UnsupportedOperationException()

        override suspend fun isSharedInstanceAvailable(): Boolean = throw UnsupportedOperationException()
        override suspend fun isHostingSharedInstance(): Boolean = throw UnsupportedOperationException()
        override suspend fun getSharedInstanceAccessConfig(): String? = throw UnsupportedOperationException()
        override suspend fun getDebugInfo(): Map<String, Any> = throw UnsupportedOperationException()
        override suspend fun getFailedInterfaces(): List<FailedInterface> =
            throw UnsupportedOperationException()

        override suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>? =
            throw UnsupportedOperationException()

        override suspend fun reconnectRNodeInterface() = throw UnsupportedOperationException()
        override fun getRNodeRssi(): Int = throw UnsupportedOperationException()
        override suspend fun getRNodeBattery(): Int = throw UnsupportedOperationException()
        override fun getBleConnectionDetails(): String = throw UnsupportedOperationException()
    }

    @Test
    fun `concurrent reloads keep impl and snapshot update in the same order`() = runTest {
        val impl = RecordingImpl()
        val snapshots = mutableListOf<String>()
        val admin = ServerRnsTransportAdmin(
            impl = impl,
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            onInterfacesReloaded = { configs -> snapshots += configs.first().name },
        )

        val configA = InterfaceConfig.TCPClient(
            name = "a",
            enabled = true,
            targetHost = "10.0.0.1",
            targetPort = 4242,
        )
        val configB = configA.copy(name = "b", targetHost = "10.0.0.2")
        impl.gate = CompletableDeferred()

        val cbA = FakeResultCallback()
        val cbB = FakeResultCallback()
        admin.reloadInterfaces(mutableListOf(configA), cbA)
        admin.reloadInterfaces(mutableListOf(configB), cbB)
        advanceUntilIdle()

        // A holds the serialized section; B must not even start its impl call.
        assertEquals(listOf("impl:a"), impl.events)
        assertEquals(emptyList<String>(), snapshots)

        impl.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(true, cbA.succeeded)
        assertEquals(true, cbB.succeeded)
        // impl:a → save:a → impl:b → save:b, never interleaved.
        assertEquals(listOf("impl:a", "impl:b"), impl.events)
        assertEquals(listOf("a", "b"), snapshots)
    }
}
