package network.columba.app.rns.ipc

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsNomadnet
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.ConversationLinkResult
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Destination
import network.columba.app.rns.api.model.DestinationType
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.Link
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LinkSpeedProbeResult
import network.columba.app.rns.api.model.LinkStatus
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.NomadnetLinkStats
import network.columba.app.rns.api.model.NomadnetPageResult
import network.columba.app.rns.api.model.PacketReceipt
import network.columba.app.rns.api.model.PacketType
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.model.ReceivedPacket
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.rns.api.model.VoiceCallState
import kotlinx.coroutines.flow.Flow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * End-to-end round-trip tests through the AIDL Stub for the `:rns-ipc`
 * client/server adapter pair. Uses an in-process [RnsBackendServer] stub
 * wrapping a controllable fake [RnsBackend], paired with a
 * [RnsBackendClient] consuming it via `IRnsBackend.Stub` directly. No real
 * binder / serialization happens — but the AIDL-generated callback
 * dispatch, Bundle marshalling, and Parcel CREATOR resolution all do, which
 * is the part of the wire the round-trip exercises.
 *
 * Runs under Robolectric so framework classes (Bundle, Parcel) are
 * available; the test dispatcher pins coroutine scheduling so we can assert
 * on stable state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RnsBackendIpcRoundTripTest {
    private lateinit var fake: FakeRnsBackend

    // Scratch dir for ClientRnsLxmf's out-of-band attachment PFD staging.
    private lateinit var attachmentCacheDir: java.io.File

    @Before
    fun setUp() {
        fake = FakeRnsBackend()
        attachmentCacheDir = java.nio.file.Files.createTempDirectory("rns-ipc-attach-test").toFile()
    }

    @After
    fun tearDown() {
        attachmentCacheDir.deleteRecursively()
    }

    @Test
    fun `suspend Result-Unit hangupCall round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.hangupCall()
        advanceUntilIdle()

        assertEquals(1, fake.telephony.hangupCount)
    }

    @Test
    fun `nullable shared instance access config round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        val expected = "[reticulum]\n  share_instance = yes\n  rpc_key = 00ff\n"
        fake.transportAdminFake.sharedInstanceAccessConfig = expected

        assertEquals(expected, client.transportAdmin.getSharedInstanceAccessConfig())

        fake.transportAdminFake.sharedInstanceAccessConfig = null
        assertEquals(null, client.transportAdmin.getSharedInstanceAccessConfig())
    }

    @Test
    fun `rnodeBattery round-trips a live value through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        fake.transportAdminFake.batteryResult = 82

        assertEquals(82, client.transportAdmin.getRNodeBattery())
    }

    @Test
    fun `rnodeBattery round-trips the absent sentinel through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        fake.transportAdminFake.batteryResult = -1

        assertEquals(-1, client.transportAdmin.getRNodeBattery())
    }

    @Test
    fun `hasActiveTransfers round-trips booleans through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        fake.lxmf.activeTransfersResult = Result.success(true)
        assertEquals(true, client.lxmf.hasActiveTransfers().getOrNull())

        fake.lxmf.activeTransfersResult = Result.success(false)
        assertEquals(false, client.lxmf.hasActiveTransfers().getOrNull())
    }

    @Test
    fun `delivery attempt identity round-trips through advisory IPC`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        val expected = DeliveryStatusUpdate("message", DeliveryStatus.DELIVERED, 123L, "identity-a")

        client.lxmf.observeDeliveryStatus().test {
            runCurrent()
            fake.lxmf.deliveryStatus.emit(expected)
            runCurrent()
            assertEquals(expected, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `identity import success map round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        val keyData = ByteArray(64) { it.toByte() }
        val publicKey = ByteArray(64) { (it + 1).toByte() }
        fake.core.nextImportResult =
            mapOf(
                "success" to true,
                "identity_hash" to "bab3608daf86147268c8ef9bf62c0e08",
                "destination_hash" to "73908a7266dd03521b47f2473f38481b",
                "display_name" to "Anonymous Peer",
                "public_key" to publicKey,
                "key_data" to keyData,
                "file_path" to "",
            )

        val result = client.core.importIdentityFile(keyData, "Anonymous Peer")
        advanceUntilIdle()

        assertEquals(true, result["success"])
        assertEquals("bab3608daf86147268c8ef9bf62c0e08", result["identity_hash"])
        assertEquals("73908a7266dd03521b47f2473f38481b", result["destination_hash"])
        assertArrayEquals(keyData, result["key_data"] as ByteArray)
        assertArrayEquals(publicKey, result["public_key"] as ByteArray)
    }

    @Test
    fun `identity import error map round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        fake.core.nextImportResult =
            mapOf(
                "success" to false,
                "error" to "Invalid identity data",
            )

        val result = client.core.importIdentityFile(ByteArray(64), "Anonymous Peer")
        advanceUntilIdle()

        assertEquals(false, result["success"])
        assertEquals("Invalid identity data", result["error"])
    }

    @Test
    fun `suspend Result-VoiceCallState getCallState marshals the payload`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val state = VoiceCallState(
            status = "RINGING",
            isActive = false,
            isMuted = false,
            remoteIdentity = "abc123",
            profile = "lxst-0x10",
        )
        fake.telephony.nextCallState = Result.success(state)

        val result = client.telephony.getCallState()
        advanceUntilIdle()

        assertTrue("expected Result.success, was $result", result.isSuccess)
        assertEquals(state, result.getOrThrow())
    }

    @Test
    fun `RnsError onError translates to RnsException on the client side`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        fake.telephony.nextCallState =
            Result.failure(RnsException(RnsError.CallStateInvalid(expected = "ESTABLISHED", actual = "IDLE")))

        val result = client.telephony.getCallState()
        advanceUntilIdle()

        assertTrue("expected Result.failure, was $result", result.isFailure)
        val err = (result.exceptionOrNull() as? RnsException)?.error
        assertTrue("error should be CallStateInvalid, was $err", err is RnsError.CallStateInvalid)
        err as RnsError.CallStateInvalid
        assertEquals("ESTABLISHED", err.expected)
        assertEquals("IDLE", err.actual)
    }

    @Test
    fun `Flow ReceivedMessage observeMessages relays emissions across the seam`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val message = ReceivedMessage(
            messageHash = "deadbeef",
            content = "hello",
            sourceHash = byteArrayOf(1, 2, 3),
            destinationHash = byteArrayOf(4, 5, 6),
            timestamp = 1_700_000_000L,
        )

        client.lxmf.observeMessages().test {
            advanceUntilIdle()
            fake.lxmf.incomingMessages.emit(message)
            advanceUntilIdle()
            assertEquals(message, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reloadInterfacesForNetwork reports token and attempt start and finish callbacks around backend reload`() =
        runTest {
            val token = "network-token-ipc"
            val attemptId = 101L
            val events = mutableListOf<String>()
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skipped:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            client.transportAdmin.reloadInterfacesForNetwork(emptyList(), token, attemptId)
            advanceUntilIdle()

            assertEquals(1, fake.transportAdminFake.reloadCalls)
            assertEquals(listOf("start:$token:$attemptId", "finish:$token:$attemptId"), events)
        }

    @Test
    fun `newer network reload waits for older reload and applies interfaces last`() =
        runTest {
            val token = "network-token-order"
            val oldConfig =
                InterfaceConfig.TCPClient(
                    name = "old",
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )
            val newConfig =
                InterfaceConfig.TCPClient(
                    name = "new",
                    targetHost = "10.0.0.2",
                    targetPort = 4242,
                )
            val events = mutableListOf<String>()
            val appliedNames = mutableListOf<String>()
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            fake.transportAdminFake.reloadBehavior = { configs ->
                val name = configs.single().name
                appliedNames += name
                if (name == "old") {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                }
            }
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skip:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            val first = async {
                client.transportAdmin.reloadInterfacesForNetwork(listOf(oldConfig), token, 1L)
            }
            advanceUntilIdle()
            assertTrue(firstStarted.isCompleted)

            val second = async {
                client.transportAdmin.reloadInterfacesForNetwork(listOf(newConfig), token, 2L)
            }
            advanceUntilIdle()
            assertEquals("Newer reload must wait for the running older reload", listOf("old"), appliedNames)

            releaseFirst.complete(Unit)
            advanceUntilIdle()
            first.await()
            second.await()

            assertEquals(listOf("old", "new"), appliedNames)
            assertEquals(
                listOf(
                    "start:$token:1",
                    "skip:$token:1:true",
                    "finish:$token:1",
                    "start:$token:2",
                    "finish:$token:2",
                ),
                events,
            )
        }

    @Test
    fun `canceled skip drops late reload for the same attempt id`() =
        runTest {
            val token = "network-token-canceled-same-attempt"
            val appliedNames = mutableListOf<String>()
            val events = mutableListOf<String>()
            fake.transportAdminFake.reloadBehavior = { configs ->
                appliedNames += configs.single().name
            }
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skip:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            client.transportAdmin.notifyInterfaceReloadSkipped(
                token,
                1L,
                canceled = true,
            )
            advanceUntilIdle()
            client.transportAdmin.reloadInterfacesForNetwork(
                listOf(tcpConfig("stale")),
                token,
                1L,
            )
            advanceUntilIdle()

            assertEquals(emptyList<String>(), appliedNames)
            assertEquals(0, fake.transportAdminFake.reloadCalls)
            assertTrue(events.none { it.startsWith("start:") || it.startsWith("finish:") })
            assertTrue(events.contains("skip:$token:1:true"))
        }

    @Test
    fun `late older network reload attempt is dropped after newer attempt`() =
        runTest {
            val token = "network-token-stale"
            val oldConfig =
                InterfaceConfig.TCPClient(
                    name = "old",
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )
            val newConfig =
                InterfaceConfig.TCPClient(
                    name = "new",
                    targetHost = "10.0.0.2",
                    targetPort = 4242,
                )
            val events = mutableListOf<String>()
            val appliedNames = mutableListOf<String>()
            fake.transportAdminFake.reloadBehavior = { configs ->
                appliedNames += configs.single().name
            }
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skip:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            client.transportAdmin.reloadInterfacesForNetwork(listOf(newConfig), token, 2L)
            advanceUntilIdle()
            client.transportAdmin.reloadInterfacesForNetwork(listOf(oldConfig), token, 1L)
            advanceUntilIdle()

            assertEquals(listOf("new"), appliedNames)
            assertEquals(1, fake.transportAdminFake.reloadCalls)
            assertEquals(
                listOf(
                    "start:$token:2",
                    "finish:$token:2",
                    "skip:$token:1:true",
                ),
                events,
            )
        }

    @Test
    fun `normal skip does not discard an earlier pending reload`() =
        runTest {
            val wifiToken = "network-token-wifi-a"
            val replacementToken = "network-token-wifi-b"
            val wifiConfig =
                InterfaceConfig.TCPClient(
                    name = "wifi-a",
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )
            val events = mutableListOf<String>()
            val appliedNames = mutableListOf<String>()
            fake.transportAdminFake.reloadBehavior = { configs ->
                appliedNames += configs.single().name
            }
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skip:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            client.transportAdmin.notifyInterfaceReloadSkipped(
                replacementToken,
                2L,
                canceled = false,
            )
            advanceUntilIdle()
            client.transportAdmin.reloadInterfacesForNetwork(listOf(wifiConfig), wifiToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("wifi-a"), appliedNames)
            assertEquals(1, fake.transportAdminFake.reloadCalls)
            assertEquals(
                listOf(
                    "skip:$replacementToken:2:false",
                    "start:$wifiToken:1",
                    "finish:$wifiToken:1",
                ),
                events,
            )
        }

    @Test
    fun `error skip rejects queued older reload after failed transport change`() =
        runTest {
            val blockerToken = "network-token-blocker"
            val cellularToken = "network-token-cellular"
            val wifiToken = "network-token-wifi"
            val blockerConfig = tcpConfig("blocker")
            val cellularConfig = tcpConfig("cellular")
            val events = mutableListOf<String>()
            val appliedNames = mutableListOf<String>()
            val blockerStarted = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            fake.transportAdminFake.reloadBehavior = { configs ->
                val name = configs.single().name
                appliedNames += name
                if (name == "blocker") {
                    blockerStarted.complete(Unit)
                    releaseBlocker.await()
                }
            }
            val (client, _) =
                buildClientAndServer(
                    onReloadStarted = { eventToken, id ->
                        events.add("start:$eventToken:$id")
                    },
                    onReloadFinished = { eventToken, id ->
                        events.add("finish:$eventToken:$id")
                    },
                    onReloadSkipped = { eventToken, id, canceled, _ ->
                        events.add("skip:$eventToken:$id:$canceled")
                    },
                )
            advanceUntilIdle()

            val blocker = async {
                client.transportAdmin.reloadInterfacesForNetwork(
                    listOf(blockerConfig),
                    blockerToken,
                    1L,
                )
            }
            advanceUntilIdle()
            assertTrue(blockerStarted.isCompleted)

            val cellular = async {
                client.transportAdmin.reloadInterfacesForNetwork(
                    listOf(cellularConfig),
                    cellularToken,
                    2L,
                )
            }
            advanceUntilIdle()
            client.transportAdmin.notifyInterfaceReloadSkipped(
                cellularToken,
                2L,
                canceled = true,
            )
            client.transportAdmin.notifyInterfaceReloadSkipped(
                wifiToken,
                3L,
                error = true,
            )
            advanceUntilIdle()

            releaseBlocker.complete(Unit)
            advanceUntilIdle()
            blocker.await()
            cellular.await()

            assertEquals("Queued cellular reload must be dropped", listOf("blocker"), appliedNames)
            assertEquals(1, fake.transportAdminFake.reloadCalls)
            assertTrue(
                "Cellular reload must never start",
                events.none { it.startsWith("start:$cellularToken:") },
            )
            assertTrue(events.contains("skip:$cellularToken:2:true"))
            assertTrue(events.contains("skip:$wifiToken:3:false"))
        }

    @Test
    fun `notifyInterfaceReloadSkipped round-trips token, attempt id, canceled, and error flags`() =
        runTest {
            val token = "network-token-skipped"
            val attemptId = 202L
            val events = mutableListOf<String>()
            val (client, _) =
                buildClientAndServer(
                    onReloadSkipped = { eventToken, id, canceled, error ->
                        events.add("skipped:$eventToken:$id:$canceled:$error")
                    },
                )
            advanceUntilIdle()

            client.transportAdmin.notifyInterfaceReloadSkipped(token, attemptId)
            client.transportAdmin.notifyInterfaceReloadSkipped(token, attemptId, canceled = true)
            client.transportAdmin.notifyInterfaceReloadSkipped(token, attemptId, error = true)
            advanceUntilIdle()

            assertEquals(
                listOf(
                    "skipped:$token:$attemptId:false:false",
                    "skipped:$token:$attemptId:true:false",
                    "skipped:$token:$attemptId:false:true",
                ),
                events,
            )
        }

    @Test
    fun `notifyInterfaceReloadPending round-trips attempt id`() =
        runTest {
            val events = mutableListOf<Long>()
            val (client, _) =
                buildClientAndServer(
                    onReloadPending = { attemptId -> events.add(attemptId) },
                )
            advanceUntilIdle()

            client.transportAdmin.notifyInterfaceReloadPending(404L)
            advanceUntilIdle()

            assertEquals(listOf(404L), events)
        }

    @Test
    fun `interface status published before client setup is replayed across AIDL`() = runTest {
        val payload = """{"updates":{"Test RNode":true}}"""
        fake.transportAdminFake.emitInterfaceStatus(payload)

        val (client, _) = buildClientAndServer()

        client.transportAdmin.interfaceStatusFlow.test {
            assertEquals(payload, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `narrow interface snapshot list round-trips without debug diagnostics call`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        val expected =
            listOf(
                mapOf("name" to "mac", "online" to true, "rx_bytes" to 100L, "tx_bytes" to 50L),
                mapOf("name" to "tcp", "online" to false, "rx_bytes" to 0L, "tx_bytes" to 0L),
            )
        fake.transportAdminFake.snapshotResult = expected

        assertEquals(expected, client.transportAdmin.getInterfaceStatusSnapshot())
        assertEquals(1, fake.transportAdminFake.snapshotCalls)
        assertEquals(0, fake.transportAdminFake.debugInfoCalls)
    }

    @Test
    fun `interface stats optional rates and metadata round-trip across AIDL`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        val expected =
            mapOf(
                "online" to true,
                "rxb" to 100L,
                "txb" to 200L,
                "rxs" to 8000.0,
                "txs" to 0.0,
                "rx_rate_available" to true,
                "tx_rate_available" to false,
                "observed_at_ms" to 1234L,
                "hash" to "owner-hash",
            )
        fake.transportAdminFake.statsResult = expected

        assertEquals(expected, client.transportAdmin.getInterfaceStats("tcp"))
        assertEquals(1, fake.transportAdminFake.statsCalls)
    }

    @Test
    fun `snapshot flow is lazy, replays before setup, and stops upstream after unsubscribe`() =
        runTest {
            val payload = """{"interfaces":[{"name":"mac","online":true}]}"""
            fake.transportAdminFake.emitInterfaceStatusSnapshot(payload)

            val (client, _) = buildClientAndServer()
            advanceUntilIdle()
            assertEquals(0, fake.transportAdminFake.snapshotSubscriptions())

            client.transportAdmin.interfaceStatusSnapshotFlow.test {
                assertEquals(payload, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            advanceTimeBy(6_000)
            advanceUntilIdle()
            assertEquals(0, fake.transportAdminFake.snapshotSubscriptions())
        }

    @Test
    fun `rnode availability callback round-trips state changes across AIDL`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        assertEquals(0, fake.transportAdminFake.rnodeAvailableState.subscriptionCount.value)

        client.transportAdmin.rnodeAvailableFlow.test {
            advanceUntilIdle()
            assertEquals(false, awaitItem())

            fake.transportAdminFake.rnodeAvailableState.value = true
            advanceUntilIdle()
            assertEquals(true, awaitItem())

            fake.transportAdminFake.rnodeAvailableState.value = false
            advanceUntilIdle()
            assertEquals(false, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        advanceTimeBy(6_000)
        advanceUntilIdle()
        assertEquals(0, fake.transportAdminFake.rnodeAvailableState.subscriptionCount.value)
    }

    @Test
    fun `transfer progress observer round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()
        val update = TransferProgressUpdate(
            transferId = "resource-1",
            messageHash = null,
            sourceDestinationHash = "aabbcc",
            direction = Direction.IN,
            progress = 0.64f,
            phase = TransferPhase.TRANSFERRING,
            totalBytes = 4_800_000L,
            deliveryMethod = DeliveryMethod.DIRECT,
            currentAttempt = 2,
            maxAttempts = 5,
        )

        client.lxmf.observeTransferProgress().test {
            advanceUntilIdle()
            fake.lxmf.transferProgress.emit(update)
            advanceUntilIdle()
            assertEquals(update, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `capabilities snapshot lands in the client StateFlow on connect`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val caps = client.capabilities.value
        // Default fake exposes BackendId.KOTLIN_NATIVE with hot-reload on.
        assertEquals(BackendCapabilities.BackendId.KOTLIN_NATIVE, caps.backendId)
        assertTrue(caps.interfaces.hotReloadInterfaces)
    }

    @Test
    fun `setConnecting round-trips and the callState observer sees Connecting`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val hash = "deadbeefdeadbeefdeadbeefdeadbeef"
        client.telephony.callState.test {
            // Initial Idle snapshot.
            assertEquals(network.columba.app.rns.api.model.CallState.Idle, awaitItem())

            client.telephony.setConnecting(hash)
            advanceUntilIdle()

            val next = awaitItem()
            assertTrue(
                "expected Connecting, was $next",
                next is network.columba.app.rns.api.model.CallState.Connecting,
            )
            assertEquals(hash, (next as network.columba.app.rns.api.model.CallState.Connecting).identityHash)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(hash, fake.telephony.remoteIdentity.value)
    }

    @Test
    fun `declineCall round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.declineCall()
        advanceUntilIdle()

        assertEquals(1, fake.telephony.declineCount)
    }

    @Test
    fun `switchCallProfile round-trips the requested profile id through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.switchCallProfile(0x50)
        advanceUntilIdle()

        assertEquals(1, fake.telephony.switchCallProfileCount)
        assertEquals(0x50, fake.telephony.lastSwitchedProfileCode)
    }

    @Test
    fun `call audio routes round-trip device fields and selection through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        fake.telephony.audioRoutes =
            listOf(
                CallAudioRoute(deviceId = 2, type = 2, name = "Speaker", isActive = false),
                CallAudioRoute(deviceId = 42, type = 8, name = "Galaxy Buds Pro", isActive = true),
            )
        val routes = client.telephony.getCallAudioRoutes().getOrThrow()
        assertEquals(fake.telephony.audioRoutes, routes)

        client.telephony.selectCallAudioRoute(42)
        advanceUntilIdle()

        assertEquals(listOf(42), fake.telephony.selectedAudioDeviceIds)
    }

    @Test
    fun `activeProfileCode observable round-trips ids and null through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.activeProfileCode.test {
            // Initial null snapshot (no call active).
            assertEquals(null, awaitItem())

            fake.telephony.emitActiveProfileCode(0x50)
            advanceUntilIdle()
            assertEquals(0x50, awaitItem())

            fake.telephony.emitActiveProfileCode(null)
            advanceUntilIdle()
            assertEquals(null, awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cycleCallMode round-trips through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.cycleCallMode()
        advanceUntilIdle()

        assertEquals(1, fake.telephony.cycleCallModeCount)
    }

    @Test
    fun `setPttActive round-trips both states through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.setPttActive(true)
        client.telephony.setPttActive(false)
        advanceUntilIdle()

        assertEquals(listOf(true, false), fake.telephony.pttActiveValues)
    }

    @Test
    fun `callMode observable round-trips a mode value through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.callMode.test {
            // Initial null snapshot (no call active).
            assertEquals(null, awaitItem())

            fake.telephony.emitCallMode("HDX")
            advanceUntilIdle()
            assertEquals("HDX", awaitItem())

            fake.telephony.emitCallMode(null)
            advanceUntilIdle()
            assertEquals(null, awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `setIncomingEnabled round-trips both true and false through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.telephony.setIncomingEnabled(false)
        advanceUntilIdle()
        assertEquals(false, fake.telephony.incomingEnabled)

        client.telephony.setIncomingEnabled(true)
        advanceUntilIdle()
        assertEquals(true, fake.telephony.incomingEnabled)

        assertEquals(2, fake.telephony.setIncomingEnabledCalls)
    }

    @Test
    fun `capabilities observer pushes mutations into the client StateFlow`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val flipped = fake.capabilitiesState.value.copy(
            interfaces = fake.capabilitiesState.value.interfaces.copy(hotReloadInterfaces = false),
        )
        fake.capabilitiesState.value = flipped
        advanceUntilIdle()

        assertEquals(flipped, client.capabilities.value)
    }

    @Test
    fun `large file attachment and image survive the send round trip via out-of-band PFD`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        // 3 MB — well past Binder's ~1 MB transaction cap, the size that threw
        // TransactionTooLargeException when attachment bytes rode inline. The
        // non-trivial byte patterns let assertArrayEquals catch any truncation
        // or framing slip in AttachmentBlob.
        val bigFile = ByteArray(3 * 1024 * 1024) { (it % 251).toByte() }
        val image = ByteArray(700 * 1024) { (it % 97).toByte() }
        val identity = Identity(hash = ByteArray(16), publicKey = ByteArray(32), privateKey = null)

        val result = client.lxmf.sendLxmfMessageWithMethod(
            destinationHash = ByteArray(16) { 0x11 },
            content = "here is a file",
            sourceIdentity = identity,
            deliveryMethod = DeliveryMethod.DIRECT,
            tryPropagationOnFail = false,
            imageData = image,
            imageFormat = "jpg",
            fileAttachments = listOf("report.pdf" to bigFile),
            replyToMessageId = null,
            replyQuotedContent = null,
            iconAppearance = null,
            extraFields = null,
        )
        advanceUntilIdle()

        assertTrue("send should succeed", result.isSuccess)
        assertEquals("here is a file", fake.lxmf.lastContent)
        assertEquals("jpg", fake.lxmf.lastImageFormat)
        assertArrayEquals("image bytes must survive the PFD round trip", image, fake.lxmf.lastImageData)
        val files = fake.lxmf.lastFileAttachments
        assertEquals(1, files?.size)
        assertEquals("report.pdf", files?.first()?.first)
        assertArrayEquals("3 MB file must survive the PFD round trip", bigFile, files?.first()?.second)
    }

    @Test
    fun `text-only send sends a null attachment blob`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        val identity = Identity(hash = ByteArray(16), publicKey = ByteArray(32), privateKey = null)
        val result = client.lxmf.sendLxmfMessageWithMethod(
            destinationHash = ByteArray(16) { 0x22 },
            content = "no attachments here",
            sourceIdentity = identity,
            deliveryMethod = DeliveryMethod.DIRECT,
            tryPropagationOnFail = false,
            imageData = null,
            imageFormat = null,
            fileAttachments = null,
            replyToMessageId = null,
            replyQuotedContent = null,
            iconAppearance = null,
            extraFields = null,
        )
        advanceUntilIdle()

        assertTrue("send should succeed", result.isSuccess)
        assertEquals("no attachments here", fake.lxmf.lastContent)
        assertEquals(null, fake.lxmf.lastImageData)
        // Server maps an empty payload back to null file attachments.
        assertEquals(null, fake.lxmf.lastFileAttachments)
    }

    @Test
    fun `networkChangeAnnounce observation round-trips live timestamps through the stub`() = runTest {
        val (client, _) = buildClientAndServer()
        advanceUntilIdle()

        client.core.networkChangeAnnounceEvents.test {
            advanceUntilIdle()
            client.core.recordNetworkChangeAnnounce(1_700_000_000_123L)
            advanceUntilIdle()
            assertEquals(1_700_000_000_123L, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TestScope.buildClientAndServer(
        onReloadStarted: (String, Long) -> Unit = { _, _ -> },
        onReloadFinished: (String, Long) -> Unit = { _, _ -> },
        onReloadSkipped: (String, Long, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
        onReloadPending: (Long) -> Unit = {},
    ): Pair<RnsBackend, RnsBackendServer> {
        // Single shared scheduler so advanceUntilIdle() drains both halves of
        // the round trip. Separate jobs so we can cancel scopes independently
        // if a test wants to (none currently do, but the symmetry is useful
        // when this evolves into a per-test cleanup).
        val dispatcher = StandardTestDispatcher(testScheduler)
        val serverScope = CoroutineScope(dispatcher + SupervisorJob())
        val clientScope = CoroutineScope(dispatcher + SupervisorJob())
        val server =
            RnsBackendServer(
                fake,
                serverScope,
                attachmentCacheDir,
                onReloadStarted,
                onReloadFinished,
                onReloadSkipped,
                onReloadPending,
            )
        val client = RnsBackendClient(clientScope, attachmentCacheDir)
        client.connect(server)
        return client to server
    }
}

/* ============================== Fake backend ============================== */

private class FakeRnsBackend : RnsBackend {
    val capabilitiesState: MutableStateFlow<BackendCapabilities> = MutableStateFlow(
        BackendCapabilities(
            backendId = BackendCapabilities.BackendId.KOTLIN_NATIVE,
            versions = BackendCapabilities.Versions("0.0.20", "0.0.13", "0.0.3", null),
            interfaces = BackendCapabilities.InterfaceCaps(hotReloadInterfaces = true),
            telemetry = BackendCapabilities.TelemetryCaps(
                collectorHostMode = BackendCapabilities.Support.FULL,
                storeOwnTelemetry = BackendCapabilities.Support.FULL,
                allowedRequestersFilter = BackendCapabilities.Support.FULL,
            ),
            performance = BackendCapabilities.PerformanceCaps(
                batteryProfileTuning = BackendCapabilities.Support.FULL,
                sharedInstanceAvailabilityChecks = false,
            ),
        ),
    )

    override val capabilities: StateFlow<BackendCapabilities> get() = capabilitiesState.asStateFlow()
    override val core: FakeRnsCore = FakeRnsCore()
    override val lxmf: FakeRnsLxmf = FakeRnsLxmf()
    override val telephony: FakeRnsTelephony = FakeRnsTelephony()
    override val telemetry: RnsTelemetry = FakeRnsTelemetry()
    override val nomadnet: RnsNomadnet = FakeRnsNomadnet()
    val transportAdminFake = FakeRnsTransportAdmin()
    override val transportAdmin: RnsTransportAdmin = transportAdminFake
}

private class FakeRnsTelephony : RnsTelephony {
    var nextInitiateResult: Result<Unit> = Result.success(Unit)
    var nextAnswerResult: Result<Unit> = Result.success(Unit)
    var hangupCount = 0
    var declineCount = 0
    var setIncomingEnabledCalls = 0
    var incomingEnabled: Boolean? = null
    var nextCallState: Result<VoiceCallState> = Result.success(
        VoiceCallState("IDLE", isActive = false, isMuted = false, remoteIdentity = null, profile = null),
    )

    private val _callState =
        kotlinx.coroutines.flow.MutableStateFlow<network.columba.app.rns.api.model.CallState>(
            network.columba.app.rns.api.model.CallState.Idle,
        )
    private val _remoteIdentity = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val _isMuted = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _isSpeakerOn = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _isPttMode = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _isPttActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _activeProfileCode = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)
    private val _callMode = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override val callState: kotlinx.coroutines.flow.StateFlow<network.columba.app.rns.api.model.CallState>
        get() = _callState
    override val remoteIdentity: kotlinx.coroutines.flow.StateFlow<String?> get() = _remoteIdentity
    override val isMuted: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _isMuted
    override val isSpeakerOn: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _isSpeakerOn
    override val isPttMode: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _isPttMode
    override val isPttActive: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _isPttActive
    override val activeProfileCode: kotlinx.coroutines.flow.StateFlow<Int?> get() = _activeProfileCode
    override val callMode: kotlinx.coroutines.flow.StateFlow<String?> get() = _callMode

    fun emitCallState(state: network.columba.app.rns.api.model.CallState) {
        _callState.value = state
    }

    fun emitActiveProfileCode(profileCode: Int?) {
        _activeProfileCode.value = profileCode
    }

    fun emitCallMode(mode: String?) {
        _callMode.value = mode
    }

    override suspend fun initiateCall(destinationHash: String, profileCode: Int?) = nextInitiateResult
    override suspend fun answerCall() = nextAnswerResult
    override suspend fun hangupCall() { hangupCount++ }
    override suspend fun declineCall() { declineCount++ }
    override suspend fun setCallMuted(muted: Boolean) { _isMuted.value = muted }
    override suspend fun setCallSpeaker(speakerOn: Boolean) { _isSpeakerOn.value = speakerOn }
    var audioRoutes: List<CallAudioRoute> = emptyList()
    val selectedAudioDeviceIds = mutableListOf<Int>()

    override suspend fun getCallAudioRoutes(): Result<List<CallAudioRoute>> = Result.success(audioRoutes)

    override suspend fun selectCallAudioRoute(deviceId: Int) {
        selectedAudioDeviceIds.add(deviceId)
        audioRoutes = audioRoutes.map { it.copy(isActive = it.deviceId == deviceId) }
    }
    var switchCallProfileCount = 0
    var lastSwitchedProfileCode: Int? = null

    override suspend fun switchCallProfile(profileCode: Int) {
        switchCallProfileCount++
        lastSwitchedProfileCode = profileCode
        _activeProfileCode.value = profileCode
    }
    var cycleCallModeCount = 0
    override suspend fun cycleCallMode() { cycleCallModeCount++ }
    var pttActiveValues: MutableList<Boolean> = mutableListOf()
    override suspend fun setPttActive(active: Boolean) { pttActiveValues.add(active) }
    override suspend fun getCallState(): Result<VoiceCallState> = nextCallState

    override suspend fun setConnecting(destinationHash: String) {
        _remoteIdentity.value = destinationHash
        _callState.value = network.columba.app.rns.api.model.CallState.Connecting(destinationHash)
    }
    override suspend fun setEnded() {
        _callState.value = network.columba.app.rns.api.model.CallState.Ended
    }
    override suspend fun setMutedLocally(muted: Boolean) { _isMuted.value = muted }
    override suspend fun setSpeakerLocally(enabled: Boolean) { _isSpeakerOn.value = enabled }
    override suspend fun setPttModeLocally(enabled: Boolean) { _isPttMode.value = enabled }
    override suspend fun setPttActiveLocally(active: Boolean) { _isPttActive.value = active }
    override suspend fun setIncomingEnabled(enabled: Boolean) {
        setIncomingEnabledCalls++
        incomingEnabled = enabled
    }
}

private class FakeRnsLxmf : RnsLxmf {
    var activeTransfersResult: Result<Boolean> = Result.success(false)
    val incomingMessages: MutableSharedFlow<ReceivedMessage> = MutableSharedFlow(extraBufferCapacity = 8)
    val deliveryStatus: MutableSharedFlow<DeliveryStatusUpdate> = MutableSharedFlow(extraBufferCapacity = 8)
    val transferProgress: MutableSharedFlow<TransferProgressUpdate> = MutableSharedFlow(extraBufferCapacity = 8)
    private val propagation: MutableSharedFlow<PropagationState> = MutableSharedFlow(extraBufferCapacity = 8)

    // Last-send capture so tests can assert exactly what reached the backend
    // after crossing the AIDL seam (the attachment payload travels out-of-band
    // through a PFD, so byte-for-byte fidelity is what we're verifying).
    @Volatile var lastContent: String? = null
    @Volatile var lastImageData: ByteArray? = null
    @Volatile var lastImageFormat: String? = null
    @Volatile var lastFileAttachments: List<Pair<String, ByteArray>>? = null

    private fun recordAndAck(
        content: String,
        imageData: ByteArray?,
        imageFormat: String?,
        fileAttachments: List<Pair<String, ByteArray>>?,
        destinationHash: ByteArray,
    ): Result<MessageReceipt> {
        lastContent = content
        lastImageData = imageData
        lastImageFormat = imageFormat
        lastFileAttachments = fileAttachments
        return Result.success(
            MessageReceipt(messageHash = ByteArray(0), timestamp = 0L, destinationHash = destinationHash),
        )
    }

    override suspend fun sendLxmfMessage(
        destinationHash: ByteArray,
        content: String,
        sourceIdentity: Identity,
        imageData: ByteArray?,
        imageFormat: String?,
        fileAttachments: List<Pair<String, ByteArray>>?,
    ): Result<MessageReceipt> =
        recordAndAck(content, imageData, imageFormat, fileAttachments, destinationHash)

    override suspend fun sendLxmfMessageWithMethod(
        destinationHash: ByteArray,
        content: String,
        sourceIdentity: Identity,
        deliveryMethod: DeliveryMethod,
        tryPropagationOnFail: Boolean,
        imageData: ByteArray?,
        imageFormat: String?,
        fileAttachments: List<Pair<String, ByteArray>>?,
        replyToMessageId: String?,
        replyQuotedContent: String?,
        iconAppearance: IconAppearance?,
        extraFields: Map<Int, Any>?,
        threadId: ByteArray?,
    ): Result<MessageReceipt> =
        recordAndAck(content, imageData, imageFormat, fileAttachments, destinationHash)

    override suspend fun sendReaction(
        destinationHash: ByteArray,
        targetMessageId: String,
        emoji: String,
        sourceIdentity: Identity,
    ): Result<MessageReceipt> = Result.failure(NotImplementedError())

    override fun observeMessages(): Flow<ReceivedMessage> = incomingMessages
    override fun observeDeliveryStatus(): Flow<DeliveryStatusUpdate> = deliveryStatus
    override fun observeTransferProgress(): Flow<TransferProgressUpdate> = transferProgress

    override suspend fun getLxmfIdentity(): Result<Identity> = Result.failure(NotImplementedError())
    override suspend fun getLxmfDestination(): Result<Destination> = Result.failure(NotImplementedError())

    override suspend fun setOutboundPropagationNode(destHash: ByteArray?): Result<Unit> = Result.success(Unit)
    override suspend fun getOutboundPropagationNode(): Result<String?> = Result.success(null)
    override suspend fun requestMessagesFromPropagationNode(
        identityPrivateKey: ByteArray?,
        maxMessages: Int,
    ): Result<PropagationState> = Result.failure(NotImplementedError())

    override suspend fun getPropagationState(): Result<PropagationState> = Result.failure(NotImplementedError())
    override suspend fun hasActiveTransfers(): Result<Boolean> = activeTransfersResult
    override suspend fun cancelMessageSync(): Result<Unit> = Result.success(Unit)
    override val propagationStateFlow: SharedFlow<PropagationState> = propagation.asSharedFlow()

    override fun setConversationActive(active: Boolean) {}
    override fun setIncomingMessageSizeLimit(limitKb: Int) {}
}

/** Minimal stubs for the unused-in-tests sub-interfaces. */
private class FakeRnsCore : RnsCore {
    var nextImportResult: Map<String, Any> = emptyMap()
    private val status = MutableStateFlow<NetworkStatus>(NetworkStatus.READY)
    private val networkChangeAnnounceEventsFlow = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    override val networkStatus: StateFlow<NetworkStatus> get() = status.asStateFlow()
    override val networkChangeAnnounceEvents: Flow<Long> get() = networkChangeAnnounceEventsFlow
    override suspend fun initialize(config: ReticulumConfig) = Result.success(Unit)
    override suspend fun shutdown() = Result.success(Unit)
    override suspend fun createIdentity(): Result<Identity> = Result.failure(NotImplementedError())
    override suspend fun loadIdentity(path: String): Result<Identity> = Result.failure(NotImplementedError())
    override suspend fun saveIdentity(identity: Identity, path: String) = Result.success(Unit)
    override suspend fun recallIdentity(hash: ByteArray): Identity? = null
    override suspend fun createIdentityWithName(displayName: String): Map<String, Any> = emptyMap()
    override suspend fun importIdentityFile(fileData: ByteArray, displayName: String): Map<String, Any> = nextImportResult
    override suspend fun exportIdentityFile(keyData: ByteArray, filePath: String): ByteArray = ByteArray(0)
    override suspend fun getFullIdentityKey(): ByteArray? = null
    override suspend fun createDestination(
        identity: Identity,
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
    ): Result<Destination> = Result.failure(NotImplementedError())

    override suspend fun announceDestination(destination: Destination, appData: ByteArray?) = Result.success(Unit)
    override suspend fun triggerAutoAnnounce(displayName: String) = Result.success(Unit)
    override fun recordNetworkChangeAnnounce(timestampMs: Long) {
        networkChangeAnnounceEventsFlow.tryEmit(timestampMs)
    }
    override suspend fun sendPacket(
        destination: Destination,
        data: ByteArray,
        packetType: PacketType,
    ): Result<PacketReceipt> = Result.failure(NotImplementedError())

    override fun observePackets(): Flow<ReceivedPacket> = MutableSharedFlow()
    override suspend fun establishLink(destination: Destination): Result<Link> = Result.failure(NotImplementedError())
    override suspend fun closeLink(link: Link) = Result.success(Unit)
    override suspend fun sendOverLink(link: Link, data: ByteArray) = Result.success(Unit)
    override fun observeLinks(): Flow<LinkEvent> = MutableSharedFlow()
    override suspend fun hasPath(destinationHash: ByteArray): Boolean = false
    override suspend fun requestPath(destinationHash: ByteArray) = Result.success(Unit)
    override suspend fun persistTransportData() {}
    override suspend fun getHopCount(destinationHash: ByteArray): Int? = null
    override suspend fun getNextHopInterfaceName(destinationHash: ByteArray): String? = null
    override suspend fun getPathTableHashes(): List<String> = emptyList()
    override suspend fun probeLinkSpeed(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
        deliveryMethod: String,
    ): LinkSpeedProbeResult = throw NotImplementedError()
    override suspend fun isTransportEnabled(): Boolean = false
    override suspend fun establishConversationLink(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
    ): Result<ConversationLinkResult> = Result.failure(NotImplementedError())
    override suspend fun closeConversationLink(destinationHash: ByteArray): Result<Boolean> = Result.success(false)
    override suspend fun getConversationLinkStatus(destinationHash: ByteArray): ConversationLinkResult =
        throw NotImplementedError()
    override fun observeAnnounces(): Flow<AnnounceEvent> = MutableSharedFlow()
    override suspend fun restorePeerIdentities(peerIdentities: List<Pair<String, ByteArray>>): Result<Int> =
        Result.success(0)
    override suspend fun restoreAnnounceIdentities(announces: List<Pair<String, ByteArray>>): Result<Int> =
        Result.success(0)
    override suspend fun blockDestination(destinationHashHex: String) = Result.success(Unit)
    override suspend fun unblockDestination(destinationHashHex: String) = Result.success(Unit)
    override suspend fun blockIdentity(identityHashHex: String) = Result.success(Unit)
    override suspend fun unblockIdentity(identityHashHex: String) = Result.success(Unit)
    override suspend fun blackholeIdentity(identityHashHex: String) = Result.success(Unit)
    override suspend fun unblackholeIdentity(identityHashHex: String) = Result.success(Unit)
}

private class FakeRnsTelemetry : RnsTelemetry {
    private val emissions = MutableSharedFlow<network.columba.app.rns.api.model.LocationTelemetry>(extraBufferCapacity = 4)
    override suspend fun sendLocationTelemetry(
        destinationHash: ByteArray,
        telemetry: network.columba.app.rns.api.model.LocationTelemetry,
        sourceIdentity: Identity,
        iconAppearance: IconAppearance?,
    ): Result<MessageReceipt> = Result.failure(NotImplementedError())
    override suspend fun sendTelemetryRequest(
        destinationHash: ByteArray,
        sourceIdentity: Identity,
        timebase: Long?,
        isCollectorRequest: Boolean,
    ): Result<MessageReceipt> = Result.failure(NotImplementedError())
    override suspend fun setTelemetryCollectorMode(enabled: Boolean) = Result.success(Unit)
    override suspend fun storeOwnTelemetry(locationJson: String, iconAppearance: IconAppearance?) =
        Result.success(Unit)
    override suspend fun setTelemetryAllowedRequesters(allowedHashes: Set<String>) = Result.success(Unit)
    override val locationTelemetryFlow: SharedFlow<network.columba.app.rns.api.model.LocationTelemetry> =
        emissions.asSharedFlow()
}

private class FakeRnsNomadnet : RnsNomadnet {
    private val status = MutableStateFlow("idle")
    private val progress = MutableStateFlow(0f)
    override suspend fun requestNomadnetPage(
        destinationHash: String,
        path: String,
        formDataJson: String?,
        timeoutSeconds: Float,
    ): Result<NomadnetPageResult> = Result.failure(NotImplementedError())
    override suspend fun cancelNomadnetPageRequest() {}
    override suspend fun requestNomadnetMedia(
        destinationHash: String,
        path: String,
        timeoutSeconds: Float,
        maxBytes: Long,
    ): Result<network.columba.app.rns.api.model.NomadnetMediaResult> = Result.failure(NotImplementedError())
    override suspend fun getNomadnetLinkStats(destinationHash: String): NomadnetLinkStats? = null
    override suspend fun getNomadnetRequestStatus(): String = status.value
    override suspend fun getNomadnetDownloadProgress(): Float = progress.value
    override suspend fun identifyNomadnetLink(destinationHash: String) = Result.success(true)
    override suspend fun setIdentifyOnConnectNodes(nodes: Set<String>) {}
    override val nomadnetRequestStatusFlow: StateFlow<String> get() = status.asStateFlow()
    override val nomadnetDownloadProgressFlow: StateFlow<Float> get() = progress.asStateFlow()
}

private class FakeRnsTransportAdmin : RnsTransportAdmin {
    var sharedInstanceAccessConfig: String? = null
    var batteryResult: Int = -1
    var snapshotResult: List<Map<String, Any>> = emptyList()
    var statsResult: Map<String, Any>? = null
    var snapshotCalls = 0
    var statsCalls = 0
    var debugInfoCalls = 0
    var reloadCalls = 0
    var reloadBehavior: suspend (List<InterfaceConfig>) -> Unit = {}
    val rnodeAvailableState = MutableStateFlow(false)
    fun snapshotSubscriptions(): Int = interfaceSnapshots.subscriptionCount.value

    private val interfaceStatuses = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 8)
    private val interfaceSnapshots = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 8)

    fun emitInterfaceStatus(payload: String) {
        check(interfaceStatuses.tryEmit(payload))
    }

    fun emitInterfaceStatusSnapshot(payload: String) {
        check(interfaceSnapshots.tryEmit(payload))
    }

    override fun setBatteryProfile(profile: network.columba.app.rns.api.model.BatteryProfile) {}
    override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) {
        reloadCalls++
        reloadBehavior(configs)
    }
    override suspend fun setDiscoveryEnabled(enabled: Boolean) {}
    override suspend fun setAutoconnectLimit(count: Int) {}
    override suspend fun setAutoconnectIfacOnly(enabled: Boolean) {}
    override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> = emptyList()
    override suspend fun isDiscoveryEnabled(): Boolean = false
    override suspend fun getAutoconnectedEndpoints(): Set<String> = emptySet()
    override suspend fun isSharedInstanceAvailable(): Boolean = false
    override suspend fun isHostingSharedInstance(): Boolean = false
    override suspend fun getSharedInstanceAccessConfig(): String? = sharedInstanceAccessConfig
    override suspend fun getDebugInfo(): Map<String, Any> {
        debugInfoCalls++
        return emptyMap()
    }
    override suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>> {
        snapshotCalls++
        return snapshotResult
    }
    override suspend fun getFailedInterfaces(): List<FailedInterface> = emptyList()
    override suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>? {
        statsCalls++
        return statsResult
    }
    override suspend fun reconnectRNodeInterface() {}
    override fun getRNodeRssi(): Int = -100
    override suspend fun getRNodeBattery(): Int = batteryResult
    override fun getBleConnectionDetails(): String = "[]"
    override val interfaceStatusChanged: SharedFlow<Unit> = MutableSharedFlow()
    override val bleConnectionsFlow: SharedFlow<String> = MutableSharedFlow()
    override val debugInfoFlow: SharedFlow<String> = MutableSharedFlow()
    override val interfaceStatusSnapshotFlow: SharedFlow<String> = interfaceSnapshots.asSharedFlow()
    override val interfaceStatusFlow: SharedFlow<String> = interfaceStatuses.asSharedFlow()
    override val rnodeAvailableFlow: StateFlow<Boolean> = rnodeAvailableState.asStateFlow()
    override val reactionReceivedFlow: SharedFlow<String> = MutableSharedFlow()
}

private fun tcpConfig(name: String): InterfaceConfig.TCPClient =
    InterfaceConfig.TCPClient(name = name, targetHost = "10.0.0.1", targetPort = 4242)
