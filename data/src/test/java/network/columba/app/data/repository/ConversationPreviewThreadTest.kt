package network.columba.app.data.repository

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.storage.AttachmentStorageManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The chat-list card opens the thread its preview came from, so the conversation
 * row has to record that thread every time it records the preview.
 *
 * The preview is the message that saved last, which is not the newest one: an
 * outgoing Main message can wait on the interface lookup while a newer thread
 * reply is saved, then take over the preview when it finally lands. Deriving the
 * card's destination from per-thread last-message timestamps kept naming the
 * thread, and tapping the Main preview opened a thread that did not contain the
 * previewed message (Greptile P1 on PR #1374). Both facts now commit in the same
 * write, so they cannot drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConversationPreviewThreadTest {
    private lateinit var db: ColumbaDatabase
    private lateinit var repository: ConversationRepository

    private val identityHash = "local-identity-hash"
    private val peerHash = "peer-hash"
    private val threadId = ByteArray(16) { (it + 1).toByte() }

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repository =
            ConversationRepository(
                db.conversationDao(),
                db.messageDao(),
                db.peerIdentityDao(),
                db.localIdentityDao(),
                AttachmentStorageManager(context),
                db.draftDao(),
                db.threadDao(),
                db,
            )
        runBlocking {
            db.localIdentityDao().insert(
                LocalIdentityEntity(
                    identityHash = identityHash,
                    displayName = "Test",
                    destinationHash = "dest",
                    filePath = "",
                    createdTimestamp = 1,
                    lastUsedTimestamp = 1,
                    isActive = true,
                ),
            )
        }
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `preview records the thread of the message it shows`() =
        runBlocking {
            save("thread reply", timestamp = 2_000L, thread = threadId)

            assertEquals("thread reply", row().lastMessage)
            assertArrayEquals(threadId, row().lastMessageThreadId)
        }

    @Test
    fun `a late-saved older message moves preview and target together`() =
        runBlocking {
            save("thread reply", timestamp = 2_000L, thread = threadId)
            // Older message, saved second: it owns the preview, so the card opens Main.
            save("main text", timestamp = 1_000L, thread = null)

            assertEquals("main text", row().lastMessage)
            assertNull("the preview is a Main message, so the card must open Main", row().lastMessageThreadId)
        }

    @Test
    fun `deleting the previewed message moves the target to the message left behind`() =
        runBlocking {
            save("thread reply", timestamp = 2_000L, thread = threadId)
            val main =
                save("main text", timestamp = 1_000L, thread = null)
            // Deleting the previewed message rebuilds both halves from the survivor,
            // which is the thread message again.
            repository.deleteMessage(main.id, peerHash)

            assertEquals("thread reply", row().lastMessage)
            assertArrayEquals(threadId, row().lastMessageThreadId)
        }

    @Test
    fun `chat-list query carries the preview thread`() =
        runBlocking {
            save("thread reply", timestamp = 2_000L, thread = threadId)

            val enriched = db.conversationDao().getEnrichedConversations(identityHash).first().single()
            assertEquals("thread reply", enriched.lastMessage)
            assertArrayEquals(threadId, enriched.lastMessageThreadId)
        }

    private suspend fun row() =
        db.conversationDao()
            .getConversation(peerHash, identityHash) ?: error("conversation row missing")

    private suspend fun save(
        content: String,
        timestamp: Long,
        thread: ByteArray?,
    ): Message {
        val message =
            Message(
                id = "message-$content",
                destinationHash = peerHash,
                content = content,
                timestamp = timestamp,
                isFromMe = thread == null,
                threadId = thread,
            )
        repository.saveMessage(peerHash = peerHash, peerName = "Peer", message = message)
        return message
    }
}
