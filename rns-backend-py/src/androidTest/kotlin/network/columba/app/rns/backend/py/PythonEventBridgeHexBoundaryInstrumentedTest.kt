package network.columba.app.rns.backend.py

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.ReticulumConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PythonEventBridgeHexBoundaryInstrumentedTest {
    @Test
    fun realChaquopyCallbackCarriesSnapshotBytesToKotlinModel() =
        runBlocking {
            withRuntime { runtime, bridge, _ ->
                val announce = collectOne(bridge)
                execPython(runtime, SNAPSHOT_ANNOUNCE)
                val event = withTimeout(10_000) { announce.await() }.single()
                assertExpectedSnapshotEvent(event)
            }
        }

    @Test
    fun realChaquopyMutationOfSourceBuffersDoesNotChangeEmittedPayload() =
        runBlocking {
            withRuntime { runtime, bridge, _ ->
                val announce = collectOne(bridge)
                execPython(runtime, MUTATED_ANNOUNCE)
                val event = withTimeout(10_000) { announce.await() }.single()
                assertExpectedSnapshotEvent(event)
            }
        }

    @Test
    fun realChaquopyMalformedAnnounceDoesNotBlockFollowingValidPayload() =
        runBlocking {
            withRuntime { runtime, bridge, _ ->
                val announce = collectOne(bridge)
                execPython(runtime, MALFORMED_THEN_VALID_ANNOUNCE)
                val event = withTimeout(10_000) { announce.await() }.single()
                assertExpectedSnapshotEvent(event)
            }
        }

    @Test
    fun realChaquopyRestartKeepsNewAnnounceDispatchDelivering() =
        runBlocking {
            withRuntime { runtime, bridge, config ->
                val firstAnnounce = collectOne(bridge)
                execPython(runtime, SNAPSHOT_ANNOUNCE)
                val firstEvent = withTimeout(10_000) { firstAnnounce.await() }.single()
                assertExpectedSnapshotEvent(firstEvent)

                runtime.stop()
                assertFalse(runtime.isRunning)
                runtime.start(config)
                val restartedBridge = PythonEventBridge()
                runtime.wireEventBridge(
                    restartedBridge.onAnnounce,
                    restartedBridge.onPacket,
                    restartedBridge.onLinkEvent,
                    restartedBridge.onLxmfDelivery,
                    restartedBridge.onLxmfFailure,
                )
                val secondAnnounce = collectOne(restartedBridge)
                execPython(runtime, SNAPSHOT_ANNOUNCE)
                val secondEvent = withTimeout(10_000) { secondAnnounce.await() }.single()
                assertExpectedSnapshotEvent(secondEvent)
            }
        }

    @Test
    fun realChaquopyQueueSaturationShedsWithoutBlockingProducer() =
        runBlocking {
            withRuntime(
                onAnnounce = { bridge ->
                    PyEventCallback { payload ->
                        Thread.sleep(120)
                        bridge.onAnnounce.onEvent(payload)
                    }
                },
            ) { runtime, bridge, _ ->
                val announces =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        withTimeout(10_000) { bridge.announces.take(2).toList() }
                    }
                execPython(runtime, SATURATED_ANNOUNCE)
                val events = withTimeout(10_000) { announces.await() }
                assertEquals(2, events.size)
                events.forEach { assertExpectedSnapshotEvent(it) }
            }
        }

    private fun collectOne(bridge: PythonEventBridge): kotlinx.coroutines.Deferred<List<AnnounceEvent>> =
        kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(10_000) { bridge.announces.take(1).toList() }
        }

    private suspend fun execPython(
        runtime: PythonRnsRuntime,
        code: String,
    ) {
        withContext(Dispatchers.IO) {
            val scope = runtime.python.builtins.callAttr("dict")
            runtime.python.builtins.callAttr("exec", code.trimIndent(), scope)
        }
    }

    private suspend fun withRuntime(
        onAnnounce: (PythonEventBridge) -> PyEventCallback = { it.onAnnounce },
        block: suspend (PythonRnsRuntime, PythonEventBridge, ReticulumConfig) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = File(context.cacheDir, "hex-boundary-${UUID.randomUUID()}")
        check(storage.mkdirs())
        val runtime = PythonRnsRuntime(context)
        val config =
            ReticulumConfig(
                storagePath = storage.absolutePath,
                enabledInterfaces = emptyList(),
                preferOwnInstance = true,
                enableTransport = false,
            )
        val bridge = PythonEventBridge()
        try {
            runtime.start(config)
            runtime.wireEventBridge(
                onAnnounce(bridge),
                bridge.onPacket,
                bridge.onLinkEvent,
                bridge.onLxmfDelivery,
                bridge.onLxmfFailure,
            )
            block(runtime, bridge, config)
        } finally {
            runtime.stop()
            storage.deleteRecursively()
        }
    }

    private fun assertExpectedSnapshotEvent(event: AnnounceEvent) {
        assertArrayEquals(expectedDestination(), event.destinationHash)
        assertArrayEquals(expectedIdentityHash(), event.identity.hash)
        assertArrayEquals(expectedPublicKey(), event.identity.publicKey)
        assertArrayEquals(expectedAppData(), event.appData)
        assertArrayEquals(expectedPacketHash(), event.announcePacketHash)
        assertEquals("lxmf.delivery", event.aspect)
        assertFalse(event.isPathResponse)
    }

    private fun expectedDestination() = ByteArray(32) { ((it * 5 + 1) % 256).toByte() }

    private fun expectedIdentityHash() = ByteArray(32) { it.toByte() }

    private fun expectedPublicKey() = ByteArray(64) { ((it * 7 + 3) % 256).toByte() }

    private fun expectedAppData() = ByteArray(16) { ((it * 11 + 2) % 256).toByte() }

    private fun expectedPacketHash() = ByteArray(32) { ((it * 13 + 4) % 256).toByte() }

    private companion object {
        val SNAPSHOT_ANNOUNCE =
            """
            import event_bridge

            class _AnnouncedIdentity:
                def __init__(self):
                    self.hash = bytes(range(32))
                    self._public_key = bytes((i * 7 + 3) % 256 for i in range(64))

                def get_public_key(self):
                    return self._public_key

            destination = bytes((i * 5 + 1) % 256 for i in range(32))
            app_data = bytes((i * 11 + 2) % 256 for i in range(16))
            packet_hash = bytes((i * 13 + 4) % 256 for i in range(32))
            generation = event_bridge._announce_generation
            event_bridge._enqueue_announce(
                generation,
                "lxmf.delivery",
                destination,
                _AnnouncedIdentity(),
                app_data,
                packet_hash,
                False,
            )
            assert event_bridge._flush_announce_queue(5.0), "announce dispatch did not flush"
            """

        val MUTATED_ANNOUNCE =
            """
            import event_bridge

            class _AnnouncedIdentity:
                def __init__(self):
                    self.hash = bytearray(range(32))
                    self._public_key = bytearray((i * 7 + 3) % 256 for i in range(64))

                def get_public_key(self):
                    return self._public_key

            destination = bytearray((i * 5 + 1) % 256 for i in range(32))
            app_data = bytearray((i * 11 + 2) % 256 for i in range(16))
            packet_hash = bytearray((i * 13 + 4) % 256 for i in range(32))
            identity = _AnnouncedIdentity()
            generation = event_bridge._announce_generation
            event_bridge._enqueue_announce(
                generation,
                "lxmf.delivery",
                destination,
                identity,
                app_data,
                packet_hash,
                False,
            )
            destination[:] = b"\x44" * 32
            identity.hash[:] = b"\x55" * 32
            identity._public_key[:] = b"\x66" * 64
            app_data[:] = b"\x77" * 16
            packet_hash[:] = b"\x88" * 32
            assert event_bridge._flush_announce_queue(5.0), "announce dispatch did not flush"
            """

        val MALFORMED_THEN_VALID_ANNOUNCE =
            """
            import event_bridge

            class _AnnouncedIdentity:
                def __init__(self):
                    self.hash = bytes(range(32))
                    self._public_key = bytes((i * 7 + 3) % 256 for i in range(64))

                def get_public_key(self):
                    return self._public_key

            destination = bytes((i * 5 + 1) % 256 for i in range(32))
            app_data = bytes((i * 11 + 2) % 256 for i in range(16))
            packet_hash = bytes((i * 13 + 4) % 256 for i in range(32))
            identity = _AnnouncedIdentity()
            generation = event_bridge._announce_generation
            event_bridge._enqueue_announce(generation, "lxmf.delivery", object(), identity, app_data, packet_hash, False)
            event_bridge._enqueue_announce(
                generation,
                "lxmf.delivery",
                destination,
                identity,
                app_data,
                packet_hash,
                False,
            )
            assert event_bridge._flush_announce_queue(5.0), "announce dispatch did not flush"
            """

        val SATURATED_ANNOUNCE =
            """
            import event_bridge
            import time

            class _AnnouncedIdentity:
                def __init__(self):
                    self.hash = bytes(range(32))
                    self._public_key = bytes((i * 7 + 3) % 256 for i in range(64))

                def get_public_key(self):
                    return self._public_key

            destination = bytes((i * 5 + 1) % 256 for i in range(32))
            app_data = bytes((i * 11 + 2) % 256 for i in range(16))
            packet_hash = bytes((i * 13 + 4) % 256 for i in range(32))
            identity = _AnnouncedIdentity()
            previous_maxsize = event_bridge._announce_queue.maxsize
            event_bridge._announce_queue.maxsize = 1
            event_bridge._announce_dropped = 0
            generation = event_bridge._announce_generation
            try:
                event_bridge._enqueue_announce(generation, "lxmf.delivery", destination, identity, app_data, packet_hash, False)
                time.sleep(0.05)
                event_bridge._enqueue_announce(generation, "lxmf.delivery", destination, identity, app_data, packet_hash, False)
                event_bridge._enqueue_announce(generation, "lxmf.delivery", destination, identity, app_data, packet_hash, False)
                assert event_bridge._announce_dropped >= 1, "worker saturation did not shed announces"
                assert event_bridge._flush_announce_queue(5.0), "queue did not drain"
            finally:
                event_bridge._announce_queue.maxsize = previous_maxsize
            """
    }
}
