package network.columba.app

import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.mockk
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.startup.IdentityRestorationPolicy
import network.columba.app.startup.StartupPeerIdentityRestorer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for ColumbaApplication startup behavior.
 * Tests timeout handling and utility functions used during initialization.
 *
 * A.10b removed the legacy `getStatus()` / stale-config-flag startup branch —
 * `getStatus()` was a no-op on the kotlin backend and the `"READY"` string
 * comparison never matched, so that branch was dead code. The tests covering
 * it were deleted with the production logic. The `getLxmfIdentity` startup
 * verification path survives, now routed through [RnsLxmf].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ColumbaApplicationTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var mockRnsLxmf: RnsLxmf

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockRnsLxmf = mockk<RnsLxmf>()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
    }

    // ========== IPC Timeout Constants ==========

    @Test
    fun `IPC_TIMEOUT_MS is set to 5 seconds`() {
        assertEquals(5000L, ColumbaApplication.IPC_TIMEOUT_MS)
    }

    // ========== Timeout Behavior Tests ==========

    @Test
    fun `withTimeoutOrNull for getLxmfIdentity returns identity when fast`() =
        runTest {
            // Arrange
            val mockIdentity = mockk<network.columba.app.rns.api.model.Identity>()
            coEvery { mockRnsLxmf.getLxmfIdentity() } coAnswers {
                delay(100)
                Result.success(mockIdentity)
            }

            // Act
            val result =
                withTimeoutOrNull(ColumbaApplication.IPC_TIMEOUT_MS) {
                    mockRnsLxmf.getLxmfIdentity().getOrNull()
                }
            advanceUntilIdle()

            // Assert
            assertNotNull(result)
            assertEquals(mockIdentity, result)
        }

    @Test
    fun `getLxmfIdentity returns identity when mock succeeds`() =
        runTest {
            // Arrange
            val mockIdentity = mockk<network.columba.app.rns.api.model.Identity>()
            coEvery { mockRnsLxmf.getLxmfIdentity() } returns Result.success(mockIdentity)

            // Act
            val result = mockRnsLxmf.getLxmfIdentity().getOrNull()
            advanceUntilIdle()

            // Assert
            assertNotNull(result)
            assertEquals(mockIdentity, result)
        }

    // ========== ByteArray/Hex Utility Tests ==========

    @Test
    fun `toHexString converts byte array correctly`() {
        // These are the private extension functions from ColumbaApplication
        // Testing the logic pattern they implement
        val bytes = byteArrayOf(0x12, 0x34, 0xAB.toByte(), 0xCD.toByte())
        val expected = "1234abcd"

        val result = bytes.joinToString("") { "%02x".format(it) }

        assertEquals(expected, result)
    }

    @Test
    fun `toHexString handles empty array`() {
        val bytes = byteArrayOf()
        val expected = ""

        val result = bytes.joinToString("") { "%02x".format(it) }

        assertEquals(expected, result)
    }

    @Test
    fun `hexStringToByteArray parses hex string correctly`() {
        val hex = "1234abcd"
        val expected = byteArrayOf(0x12, 0x34, 0xAB.toByte(), 0xCD.toByte())

        val result =
            hex
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()

        assertEquals(expected.toList(), result.toList())
    }

    @Test
    fun `hexStringToByteArray handles empty string`() {
        val hex = ""
        val expected = byteArrayOf()

        val result =
            hex
                .chunked(2)
                .filter { it.isNotEmpty() }
                .map { it.toInt(16).toByte() }
                .toByteArray()

        assertEquals(expected.toList(), result.toList())
    }

    // ========== Startup Peer Identity Restoration Tests ==========

    @Test
    fun `kotlin startup policy skips contact lookup peer fetch delay and restore IPC`() =
        runTest {
            val counters = StartupRestorationCounters()
            val contactRepository = mockk<ContactRepository>()
            val conversationRepository = mockk<ConversationRepository>()
            val rnsCore = mockk<RnsCore>()
            coEvery { contactRepository.getRestorableContactIdentitiesForActiveIdentity() } coAnswers {
                counters.contactLookups++
                emptyList()
            }
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                counters.peerFetches++
                emptyList()
            }
            coEvery { rnsCore.restorePeerIdentities(any()) } coAnswers {
                counters.restoreIpcs++
                Result.success(0)
            }
            val restorer =
                StartupPeerIdentityRestorer(
                    contactRepository = contactRepository,
                    conversationRepository = conversationRepository,
                    delayBeforeBulk = { _ -> counters.delays++ },
                    yieldBetweenBatches = { counters.yields++ },
                )

            restorer.restore(rnsCore, IdentityRestorationPolicy("kotlin"))

            assertEquals(0, counters.contactLookups)
            assertEquals(0, counters.peerFetches)
            assertEquals(0, counters.delays)
            assertEquals(0, counters.restoreIpcs)
            assertEquals(0, counters.yields)
        }

    @Test
    fun `python startup restores contacts delays then bulk peers excluding restored contacts`() =
        runTest {
            val counters = StartupRestorationCounters()
            val contactPair = "contact-a" to ByteArray(64) { 1 }
            val contactPairs = listOf(contactPair)
            val firstPage =
                listOf(contactPair) +
                    (1..499).map { index ->
                        "peer-${index.toString().padStart(3, '0')}" to
                            ByteArray(64) { ((index % 200) + 2).toByte() }
                    }
            val tailPair = "tail-peer" to ByteArray(64) { 99 }
            val pages = mapOf(0 to firstPage, 500 to listOf(tailPair))

            val contactRepository = mockk<ContactRepository>()
            val conversationRepository = mockk<ConversationRepository>()
            val rnsCore = mockk<RnsCore>()
            coEvery { contactRepository.getRestorableContactIdentitiesForActiveIdentity() } coAnswers {
                counters.contactLookups++
                counters.events += "contactLookup"
                contactPairs
            }
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                counters.peerFetches++
                counters.events += "peerFetch"
                counters.fetchCalls += firstArg<Int>() to secondArg<Int>()
                pages[secondArg<Int>()] ?: emptyList()
            }
            coEvery { rnsCore.restorePeerIdentities(any()) } coAnswers {
                counters.restoreIpcs++
                val batch = firstArg<List<Pair<String, ByteArray>>>()
                counters.events +=
                    if (batch.any { it.first == contactPair.first }) "contactRestore" else "peerRestore"
                counters.ipcBatches += batch.map {
                    it.first to it.second.copyOf()
                }
                Result.success(batch.size)
            }
            val restorer =
                StartupPeerIdentityRestorer(
                    contactRepository = contactRepository,
                    conversationRepository = conversationRepository,
                    delayBeforeBulk = { duration ->
                        counters.delays++
                        counters.events += "delay"
                        counters.delayDurationMs = duration
                    },
                    yieldBetweenBatches = { counters.yields++ },
                )

            restorer.restore(rnsCore, IdentityRestorationPolicy("python"))

            assertEquals(1, counters.contactLookups)
            assertEquals(listOf(500 to 0, 500 to 500), counters.fetchCalls)
            assertEquals(1, counters.delays)
            assertEquals(ColumbaApplication.PEER_IDENTITY_BULK_RESTORE_DELAY_MS, counters.delayDurationMs)
            assertEquals(1, counters.yields)
            assertEquals(3, counters.restoreIpcs)
            assertEquals(
                listOf(
                    "contactLookup",
                    "contactRestore",
                    "delay",
                    "peerFetch",
                    "peerRestore",
                    "peerFetch",
                    "peerRestore",
                ),
                counters.events,
            )
            assertPairsEqual(contactPairs, counters.ipcBatches[0])
            assertPairsEqual(firstPage.drop(1), counters.ipcBatches[1])
            assertFalse(counters.ipcBatches[1].any { it.first == contactPair.first })
            assertPairsEqual(listOf(tailPair), counters.ipcBatches[2])
        }

    @Test
    fun `future startup policy preserves existing contacts delay and peer restoration`() =
        runTest {
            val counters = StartupRestorationCounters()
            val contactPair = "contact-a" to ByteArray(64) { 1 }
            val peerPair = "peer-b" to ByteArray(64) { 2 }
            val contactRepository = mockk<ContactRepository>()
            val conversationRepository = mockk<ConversationRepository>()
            val rnsCore = mockk<RnsCore>()
            coEvery { contactRepository.getRestorableContactIdentitiesForActiveIdentity() } coAnswers {
                counters.contactLookups++
                listOf(contactPair)
            }
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                counters.peerFetches++
                listOf(contactPair, peerPair)
            }
            coEvery { rnsCore.restorePeerIdentities(any()) } coAnswers {
                counters.restoreIpcs++
                counters.ipcBatches += firstArg<List<Pair<String, ByteArray>>>().map {
                    it.first to it.second.copyOf()
                }
                Result.success(firstArg<List<Pair<String, ByteArray>>>().size)
            }
            val restorer =
                StartupPeerIdentityRestorer(
                    contactRepository = contactRepository,
                    conversationRepository = conversationRepository,
                    delayBeforeBulk = { _ -> counters.delays++ },
                    yieldBetweenBatches = { counters.yields++ },
                )

            restorer.restore(rnsCore, IdentityRestorationPolicy("future"))

            assertEquals(1, counters.contactLookups)
            assertEquals(1, counters.peerFetches)
            assertEquals(1, counters.delays)
            assertEquals(2, counters.restoreIpcs)
            assertPairsEqual(listOf(contactPair), counters.ipcBatches[0])
            assertPairsEqual(listOf(peerPair), counters.ipcBatches[1])
        }

    @Test
    fun `python startup keeps a failed contact eligible for bulk restoration`() =
        runTest {
            val counters = StartupRestorationCounters()
            val contactPair = "contact-a" to ByteArray(64) { 1 }
            val peerPair = "peer-b" to ByteArray(64) { 2 }
            val contactRepository = mockk<ContactRepository>()
            val conversationRepository = mockk<ConversationRepository>()
            val rnsCore = mockk<RnsCore>()
            coEvery { contactRepository.getRestorableContactIdentitiesForActiveIdentity() } coAnswers {
                counters.contactLookups++
                listOf(contactPair)
            }
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns
                listOf(contactPair, peerPair)
            coEvery { rnsCore.restorePeerIdentities(any()) } coAnswers {
                counters.restoreIpcs++
                val batch = firstArg<List<Pair<String, ByteArray>>>()
                counters.ipcBatches += batch.map { it.first to it.second.copyOf() }
                if (counters.restoreIpcs == 1) {
                    Result.failure(IllegalStateException("contact restore failed"))
                } else {
                    Result.success(batch.size)
                }
            }
            val restorer =
                StartupPeerIdentityRestorer(
                    contactRepository = contactRepository,
                    conversationRepository = conversationRepository,
                    delayBeforeBulk = { _ -> counters.delays++ },
                    yieldBetweenBatches = { counters.yields++ },
                )

            restorer.restore(rnsCore, IdentityRestorationPolicy("python"))

            assertEquals(1, counters.delays)
            assertEquals(2, counters.restoreIpcs)
            assertPairsEqual(listOf(contactPair), counters.ipcBatches[0])
            assertPairsEqual(listOf(contactPair, peerPair), counters.ipcBatches[1])
        }

    @Test
    fun `build flavor startup policy matches current flavor`() =
        runTest {
            val counters = StartupRestorationCounters()
            val contactPair = "contact-a" to ByteArray(64) { 1 }
            val peerPair = "peer-b" to ByteArray(64) { 2 }
            val contactRepository = mockk<ContactRepository>()
            val conversationRepository = mockk<ConversationRepository>()
            val rnsCore = mockk<RnsCore>()
            coEvery { contactRepository.getRestorableContactIdentitiesForActiveIdentity() } coAnswers {
                counters.contactLookups++
                listOf(contactPair)
            }
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                counters.peerFetches++
                listOf(contactPair, peerPair)
            }
            coEvery { rnsCore.restorePeerIdentities(any()) } coAnswers {
                counters.restoreIpcs++
                counters.ipcBatches += firstArg<List<Pair<String, ByteArray>>>().map {
                    it.first to it.second.copyOf()
                }
                Result.success(firstArg<List<Pair<String, ByteArray>>>().size)
            }
            val restorer =
                StartupPeerIdentityRestorer(
                    contactRepository = contactRepository,
                    conversationRepository = conversationRepository,
                    delayBeforeBulk = { _ -> counters.delays++ },
                    yieldBetweenBatches = { counters.yields++ },
                )

            restorer.restore(rnsCore, IdentityRestorationPolicy(BuildConfig.RNS_IMPL))

            when (BuildConfig.RNS_IMPL) {
                "kotlin" -> {
                    assertEquals(0, counters.contactLookups)
                    assertEquals(0, counters.peerFetches)
                    assertEquals(0, counters.delays)
                    assertEquals(0, counters.restoreIpcs)
                }
                "python" -> {
                    assertEquals(1, counters.contactLookups)
                    assertEquals(1, counters.peerFetches)
                    assertEquals(1, counters.delays)
                    assertEquals(2, counters.restoreIpcs)
                    assertPairsEqual(listOf(contactPair), counters.ipcBatches[0])
                    assertPairsEqual(listOf(peerPair), counters.ipcBatches[1])
                }
                else -> error("Unexpected BuildConfig.RNS_IMPL=${BuildConfig.RNS_IMPL}")
            }
        }

    private fun assertPairsEqual(
        expected: List<Pair<String, ByteArray>>,
        actual: List<Pair<String, ByteArray>>,
    ) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (expectedPair, actualPair) ->
            assertEquals(expectedPair.first, actualPair.first)
            assertArrayEquals(expectedPair.second, actualPair.second)
        }
    }

    private class StartupRestorationCounters {
        var contactLookups = 0
        var peerFetches = 0
        var delays = 0
        var yields = 0
        var restoreIpcs = 0
        var delayDurationMs = 0L
        val events = mutableListOf<String>()
        val fetchCalls = mutableListOf<Pair<Int, Int>>()
        val ipcBatches = mutableListOf<List<Pair<String, ByteArray>>>()
    }
}
