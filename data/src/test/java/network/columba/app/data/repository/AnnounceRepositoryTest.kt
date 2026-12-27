package network.columba.app.data.repository

import android.app.Application
import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.data.model.EnrichedAnnounce
import network.columba.app.data.model.InterfaceType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceRepositoryTest {
    private lateinit var database: ColumbaDatabase
    private lateinit var repository: AnnounceRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repository = AnnounceRepository(database.announceDao())
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun saveAnnounce_preservesRecentInterfaceTypesWhenCurrentPathChanges() =
        runTest {
            val destinationHash = "0123456789abcdef0123456789abcdef"
            val now = System.currentTimeMillis()

            saveTestAnnounce(
                destinationHash = destinationHash,
                receivingInterface = "RNodeInterface[Radio]",
                timestamp = now,
                hops = 2,
            )
            saveTestAnnounce(
                destinationHash = destinationHash,
                receivingInterface = "TCPClientInterface[Backbone]",
                timestamp = now + 1,
                hops = 1,
            )

            val updated = requireNotNull(repository.getAnnounceFlow(destinationHash).first())
            assertEquals(1, database.announceDao().getAnnounceCount())
            assertEquals("TCPClientInterface[Backbone]", updated.receivingInterface)
            assertEquals(
                setOf(InterfaceType.RNODE, InterfaceType.TCP_CLIENT),
                updated.recentInterfaceTypes,
            )

            val sightings = repository.getRecentInterfaceSightings(destinationHash).first()
            assertEquals(2, sightings.size)
            assertTrue(sightings.any { it.interfaceType == InterfaceType.RNODE && it.hops == 2 })
            assertTrue(sightings.any { it.interfaceType == InterfaceType.TCP_CLIENT && it.hops == 1 })

            // A newer non-matching row must not consume the first Paging slot and
            // produce a false-empty RNode page.
            saveTestAnnounce(
                destinationHash = "ffffffffffffffffffffffffffffffff",
                receivingInterface = "AndroidBLE[Nearby phone]",
                timestamp = now + 2_000,
                hops = 1,
            )
            val filteredRows =
                loadAnnouncePage(
                    interfaceTypes = listOf(InterfaceType.RNODE.storageName),
                    loadSize = 1,
                ).data
            assertEquals(listOf(destinationHash), filteredRows.map { it.destinationHash })
        }

    @Test
    fun olderOrEqualObservation_cannotRegressCurrentPathOrSightingMetadata() =
        runTest {
            val destinationHash = "00112233445566778899aabbccddeeff"
            val newest = System.currentTimeMillis()
            saveTestAnnounce(destinationHash, "RNodeInterface[Newest]", newest, hops = 1)
            saveTestAnnounce(destinationHash, "RNodeInterface[Older]", newest - 1, hops = 5)
            saveTestAnnounce(destinationHash, "RNodeInterface[Equal]", newest, hops = 4)

            val current = requireNotNull(repository.getAnnounceFlow(destinationHash).first())
            assertEquals("RNodeInterface[Newest]", current.receivingInterface)
            assertEquals(1, current.hops)

            val sighting = repository.getRecentInterfaceSightings(destinationHash).first().single()
            assertEquals("RNodeInterface[Newest]", sighting.receivingInterface)
            assertEquals(newest, sighting.lastSeenTimestamp)
            assertEquals(1, sighting.hops)
        }

    @Test
    fun metadataObservation_mergesFieldsWithoutAdvancingSightingOrRegressingNewerRow() =
        runTest {
            val destinationHash = "1234567890abcdef1234567890abcdef"
            val now = System.currentTimeMillis()
            saveTestAnnounce(destinationHash, "RNodeInterface[Radio]", now, hops = 2)
            val dao = database.announceDao()
            dao.updateFavoriteStatus(destinationHash, isFavorite = true, timestamp = now - 50)

            repository.saveAnnounceMetadata(
                destinationHash = destinationHash,
                peerName = "Path Metadata",
                publicKey = ByteArray(32) { (it + 1).toByte() },
                appData = null,
                hops = 4,
                timestamp = now + 1_000,
                nodeType = "PROPAGATION_NODE",
                receivingInterface = "TCPClientInterface[Path]",
                receivingInterfaceType = InterfaceType.TCP_CLIENT.storageName,
                aspect = "lxmf.propagation",
                propagationTransferLimitKb = 512,
            )

            val saved = requireNotNull(dao.getAnnounce(destinationHash))
            assertEquals("Path Metadata", saved.peerName)
            assertTrue(saved.isFavorite)
            assertEquals(now - 50, saved.favoritedTimestamp)
            assertEquals(512, saved.propagationTransferLimitKb)
            assertEquals(now, saved.lastSeenTimestamp)
            assertEquals(4, saved.hops)
            assertEquals(InterfaceType.TCP_CLIENT.storageName, saved.receivingInterfaceType)
            val sightings = dao.getRecentInterfaceSightings(destinationHash, 0L).first()
            assertEquals(2, sightings.size)
            val radioSighting = requireNotNull(sightings.firstOrNull { it.interfaceType == InterfaceType.RNODE.storageName })
            assertEquals(now, radioSighting.lastSeenTimestamp)
            val pathSighting = requireNotNull(sightings.firstOrNull { it.interfaceType == InterfaceType.TCP_CLIENT.storageName })
            assertEquals(0L, pathSighting.lastSeenTimestamp)
            assertEquals(4, pathSighting.hops)

            repository.saveAnnounceMetadata(
                destinationHash = destinationHash,
                peerName = "Path Metadata Two",
                publicKey = ByteArray(32) { (it + 1).toByte() },
                appData = null,
                hops = 3,
                timestamp = now + 2_000,
                nodeType = "PROPAGATION_NODE",
                receivingInterface = "TCPClientInterface[Path]",
                receivingInterfaceType = InterfaceType.TCP_CLIENT.storageName,
                aspect = "lxmf.propagation",
                propagationTransferLimitKb = null,
            )
            val merged = requireNotNull(dao.getAnnounce(destinationHash))
            assertEquals("Path Metadata Two", merged.peerName)
            assertEquals(512, merged.propagationTransferLimitKb)
            assertEquals(now, merged.lastSeenTimestamp)

            repository.saveAnnounceMetadata(
                destinationHash = destinationHash,
                peerName = "Stale Metadata",
                publicKey = ByteArray(32) { 0x7F.toByte() },
                appData = null,
                hops = 1,
                timestamp = now - 100,
                nodeType = "PROPAGATION_NODE",
                receivingInterface = "RNodeInterface[Stale]",
                receivingInterfaceType = InterfaceType.RNODE.storageName,
                aspect = "lxmf.propagation",
                propagationTransferLimitKb = 64,
            )
            val afterStale = requireNotNull(dao.getAnnounce(destinationHash))
            assertEquals("Path Metadata Two", afterStale.peerName)
            assertEquals(512, afterStale.propagationTransferLimitKb)
            assertEquals(now, afterStale.lastSeenTimestamp)
        }

    @Test
    fun staleSighting_isExcludedFromHistoryButFavoriteMatchesItsCurrentInterface() =
        runTest {
            val destinationHash = "fedcba9876543210fedcba9876543210"
            val staleTimestamp =
                System.currentTimeMillis() - AnnounceRepository.RECENT_INTERFACE_WINDOW_MS - 1

            saveTestAnnounce(
                destinationHash = destinationHash,
                receivingInterface = "RNodeInterface[Old Radio]",
                timestamp = staleTimestamp,
                hops = 3,
            )

            assertTrue(repository.getRecentInterfaceSightings(destinationHash).first().isEmpty())

            val dao = database.announceDao()
            dao.updateFavoriteStatus(destinationHash, isFavorite = true, timestamp = System.currentTimeMillis())
            dao.deleteStaleInterfaceSightings(System.currentTimeMillis() - AnnounceRepository.RECENT_INTERFACE_WINDOW_MS)

            val filteredRows =
                loadAnnouncePage(
                    interfaceTypes = listOf(InterfaceType.RNODE.storageName),
                    loadSize = 1,
                ).data
            assertEquals(listOf(destinationHash), filteredRows.map { it.destinationHash })
        }

    @Test
    fun importedFavorite_canonicalizesParentBeforeSightingExpires() =
        runTest {
            val destinationHash = "abababababababababababababababab"
            val staleTimestamp =
                System.currentTimeMillis() - AnnounceRepository.RECENT_INTERFACE_WINDOW_MS - 1
            val dao = database.announceDao()
            dao.insertAnnounces(
                listOf(
                    AnnounceEntity(
                        destinationHash = destinationHash,
                        peerName = "Imported peer",
                        publicKey = ByteArray(32) { it.toByte() },
                        appData = null,
                        hops = 2,
                        lastSeenTimestamp = staleTimestamp,
                        nodeType = "PEER",
                        receivingInterface = "AndroidBLE[Imported phone]",
                        receivingInterfaceType = "ANDROID_BLE",
                        isFavorite = true,
                        favoritedTimestamp = System.currentTimeMillis(),
                    ),
                ),
            )

            assertEquals(InterfaceType.BLE.storageName, dao.getAnnounce(destinationHash)?.receivingInterfaceType)
            dao.deleteStaleInterfaceSightings(System.currentTimeMillis() - AnnounceRepository.RECENT_INTERFACE_WINDOW_MS)

            val filteredRows =
                loadAnnouncePage(
                    interfaceTypes = listOf(InterfaceType.BLE.storageName),
                    loadSize = 1,
                ).data
            assertEquals(listOf(destinationHash), filteredRows.map { it.destinationHash })
        }

    @Test
    fun expiredHistoricalInterface_doesNotMatchCurrentPagingWindow() =
        runTest {
            val destinationHash = "cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd"
            val now = System.currentTimeMillis()
            saveTestAnnounce(
                destinationHash,
                "RNodeInterface[Expired radio]",
                now - AnnounceRepository.RECENT_INTERFACE_WINDOW_MS - 1_000,
                hops = 3,
            )
            saveTestAnnounce(destinationHash, "TCPClientInterface[Current path]", now, hops = 1)

            val rows =
                loadAnnouncePage(
                    interfaceTypes = listOf(InterfaceType.RNODE.storageName),
                    loadSize = 1,
                ).data
            assertTrue(rows.isEmpty())
        }

    @Test
    fun getSavedPropagationNodes_returnsOnlySavedContactsOfThatIdentity() =
        runTest {
            val dao = database.announceDao()
            val contacts = database.contactDao()
            val identities = database.localIdentityDao()
            val now = System.currentTimeMillis()
            // Seed the active identity so the contact FK (identityHash -> local_identities) holds.
            identities.insert(
                LocalIdentityEntity(
                    identityHash = "id1",
                    displayName = "main",
                    destinationHash = "mydest",
                    filePath = "/keys/main.key",
                    createdTimestamp = now,
                    lastUsedTimestamp = now,
                    isActive = true,
                )
            )
            // Two propagation-node announces: one saved by the active identity, one not.
            dao.upsertAnnounce(
                AnnounceEntity(
                    destinationHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                    peerName = "Saved relay",
                    publicKey = ByteArray(32) { 0x01 },
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = now,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "RNodeInterface[Radio]",
                )
            )
            dao.upsertAnnounce(
                AnnounceEntity(
                    destinationHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    peerName = "Unserved relay",
                    publicKey = ByteArray(32) { 0x02 },
                    appData = null,
                    hops = 2,
                    lastSeenTimestamp = now,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "RNodeInterface[Radio]",
                )
            )
            // Save only the first as a contact for identity "id1".
            contacts.insertContact(
                ContactEntity(
                    destinationHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                    identityHash = "id1",
                    publicKey = ByteArray(32) { 0x01 },
                    addedTimestamp = now,
                    addedVia = "ANNOUNCE",
                )
            )

            val saved = repository.getSavedPropagationNodes("id1").first()

            assertEquals(1, saved.size)
            assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", saved[0].destinationHash)
            assertEquals("Saved relay", saved[0].peerName)
        }

    @Test
    fun keysetPaging_keepsLoadedRowsStableWhenNewerRowArrives() =
        runTest {
            val now = System.currentTimeMillis()
            repeat(4) { i ->
                saveTestAnnounce("peer$i".hash32(), "TCPClientInterface[A]", now - i, hops = 1)
            }

            val firstPage = loadAnnouncePage(nodeTypes = listOf("PEER"), loadSize = 2)
            assertEquals(
                listOf("peer0".hash32(), "peer1".hash32()),
                firstPage.data.map { it.destinationHash },
            )

            // A new announce lands at the top of the stream while the user is on page 1.
            saveTestAnnounce("peer9".hash32(), "TCPClientInterface[A]", now + 10_000, hops = 1)

            val nextPage =
                loadAnnouncePage(
                    nodeTypes = listOf("PEER"),
                    loadSize = 2,
                    cursor = firstPage.nextKey,
                )
            assertEquals(
                listOf("peer2".hash32(), "peer3".hash32()),
                nextPage.data.map { it.destinationHash },
            )
        }

    @Test
    fun keysetPaging_prependReturnsNewerRowsInListOrder() =
        runTest {
            val now = System.currentTimeMillis()
            repeat(4) { i ->
                saveTestAnnounce("peer$i".hash32(), "TCPClientInterface[A]", now - i, hops = 1)
            }
            val firstPage = loadAnnouncePage(nodeTypes = listOf("PEER"), loadSize = 2)
            assertEquals("The refresh page is the top of the list", null, firstPage.prevKey)

            // Three newer rows land while the user is reading an append page.
            saveTestAnnounce("peer7".hash32(), "TCPClientInterface[A]", now + 10_000, hops = 1)
            saveTestAnnounce("peer8".hash32(), "TCPClientInterface[A]", now + 20_000, hops = 1)
            saveTestAnnounce("peer9".hash32(), "TCPClientInterface[A]", now + 30_000, hops = 1)

            val topRow = firstPage.data.first()
            val topCursor = AnnounceCursor(topRow.lastSeenTimestamp, topRow.destinationHash)
            val prepended =
                loadAnnouncePage(
                    nodeTypes = listOf("PEER"),
                    loadSize = 2,
                    cursor = topCursor,
                    isAppend = false,
                )
            // The LIMIT must keep the rows nearest the cursor, not the newest overall,
            // and they come back in list order.
            assertEquals(
                listOf("peer8".hash32(), "peer7".hash32()),
                prepended.data.map { it.destinationHash },
            )

            val olderPrepend =
                loadAnnouncePage(
                    nodeTypes = listOf("PEER"),
                    loadSize = 2,
                    cursor = requireNotNull(prepended.prevKey),
                    isAppend = false,
                )
            assertEquals(listOf("peer9".hash32()), olderPrepend.data.map { it.destinationHash })
            assertEquals(null, olderPrepend.prevKey)
        }

    @Test
    fun metadataOnlyRow_isCountedWhenEmptyStreamHasNoFloor() =
        runTest {
            val destinationHash = "abcdef1234567890abcdef1234567890"
            repository.saveAnnounceMetadata(
                destinationHash = destinationHash,
                peerName = "Path Peer",
                publicKey = ByteArray(32) { 0x31.toByte() },
                appData = null,
                hops = 2,
                timestamp = 1_000L,
                nodeType = "PEER",
                receivingInterface = "TCPClientInterface[Path]",
                receivingInterfaceType = InterfaceType.TCP_CLIENT.storageName,
                aspect = "lxmf.delivery",
            )

            val row = requireNotNull(database.announceDao().getAnnounce(destinationHash))
            assertEquals(0L, row.lastSeenTimestamp)
            val sighting = database.announceDao().getRecentInterfaceSightings(destinationHash, 0L).first().single()
            assertEquals(0L, sighting.lastSeenTimestamp)

            val count =
                repository
                    .observeAnnounceCountNewerThan(
                        sinceTimestamp = null,
                        sinceHash = "",
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ).first()
            assertEquals("Metadata-only peer is counted when there is no paging floor", 1, count)
        }

    @Test
    fun newArrivalQueries_respectNodeTypeFilterAndTopOfStreamFloor() =
        runTest {
            val now = System.currentTimeMillis()
            saveTestAnnounce("peera".hash32(), "TCPClientInterface[A]", now, hops = 1)
            saveTestAnnounce("nodea".hash32(), "TCPClientInterface[A]", now + 1, hops = 1, nodeType = "NODE")

            val floor =
                requireNotNull(
                    repository.getArrivalFloor(
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ),
                )
            assertEquals("PEER-only floor ignores the newer NODE row", now, floor.lastSeenTimestamp)
            assertEquals("Floor is the top row's hash, the paging tie-break", "peera".hash32(), floor.destinationHash)

            saveTestAnnounce("peerz".hash32(), "TCPClientInterface[A]", now + 2, hops = 1)
            saveTestAnnounce("nodez".hash32(), "TCPClientInterface[A]", now + 3, hops = 1, nodeType = "NODE")

            val count =
                repository
                    .observeAnnounceCountNewerThan(
                        sinceTimestamp = floor.lastSeenTimestamp,
                        sinceHash = floor.destinationHash,
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ).first()
            assertEquals("Only the newer PEER row sorts above the floor", 1, count)
        }

    @Test
    fun arrivalsBelowTheFloor_areNotCounted() =
        runTest {
            val now = System.currentTimeMillis()
            saveTestAnnounce("peera".hash32(), "TCPClientInterface[A]", now, hops = 1)
            val floor =
                requireNotNull(
                    repository.getArrivalFloor(
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ),
                )

            // Saved after the floor but with an older timestamp: it sorts below the top of the
            // stream, so it never displaces a card above the anchor and owes no hint. The
            // counter promises only rows a reload reveals at the top.
            saveTestAnnounce("peerl".hash32(), "TCPClientInterface[A]", now - 30_000, hops = 1)

            val count =
                repository
                    .observeAnnounceCountNewerThan(
                        sinceTimestamp = floor.lastSeenTimestamp,
                        sinceHash = floor.destinationHash,
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ).first()
            assertEquals("Older-timestamp arrival sorts below the floor", 0, count)
        }

    @Test
    fun sameTimestampSmallerHash_sortsAboveTheFloor() =
        runTest {
            val now = System.currentTimeMillis()
            // CRC32 hashes: peerb c3a10228, peerd 2ac2a71d.
            saveTestAnnounce("peerb".hash32(), "TCPClientInterface[A]", now, hops = 1)
            val floor =
                requireNotNull(
                    repository.getArrivalFloor(
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ),
                )

            // Same millisecond, smaller hash: paging order puts it above the floor row, so the
            // counter must see it and a reload must reveal it at the top.
            saveTestAnnounce("peerd".hash32(), "TCPClientInterface[A]", now, hops = 1)

            val count =
                repository
                    .observeAnnounceCountNewerThan(
                        sinceTimestamp = floor.lastSeenTimestamp,
                        sinceHash = floor.destinationHash,
                        nodeTypes = listOf("PEER"),
                        searchQuery = "",
                        interfaceTypes = emptyList(),
                    ).first()
            assertEquals("Same-timestamp row with a smaller hash sorts above", 1, count)
        }

    @Test
    fun findAnnounceByIdentityHash_returnsLxmfAnnounceAmongOtherAspects() =
        runTest {
            val identityHash = "0123456789abcdef0123456789abcdef"
            val otherIdentityHash = "fedcba9876543210fedcba9876543210"
            val dao = database.announceDao()
            dao.insertAnnounces(
                listOf(
                    identityAnnounceEntity("11111111111111111111111111111111", identityHash, "lxmf.delivery", 1_000L, "Lxmf peer"),
                    identityAnnounceEntity("22222222222222222222222222222222", identityHash, "lxst.telephony", 2_000L, "Telephony peer"),
                    identityAnnounceEntity("33333333333333333333333333333333", otherIdentityHash, "lxmf.delivery", 3_000L, "Other peer"),
                ),
            )

            val announce = requireNotNull(repository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery"))

            assertEquals("11111111111111111111111111111111", announce.destinationHash)
            assertEquals("Lxmf peer", announce.peerName)
        }

    @Test
    fun findAnnounceByIdentityHash_picksMostRecentByLastSeen() =
        runTest {
            val identityHash = "00112233445566778899aabbccddeeff"
            val dao = database.announceDao()
            dao.insertAnnounces(
                listOf(
                    identityAnnounceEntity("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", identityHash, "lxmf.delivery", 100L, "Older peer"),
                    identityAnnounceEntity("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", identityHash, "lxmf.delivery", 200L, "Newer peer"),
                ),
            )

            val announce = requireNotNull(repository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery"))

            assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", announce.destinationHash)
        }

    @Test
    fun findAnnounceByIdentityHash_lowercasesInput() =
        runTest {
            val identityHash = "0123456789abcdef0123456789abcdef"
            val dao = database.announceDao()
            dao.insertAnnounces(
                listOf(
                    identityAnnounceEntity("cccccccccccccccccccccccccccccccc", identityHash, "lxmf.delivery", 100L, "Uppercase peer"),
                ),
            )

            val announce = requireNotNull(repository.findAnnounceByIdentityHash(identityHash.uppercase(), "lxmf.delivery"))

            assertEquals("cccccccccccccccccccccccccccccccc", announce.destinationHash)
        }

    @Test
    fun findAnnounceByIdentityHash_returnsEnrichedIconAppearance() =
        runTest {
            val identityHash = "0123456789abcdef0123456789abcdef"
            val destinationHash = "dddddddddddddddddddddddddddddddd"
            database.announceDao().insertAnnounces(
                listOf(
                    identityAnnounceEntity(destinationHash, identityHash, "lxmf.delivery", 100L, "Icon peer"),
                ),
            )
            database.peerIconDao().upsertIcon(
                PeerIconEntity(
                    destinationHash = destinationHash,
                    iconName = "star",
                    foregroundColor = "FFFFFF",
                    backgroundColor = "123456",
                    updatedTimestamp = 1L,
                ),
            )

            val announce = requireNotNull(repository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery"))

            assertEquals("star", announce.iconName)
            assertEquals("FFFFFF", announce.iconForegroundColor)
            assertEquals("123456", announce.iconBackgroundColor)
        }

    @Test
    fun findAnnounceByDestinationHashAndAspect_rejectsOtherAspectsAndCarriesIcon() =
        runTest {
            val lxmfHash = "11111111111111111111111111111111"
            val telephonyHash = "22222222222222222222222222222222"
            database.announceDao().insertAnnounces(
                listOf(
                    identityAnnounceEntity(lxmfHash, "0123456789abcdef0123456789abcdef", "lxmf.delivery", 100L, "Lxmf peer"),
                    identityAnnounceEntity(telephonyHash, "0123456789abcdef0123456789abcdef", "lxst.telephony", 200L, "Call peer"),
                ),
            )
            database.peerIconDao().upsertIcon(
                PeerIconEntity(
                    destinationHash = lxmfHash,
                    iconName = "star",
                    foregroundColor = "FFFFFF",
                    backgroundColor = "123456",
                    updatedTimestamp = 1L,
                ),
            )

            val announce = requireNotNull(repository.findAnnounceByDestinationHashAndAspect(lxmfHash, "lxmf.delivery"))

            assertEquals("star", announce.iconName)
            assertEquals("FFFFFF", announce.iconForegroundColor)
            assertEquals("123456", announce.iconBackgroundColor)
            assertNull(repository.findAnnounceByDestinationHashAndAspect(telephonyHash, "lxmf.delivery"))
        }

    @Test
    fun searchAnnouncesByAspects_filtersAspectAndLimitsRowsInSql() =
        runTest {
            val identityHash = "0123456789abcdef0123456789abcdef"
            val otherIdentityHash = "fedcba9876543210fedcba9876543210"
            database.announceDao().insertAnnounces(
                listOf(
                    identityAnnounceEntity("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", identityHash, "lxmf.delivery", 1_000L, "Peer One"),
                    identityAnnounceEntity("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", identityHash, "lxmf.delivery", 2_000L, "Peer Two"),
                    identityAnnounceEntity("cccccccccccccccccccccccccccccccc", identityHash, "lxmf.delivery", 3_000L, "Peer Three"),
                    identityAnnounceEntity("dddddddddddddddddddddddddddddddd", otherIdentityHash, "lxst.telephony", 4_000L, "Peer Telephony"),
                ),
            )
            database.peerIconDao().upsertIcon(
                PeerIconEntity(
                    destinationHash = "cccccccccccccccccccccccccccccccc",
                    iconName = "star",
                    foregroundColor = "FFFFFF",
                    backgroundColor = "123456",
                    updatedTimestamp = 1L,
                ),
            )

            val rows = repository.searchAnnouncesByAspects("Peer", listOf("lxmf.delivery"), limit = 2).first()

            assertEquals(
                listOf("cccccccccccccccccccccccccccccccc", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"),
                rows.map { it.destinationHash },
            )
            assertEquals("star", rows.first().iconName)
            assertTrue(rows.none { it.aspect != "lxmf.delivery" })
        }

    private fun identityAnnounceEntity(
        destinationHash: String,
        computedIdentityHash: String,
        aspect: String,
        timestamp: Long,
        peerName: String,
    ) = AnnounceEntity(
        destinationHash = destinationHash,
        peerName = peerName,
        publicKey = ByteArray(32) { it.toByte() },
        appData = null,
        hops = 2,
        lastSeenTimestamp = timestamp,
        nodeType = "PEER",
        receivingInterface = "TCPClientInterface[Test]",
        aspect = aspect,
        computedIdentityHash = computedIdentityHash,
    )

    private fun String.hash32(): String = "%032x".format(java.util.zip.CRC32().apply { update(toByteArray()) }.value)

    private suspend fun loadAnnouncePage(
        interfaceTypes: List<String> = emptyList(),
        nodeTypes: List<String> = emptyList(),
        searchQuery: String = "",
        loadSize: Int = 30,
        cursor: AnnounceCursor? = null,
        isAppend: Boolean = true,
    ): PagingSource.LoadResult.Page<AnnounceCursor, EnrichedAnnounce> =
        AnnouncePagingSource(
            announceDao = database.announceDao(),
            nodeTypes = nodeTypes,
            searchQuery = searchQuery,
            interfaceTypes = interfaceTypes,
        ).load(
            when {
                cursor == null ->
                    PagingSource.LoadParams.Refresh(
                        key = null,
                        loadSize = loadSize,
                        placeholdersEnabled = false,
                    )
                isAppend ->
                    PagingSource.LoadParams.Append(
                        key = cursor,
                        loadSize = loadSize,
                        placeholdersEnabled = false,
                    )
                else ->
                    PagingSource.LoadParams.Prepend(
                        key = cursor,
                        loadSize = loadSize,
                        placeholdersEnabled = false,
                    )
            },
        ) as PagingSource.LoadResult.Page

    private suspend fun saveTestAnnounce(
        destinationHash: String,
        receivingInterface: String,
        timestamp: Long,
        hops: Int,
        nodeType: String = "PEER",
    ) {
        repository.saveAnnounce(
            destinationHash = destinationHash,
            peerName = "Test peer",
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = hops,
            timestamp = timestamp,
            nodeType = nodeType,
            receivingInterface = receivingInterface,
            receivingInterfaceType = InterfaceType.fromName(receivingInterface).storageName,
            aspect = "lxmf.delivery",
        )
    }
}
