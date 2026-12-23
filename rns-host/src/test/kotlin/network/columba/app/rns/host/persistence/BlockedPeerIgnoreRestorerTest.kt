package network.columba.app.rns.host.persistence

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.coVerify
import kotlinx.coroutines.runBlocking
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.dao.BlockedPeerDao
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.rns.api.RnsCore
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Tests the [BlockedPeerIgnoreRestorer] contract the router-restart paths rely on:
 *
 *  - the ignore list is rebuilt from `blocked_peers` for the **active identity
 *    only** — ignoring a peer blocked under a different identity would silently
 *    drop that peer's messages for the current identity;
 *  - every blocked destination is re-ignored, and a per-peer failure neither
 *    aborts the remaining peers nor counts as applied.
 */
class BlockedPeerIgnoreRestorerTest {
    private val core = mockk<RnsCore>()
    private val localIdentityDao = mockk<LocalIdentityDao>()
    private val blockedPeerDao = mockk<BlockedPeerDao>()
    private val database = mockk<ColumbaDatabase>()

    @Before
    fun setup() {
        every { database.localIdentityDao() } returns localIdentityDao
        every { database.blockedPeerDao() } returns blockedPeerDao
        // Tripwire: if restore ever queries blocked peers without an active
        // identity, these stubs make the peer calls observable via the
        // assertions below instead of failing as a strict-mock error.
        coEvery { blockedPeerDao.getBlockedPeerHashes(any()) } returns listOf(PEER_A, PEER_B)
        coEvery { core.blockDestination(any()) } returns Result.success(Unit)
    }

    private fun activeIdentity(hash: String = IDENTITY): LocalIdentityEntity =
        mockk { every { identityHash } returns hash }

    @Test
    fun `restore - no active identity applies nothing`() = runBlocking {
        coEvery { localIdentityDao.getActiveIdentitySync() } returns null

        val restored = BlockedPeerIgnoreRestorer.restore(core, database)

        assertEquals(0, restored)
        coVerify(exactly = 0) { core.blockDestination(any()) }
    }

    @Test
    fun `restore - no blocked peers is a no-op`() = runBlocking {
        coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity()
        coEvery { blockedPeerDao.getBlockedPeerHashes(IDENTITY) } returns emptyList()

        val restored = BlockedPeerIgnoreRestorer.restore(core, database)

        assertEquals(0, restored)
        coVerify(exactly = 0) { core.blockDestination(any()) }
    }

    @Test
    fun `restore - re-ignores every blocked destination of the active identity`() = runBlocking {
        coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity()
        coEvery { blockedPeerDao.getBlockedPeerHashes(IDENTITY) } returns listOf(PEER_A, PEER_B)

        val restored = BlockedPeerIgnoreRestorer.restore(core, database)

        assertEquals(2, restored)
        // Scope: only the active identity's rows are queried — another
        // identity's blocks must not drop this identity's messages.
        coVerify(exactly = 1) { blockedPeerDao.getBlockedPeerHashes(IDENTITY) }
        coVerify(exactly = 1) { core.blockDestination(PEER_A) }
        coVerify(exactly = 1) { core.blockDestination(PEER_B) }
    }

    @Test
    fun `restore - a failing block does not abort the rest nor count as applied`() = runBlocking {
        coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity()
        coEvery { blockedPeerDao.getBlockedPeerHashes(IDENTITY) } returns listOf(PEER_A, PEER_B)
        coEvery { core.blockDestination(PEER_A) } returns Result.failure(IllegalStateException("router gone"))

        val restored = BlockedPeerIgnoreRestorer.restore(core, database)

        assertEquals(1, restored)
        coVerify(exactly = 1) { core.blockDestination(PEER_B) }
    }

    private companion object {
        const val IDENTITY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val PEER_A = "1111111111111111111111111111111111111111111111111111111111111111"
        const val PEER_B = "2222222222222222222222222222222222222222222222222222222222222222"
    }
}