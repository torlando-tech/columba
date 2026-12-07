package network.columba.app.migration

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.database.InterfaceDatabase
import network.columba.app.data.database.dao.InterfaceDao
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.util.TextSanitizer
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.PropagationNodeManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Threads must survive backup export/import (v9 bundles): message rows keep
 * their `threadId` membership and thread rows (title, root, archive) restore.
 * Pre-v9 bundles must still import with every message in Main.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@Suppress("NoRelaxedMocks") // Migration collaborators are irrelevant to the Room import assertions.
class MigrationThreadImportTest {
    private lateinit var context: Context
    private lateinit var database: ColumbaDatabase
    private lateinit var importer: MigrationImporter
    private val json = Json { encodeDefaults = true }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java).allowMainThreadQueries().build()
        val interfaceDao = mockk<InterfaceDao>(relaxed = true)
        every { interfaceDao.getAllInterfaces() } returns flowOf(emptyList())
        val interfaceDatabase = mockk<InterfaceDatabase>(relaxed = true)
        every { interfaceDatabase.interfaceDao() } returns interfaceDao
        importer =
            MigrationImporter(
                context = context,
                database = database,
                interfaceDatabase = interfaceDatabase,
                settingsRepository = mockk<SettingsRepository>(relaxed = true),
                propagationNodeManager = mockk<PropagationNodeManager>(relaxed = true),
                keyEncryptor = mockk<IdentityKeyEncryptor>(relaxed = true),
            )
        runTest {
            database.localIdentityDao().insert(
                LocalIdentityEntity(
                    identityHash = LOCAL_IDENTITY,
                    displayName = "Local",
                    destinationHash = "local-destination",
                    filePath = "/identity/local",
                    keyData = null,
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                ),
            )
        }
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun `v9 import restores thread rows and message membership`() =
        runTest {
            requireSuccess(importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(zip(bundle()))))

            val threaded = database.messageDao().getMessageById("msg-threaded", LOCAL_IDENTITY)
            assertArrayEquals(THREAD_BYTES, threaded?.threadId)
            assertNull(database.messageDao().getMessageById("msg-root", LOCAL_IDENTITY)?.threadId)

            val thread = database.threadDao().getThread(LOCAL_IDENTITY, PEER, THREAD_BYTES)
            assertEquals("Trip budget", thread?.title)
            assertEquals("msg-root", thread?.rootMessageId)
            assertEquals(900L, thread?.archivedAt)
            assertEquals(200L, thread?.lastActivityAt)
        }

    @Test
    fun `reimport is idempotent and restores the bundle thread state`() =
        runTest {
            requireSuccess(importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(zip(bundle()))))
            requireSuccess(importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(zip(bundle()))))

            val thread = database.threadDao().getThread(LOCAL_IDENTITY, PEER, THREAD_BYTES)
            assertEquals("Trip budget", thread?.title)
            assertEquals(900L, thread?.archivedAt)
            assertArrayEquals(THREAD_BYTES, database.messageDao().getMessageById("msg-threaded", LOCAL_IDENTITY)?.threadId)
        }

    @Test
    fun `pre-v9 bundle without thread fields imports everything to Main`() =
        runTest {
            val manifest =
                json.parseToJsonElement(json.encodeToString(bundle())).jsonObject.toMutableMap()
            manifest["version"] = JsonPrimitive(8)
            manifest.remove("threads")
            manifest["messages"] =
                JsonArray(
                    manifest.getValue("messages").jsonArray.map { message ->
                        JsonObject(message.jsonObject.toMutableMap().apply { remove("threadId") })
                    },
                )
            requireSuccess(
                importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(zipManifest(JsonObject(manifest).toString()))),
            )

            assertNull(database.messageDao().getMessageById("msg-threaded", LOCAL_IDENTITY)?.threadId)
            assertNull(database.threadDao().getThread(LOCAL_IDENTITY, PEER, THREAD_BYTES))
        }

    @Test
    fun `imported preview keeps Main as its target when a thread reply is newer`() =
        runTest {
            // The bundle's preview is the older Main message; the newest message
            // in that chat is the thread reply. Ordering by newest would point the
            // card at the thread, which is where the preview is not.
            requireSuccess(importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(zip(bundle()))))

            val imported = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("Root message", imported?.lastMessage)
            assertNull(imported?.lastMessageThreadId)
        }

    @Test
    fun `imported preview carries the thread of the message it came from`() =
        runTest {
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "In the thread",
                                    previewTimestamp = 200L,
                                    previewThreadId = THREAD_HEX,
                                ),
                            ),
                        ),
                ),
            )

            val imported = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("In the thread", imported?.lastMessage)
            assertArrayEquals(THREAD_BYTES, imported?.lastMessageThreadId)
        }

    @Test
    fun `import does not retarget chats it never carried`() =
        runTest {
            // A live chat the bundle does not contain: its preview is an older
            // Main message that happened to save after a newer thread reply, so
            // Main is the right target and only save order could have known it.
            database.conversationDao().insertConversationIgnore(
                ConversationEntity(
                    peerHash = OTHER_PEER,
                    identityHash = LOCAL_IDENTITY,
                    peerName = "Other",
                    peerPublicKey = null,
                    lastMessage = "older main message",
                    lastMessageTimestamp = 100L,
                ),
            )
            database.messageDao().insertMessage(
                MessageEntity(
                    id = "other-main",
                    conversationHash = OTHER_PEER,
                    identityHash = LOCAL_IDENTITY,
                    content = "older main message",
                    timestamp = 100L,
                    isFromMe = true,
                ),
            )
            database.messageDao().insertMessage(
                MessageEntity(
                    id = "other-threaded",
                    conversationHash = OTHER_PEER,
                    identityHash = LOCAL_IDENTITY,
                    content = "newer thread reply",
                    timestamp = 200L,
                    isFromMe = false,
                    threadId = THREAD_BYTES,
                ),
            )

            val bundleBytes =
                zip(
                    bundle(
                        previewContent = "In the thread",
                        previewTimestamp = 200L,
                        version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                    ),
                )

            requireSuccess(importer.importData(Uri.EMPTY, cachedZipFile = tempZipFile(bundleBytes)))

            val untouched = database.conversationDao().getConversation(OTHER_PEER, LOCAL_IDENTITY)
            assertEquals("older main message", untouched?.lastMessage)
            assertNull("a chat outside the bundle must keep its preview thread", untouched?.lastMessageThreadId)
            // Positive control: the repair did run, for the chat the bundle carried.
            assertArrayEquals(
                THREAD_BYTES,
                database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)?.lastMessageThreadId,
            )
        }

    @Test
    fun `pre-v10 preview text pairs the card with the thread it came from`() =
        runTest {
            // Bundles before v10 carry no preview thread, so the pairing comes
            // from the preview text matching the message that produced it.
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "In the thread",
                                    previewTimestamp = 200L,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            assertArrayEquals(
                THREAD_BYTES,
                database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)?.lastMessageThreadId,
            )
        }

    @Test
    fun `pre-v10 import pairs a preview truncated after deletion with its thread`() =
        runTest {
            // Deleting the newest message rebuilds the preview with
            // sanitizePreview, keeping only its first 100 characters. A pre-v10
            // bundle carries no preview thread, so the repair must still pair the
            // shortened preview with the thread of the longer message it came from.
            val longContent = "Trip budget update: the deposit is confirmed. ".repeat(3)
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = TextSanitizer.sanitizePreview(longContent),
                                    previewTimestamp = 200L,
                                    threadedContent = longContent,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            assertArrayEquals(
                THREAD_BYTES,
                database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)?.lastMessageThreadId,
            )
        }

    @Test
    fun `pre-v10 import pairs a preview truncated across an emoji with its thread`() =
        runTest {
            // sanitizePreview truncates in UTF-16 code units, so a preview cut
            // across an emoji is shorter in characters than MAX_PREVIEW_LENGTH.
            // SQLite substr counts characters, so the repair must truncate the
            // candidate content to the preview's own length, not a fixed 100,
            // or the emoji preview never matches and the card opens Main.
            val emojiContent = "😀" + "a".repeat(99)
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = TextSanitizer.sanitizePreview(emojiContent),
                                    previewTimestamp = 200L,
                                    threadedContent = emojiContent,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            assertArrayEquals(
                THREAD_BYTES,
                database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)?.lastMessageThreadId,
            )
        }

    @Test
    fun `received preview keeps its thread when the bundle lost the arrival time`() =
        runTest {
            // The preview is a received thread message: the source device stored
            // its arrival time (5555) beside the preview, but a bundle exports
            // only send times, so no imported row sits at that instant. Matching
            // on the instant found nothing and left the card on Main.
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "In the thread",
                                    previewTimestamp = 5555L,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            val restored = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("In the thread", restored?.lastMessage)
            assertArrayEquals(THREAD_BYTES, restored?.lastMessageThreadId)
        }

    @Test
    fun `Main preview keeps opening Main when the bundle lost the arrival time`() =
        runTest {
            // Same lost arrival time, preview from Main: the text matches the
            // Main message, so the card stays on Main instead of following the
            // newer thread reply.
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "Root message",
                                    previewTimestamp = 5555L,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            val restored = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("Root message", restored?.lastMessage)
            assertNull(restored?.lastMessageThreadId)
        }

    @Test
    fun `received preview keeps its thread when a Main row lands on the lost arrival time`() =
        runTest {
            // The preview is a received thread message ("OK", sent 200,
            // arrived 300). A bundle exports send times only, so the thread
            // row sits at 200, not at the preview's stored instant 300 - but
            // Main's "OK thanks" (sent 300) does sit there and starts with
            // the preview. Filtering the instant vetoed the identical thread
            // row while the identical-row rule vetoed that Main row,
            // rejecting every candidate and opening Main; ranking keeps the
            // identical row.
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "OK",
                                    threadedContent = "OK",
                                    previewTimestamp = 300L,
                                    rootContent = "OK thanks",
                                    rootTimestamp = 300L,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            val restored = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("OK", restored?.lastMessage)
            assertArrayEquals(THREAD_BYTES, restored?.lastMessageThreadId)
        }

    @Test
    fun `Main preview keeps opening Main when a thread reply starts with its text`() =
        runTest {
            // Same lost arrival time, but the newer thread reply starts with the
            // preview's words. Matching a short preview by prefix would bind it to
            // that reply and open a thread the preview is not in, so a preview
            // below the truncation limit must match a message exactly.
            requireSuccess(
                importer.importData(
                    Uri.EMPTY,
                    cachedZipFile =
                        tempZipFile(
                            zip(
                                bundle(
                                    previewContent = "Root message",
                                    threadedContent = "Root message thanks",
                                    previewTimestamp = 5555L,
                                    version = MigrationBundle.PREVIEW_THREAD_FIELD_VERSION - 1,
                                ),
                            ),
                        ),
                ),
            )

            val restored = database.conversationDao().getConversation(PEER, LOCAL_IDENTITY)
            assertEquals("Root message", restored?.lastMessage)
            assertNull(restored?.lastMessageThreadId)
        }

    private fun bundle(
        previewContent: String = "Root message",
        threadedContent: String = "In the thread",
        previewTimestamp: Long = 100L,
        previewThreadId: String? = null,
        version: Int = MigrationBundle.CURRENT_VERSION,
        rootContent: String = "Root message",
        rootTimestamp: Long = 100L,
    ): MigrationBundle =
        MigrationBundle(
            version = version,
            identities = emptyList(),
            conversations =
                listOf(
                    ConversationExport(
                        peerHash = PEER,
                        identityHash = LOCAL_IDENTITY,
                        peerName = "Peer",
                        peerPublicKey = null,
                        lastMessage = previewContent,
                        lastMessageTimestamp = previewTimestamp,
                        unreadCount = 0,
                        lastSeenTimestamp = 0L,
                        lastMessageThreadId = previewThreadId,
                    ),
                ),
            messages =
                listOf(
                    MessageExport(
                        id = "msg-root",
                        conversationHash = PEER,
                        identityHash = LOCAL_IDENTITY,
                        content = rootContent,
                        timestamp = rootTimestamp,
                        isFromMe = true,
                        status = "sent",
                        isRead = true,
                        fieldsJson = null,
                    ),
                    MessageExport(
                        id = "msg-threaded",
                        conversationHash = PEER,
                        identityHash = LOCAL_IDENTITY,
                        content = threadedContent,
                        timestamp = 200L,
                        isFromMe = true,
                        status = "sent",
                        isRead = true,
                        fieldsJson = null,
                        threadId = THREAD_HEX,
                    ),
                ),
            threads =
                listOf(
                    ThreadExport(
                        threadId = THREAD_HEX,
                        conversationHash = PEER,
                        identityHash = LOCAL_IDENTITY,
                        rootMessageId = "msg-root",
                        title = "Trip budget",
                        createdAt = 150L,
                        lastActivityAt = 200L,
                        archivedAt = 900L,
                    ),
                ),
            contacts = emptyList(),
            settings = SettingsExport(),
        )

    private fun requireSuccess(result: ImportResult): ImportResult.Success =
        result as? ImportResult.Success
            ?: error("Expected successful import, got $result")

    private fun zip(bundle: MigrationBundle): ByteArray = zipManifest(json.encodeToString(bundle))

    private fun zipManifest(manifest: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun tempZipFile(bytes: ByteArray): File {
        val file = File.createTempFile("thread_transfer_", ".zip", context.cacheDir)
        file.writeBytes(bytes)
        file.deleteOnExit()
        return file
    }

    private companion object {
        const val LOCAL_IDENTITY = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val PEER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val OTHER_PEER = "cccccccccccccccccccccccccccccccc"
        const val THREAD_HEX = "0123456789abcdef0123456789abcdef"
        val THREAD_BYTES: ByteArray =
            ByteArray(16) {
                THREAD_HEX.substring(it * 2, it * 2 + 2).toInt(16).toByte()
            }
    }
}
