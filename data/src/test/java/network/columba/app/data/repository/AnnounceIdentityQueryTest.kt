package network.columba.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.storage.AttachmentStorageManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/**
 * Characterization tests for the identity-scoped conversation rename and contact read
 * that the announce pipeline relies on. They pin behavior only — outcomes, never
 * statement counts — so the scoped-query refactor can replace the standalone
 * active-identity lookups without changing any observable result.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnnounceIdentityQueryTest {

    private val recordedQueries = CopyOnWriteArrayList<String>()

    private lateinit var database: ColumbaDatabase
    private lateinit var conversationRepository: ConversationRepository
    private lateinit var contactRepository: ContactRepository

    private lateinit var seededConversationA: ConversationEntity
    private lateinit var seededConversationB: ConversationEntity
    private lateinit var seededContactA: ContactEntity
    private lateinit var seededContactB: ContactEntity

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = buildQueryRecordingDatabase(context)
        conversationRepository =
            ConversationRepository(
                conversationDao = database.conversationDao(),
                messageDao = database.messageDao(),
                peerIdentityDao = database.peerIdentityDao(),
                localIdentityDao = database.localIdentityDao(),
                attachmentStorage = AttachmentStorageManager(context),
                draftDao = database.draftDao(),
                threadDao = database.threadDao(),
                database = database,
            )
        contactRepository =
            ContactRepository(
                contactDao = database.contactDao(),
                localIdentityDao = database.localIdentityDao(),
                announceDao = database.announceDao(),
            )

        runTest {
            database.localIdentityDao().insert(identity(IDENTITY_A, isActive = true))
            database.localIdentityDao().insert(identity(IDENTITY_B, isActive = false))
            seedConversations()
            seedContacts()
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun buildQueryRecordingDatabase(context: Context): ColumbaDatabase {
        return Room.inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                { sql, _ ->
                    val shape = sql.trim().lowercase().replace(Regex("\\s+"), " ")
                    // Transaction bookkeeping and invalidation are not domain requests.
                    if (shape.substringBefore(' ') in setOf("select", "insert", "update", "delete", "with", "replace") &&
                        "room_table_modification_log" !in shape
                    ) {
                        recordedQueries.add(shape)
                    }
                },
                Executor { it.run() },
            )
            .build()
    }

    private suspend fun seedConversations() {
        seededConversationA =
            ConversationEntity(
                peerHash = PEER_HASH,
                identityHash = IDENTITY_A,
                peerName = "A-label",
                peerPublicKey = ByteArray(32) { 0x42 },
                lastMessage = "a-preview",
                lastMessageTimestamp = 111,
                unreadCount = 2,
                lastSeenTimestamp = 222,
            )
        seededConversationB =
            ConversationEntity(
                peerHash = PEER_HASH,
                identityHash = IDENTITY_B,
                peerName = "B-label",
                peerPublicKey = null,
                lastMessage = "b-preview",
                lastMessageTimestamp = 333,
                unreadCount = 4,
                lastSeenTimestamp = 444,
            )
        database.conversationDao().insertConversation(seededConversationA)
        database.conversationDao().insertConversation(seededConversationB)
    }

    private suspend fun seedContacts() {
        seededContactA =
            ContactEntity(
                destinationHash = PEER_HASH,
                identityHash = IDENTITY_A,
                publicKey = ByteArray(32) { 0x42 },
                customNickname = "A-nick",
                notes = "a-note",
                tags = null,
                addedTimestamp = 500,
                addedVia = "CONVERSATION",
                lastInteractionTimestamp = 700,
                isPinned = true,
                status = ContactStatus.ACTIVE,
                isMyRelay = false,
            )
        seededContactB =
            ContactEntity(
                destinationHash = PEER_HASH,
                identityHash = IDENTITY_B,
                publicKey = null,
                customNickname = "B-nick",
                notes = null,
                tags = null,
                addedTimestamp = 600,
                addedVia = "MANUAL_PENDING",
                lastInteractionTimestamp = 0,
                isPinned = false,
                status = ContactStatus.PENDING_IDENTITY,
                isMyRelay = false,
            )
        database.contactDao().insertContact(seededContactA)
        database.contactDao().insertContact(seededContactB)
    }

    @Test
    fun `updatePeerName renames only the active identity conversation`() =
        runTest {
            conversationRepository.updatePeerName(PEER_HASH, "A-renamed")

            assertEquals(
                "A-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
            assertEquals(
                "B-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName,
            )
        }

    @Test
    fun `updatePeerName resolves the identity switched to before the call`() =
        runTest {
            database.localIdentityDao().setActive(IDENTITY_B)

            conversationRepository.updatePeerName(PEER_HASH, "B-renamed")

            assertEquals(
                "B-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName,
            )
            assertEquals(
                "A-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
        }

    @Test
    fun `updatePeerName without an active identity is a no-op`() =
        runTest {
            database.localIdentityDao().deactivateAll()

            conversationRepository.updatePeerName(PEER_HASH, "ignored")

            assertEquals(seededConversationA.peerName, database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName)
            assertEquals(seededConversationB.peerName, database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName)
        }

    @Test
    fun `updatePeerName for a missing conversation creates no rows`() =
        runTest {
            conversationRepository.updatePeerName("missing-peer", "ghost")

            assertNull(database.conversationDao().getConversation("missing-peer", IDENTITY_A))
            assertNull(database.conversationDao().getConversation("missing-peer", IDENTITY_B))
            assertEquals(
                "A-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
        }

    @Test
    fun `updatePeerName preserves every other conversation column`() =
        runTest {
            conversationRepository.updatePeerName(PEER_HASH, "A-renamed")

            val updated = database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)
            assertNotNull(updated)
            assertEquals("A-renamed", updated?.peerName)
            assertEquals(seededConversationA.identityHash, updated?.identityHash)
            assertArrayEquals(seededConversationA.peerPublicKey, updated?.peerPublicKey)
            assertEquals(seededConversationA.lastMessage, updated?.lastMessage)
            assertEquals(seededConversationA.lastMessageTimestamp, updated?.lastMessageTimestamp)
            assertEquals(seededConversationA.unreadCount, updated?.unreadCount)
            assertEquals(seededConversationA.lastSeenTimestamp, updated?.lastSeenTimestamp)
            assertArrayEquals(seededConversationA.lastMessageThreadId, updated?.lastMessageThreadId)
        }

    @Test
    fun `getContact returns the active identity contact with every column preserved`() =
        runTest {
            val contact = contactRepository.getContact(PEER_HASH)

            assertNotNull(contact)
            assertEquals(seededContactA, contact)
            // The other identity's row is untouched by the read.
            assertEquals(seededContactB, database.contactDao().getContact(PEER_HASH, IDENTITY_B))
        }

    @Test
    fun `getContact resolves the identity switched to before the call`() =
        runTest {
            database.localIdentityDao().setActive(IDENTITY_B)

            val contact = contactRepository.getContact(PEER_HASH)

            assertNotNull(contact)
            assertEquals(seededContactB, contact)
        }

    @Test
    fun `getContact without an active identity returns null`() =
        runTest {
            database.localIdentityDao().deactivateAll()

            assertNull(contactRepository.getContact(PEER_HASH))
        }

    @Test
    fun `getContact for an unknown destination returns null and writes nothing`() =
        runTest {
            assertNull(contactRepository.getContact("missing-peer"))

            assertEquals(seededContactA, database.contactDao().getContact(PEER_HASH, IDENTITY_A))
            assertEquals(seededContactB, database.contactDao().getContact(PEER_HASH, IDENTITY_B))
        }

    @Test
    fun `getContactForActiveIdentity returns the active identity contact and leaves the other row untouched`() =
        runTest {
            val contact = contactRepository.getContactForActiveIdentity(PEER_HASH)

            assertNotNull(contact)
            assertEquals(seededContactA, contact)
            assertEquals(seededContactB, database.contactDao().getContact(PEER_HASH, IDENTITY_B))
        }

    @Test
    fun `getContactForActiveIdentity follows identity switches and repeats`() =
        runTest {
            database.localIdentityDao().setActive(IDENTITY_B)
            assertEquals(seededContactB, contactRepository.getContactForActiveIdentity(PEER_HASH))

            database.localIdentityDao().setActive(IDENTITY_A)
            assertEquals(seededContactA, contactRepository.getContactForActiveIdentity(PEER_HASH))

            // Reads never mutate: both rows keep their seeded values.
            assertEquals(seededContactA, database.contactDao().getContact(PEER_HASH, IDENTITY_A))
            assertEquals(seededContactB, database.contactDao().getContact(PEER_HASH, IDENTITY_B))
        }

    @Test
    fun `getContactForActiveIdentity without an active identity returns null`() =
        runTest {
            database.localIdentityDao().deactivateAll()

            assertNull(contactRepository.getContactForActiveIdentity(PEER_HASH))
        }

    @Test
    fun `getContactForActiveIdentity for an unknown destination returns null`() =
        runTest {
            assertNull(contactRepository.getContactForActiveIdentity("missing-peer"))
        }

    @Test
    fun `getContactForActiveIdentity issues one scoped contacts query and no standalone identity lookup`() =
        runTest {
            recordedQueries.clear()

            val contact = contactRepository.getContactForActiveIdentity(PEER_HASH)

            assertNotNull(contact) // Positive database effect.
            val scopedReads = recordedQueries.filter { it.contains("from contacts") }
            assertEquals(1, scopedReads.size)
            // The scalar subquery inside the statement is the expected mechanism …
            assertTrue(scopedReads.single().contains("local_identities"))
            // … while a standalone active-identity SELECT is not.
            assertTrue(recordedQueries.none { it.contains("local_identities") && !it.contains("contacts") })
        }

    @Test
    fun `updatePeerNameForActiveIdentity renames only the active identity conversation`() =
        runTest {
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed")

            assertEquals(
                "A-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
            assertEquals(
                "B-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName,
            )
        }

    @Test
    fun `updatePeerNameForActiveIdentity follows identity switches and repeats`() =
        runTest {
            database.localIdentityDao().setActive(IDENTITY_B)
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "B-renamed")
            assertEquals(
                "B-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName,
            )
            assertEquals(
                "A-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )

            database.localIdentityDao().setActive(IDENTITY_A)
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed-again")
            assertEquals(
                "A-renamed-again",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
            assertEquals(
                "B-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName,
            )
        }

    @Test
    fun `updatePeerNameForActiveIdentity without an active identity is a no-op`() =
        runTest {
            database.localIdentityDao().deactivateAll()

            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "ignored")

            assertEquals(seededConversationA.peerName, database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName)
            assertEquals(seededConversationB.peerName, database.conversationDao().getConversation(PEER_HASH, IDENTITY_B)?.peerName)
        }

    @Test
    fun `updatePeerNameForActiveIdentity for a missing conversation creates no rows`() =
        runTest {
            conversationRepository.updatePeerNameForActiveIdentity("missing-peer", "ghost")

            assertNull(database.conversationDao().getConversation("missing-peer", IDENTITY_A))
            assertNull(database.conversationDao().getConversation("missing-peer", IDENTITY_B))
            assertEquals(
                "A-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
        }

    @Test
    fun `updatePeerNameForActiveIdentity preserves every other conversation column`() =
        runTest {
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed")

            val updated = database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)
            assertNotNull(updated)
            assertEquals("A-renamed", updated?.peerName)
            assertEquals(seededConversationA.identityHash, updated?.identityHash)
            assertArrayEquals(seededConversationA.peerPublicKey, updated?.peerPublicKey)
            assertEquals(seededConversationA.lastMessage, updated?.lastMessage)
            assertEquals(seededConversationA.lastMessageTimestamp, updated?.lastMessageTimestamp)
            assertEquals(seededConversationA.unreadCount, updated?.unreadCount)
            assertEquals(seededConversationA.lastSeenTimestamp, updated?.lastSeenTimestamp)
            assertArrayEquals(seededConversationA.lastMessageThreadId, updated?.lastMessageThreadId)
        }

    @Test
    fun `updatePeerNameForActiveIdentity issues UPDATE for identical names and renames changed names`() =
        runTest {
            // Identical name: the UPDATE must still be issued (no changed-name predicate).
            recordedQueries.clear()
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-label")
            assertEquals(1, recordedQueries.count { it.contains("update conversations") })
            assertEquals(
                "A-label",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )

            // Changed name: one UPDATE, renamed.
            recordedQueries.clear()
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed")
            assertEquals(1, recordedQueries.count { it.contains("update conversations") })
            assertEquals(
                "A-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
        }

    @Test
    fun `updatePeerNameForActiveIdentity writes no orphan conversation or peer key rows`() =
        runTest {
            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed")
            conversationRepository.updatePeerNameForActiveIdentity("missing-peer", "ghost")

            assertTrue(database.peerIdentityDao().getAllPeerIdentities().isEmpty())
            val conversationCount =
                database.conversationDao().getAllConversationsList(IDENTITY_A).size +
                    database.conversationDao().getAllConversationsList(IDENTITY_B).size
            assertEquals(2, conversationCount)
        }

    @Test
    fun `updatePeerNameForActiveIdentity issues one scoped conversations UPDATE and no standalone identity lookup`() =
        runTest {
            recordedQueries.clear()

            conversationRepository.updatePeerNameForActiveIdentity(PEER_HASH, "A-renamed")

            // Positive database effect.
            assertEquals(
                "A-renamed",
                database.conversationDao().getConversation(PEER_HASH, IDENTITY_A)?.peerName,
            )
            val scopedWrites = recordedQueries.filter { it.contains("update conversations") }
            assertEquals(1, scopedWrites.size)
            // The scalar subquery inside the statement is the expected mechanism …
            assertTrue(scopedWrites.single().contains("local_identities"))
            // … while a standalone active-identity SELECT is not.
            assertTrue(recordedQueries.none { it.contains("local_identities") && !it.contains("conversations") })
        }

    private fun identity(identityHash: String, isActive: Boolean) =
        LocalIdentityEntity(
            identityHash = identityHash,
            displayName = "Identity ${identityHash.takeLast(1).uppercase()}",
            destinationHash = "${identityHash}-destination",
            filePath = "/$identityHash.key",
            keyData = null,
            createdTimestamp = 1,
            lastUsedTimestamp = 1,
            isActive = isActive,
        )

    private companion object {
        const val IDENTITY_A = "identity-a"
        const val IDENTITY_B = "identity-b"
        const val PEER_HASH = "shared-peer-hash"
    }
}
