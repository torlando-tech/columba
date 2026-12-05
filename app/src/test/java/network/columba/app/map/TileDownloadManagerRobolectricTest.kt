package network.columba.app.map

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.viewmodel.UiMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Robolectric-based tests for TileDownloadManager Android-specific operations.
 *
 * Tests downloadRegion() with HTTP and RMSP sources, error handling,
 * progress callbacks, and cancellation behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class TileDownloadManagerRobolectricTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var testOutputDir: File

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        testOutputDir = File(context.cacheDir, "test_tiles")
        testOutputDir.mkdirs()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
        testOutputDir.deleteRecursively()
    }

    /**
     * Runs [block] with `MBTilesWriter`'s constructor mocked, and releases the mock even when
     * [block] fails.
     *
     * `mockkConstructor` instruments the class for the whole JVM and `clearAllMocks()` in
     * [tearDown] does not undo constructor mocking, so a test that fails between its mock and
     * its unmock would leave every `MBTilesWriter` constructed later in the same fork -- ten
     * classes' worth under `forkEvery(10)` -- answering as a mock instead of writing tiles.
     */
    private fun <T> withMockedTileWriterConstructor(block: () -> T): T {
        mockkConstructor(MBTilesWriter::class)
        try {
            return block()
        } finally {
            unmockkConstructor(MBTilesWriter::class)
        }
    }

    // ========== RMSP Download Tests ==========

    @Test
    fun `downloadRegion with RMSP source returns file on success`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_test.mbtiles")
                val tileData = createMockRmspTileData(listOf(Triple(10, 163, 395)))

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ -> tileData }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                assertNotNull(result)
                assertEquals(outputFile, result)
            }
        }

    @Test
    fun `downloadRegion with RMSP source returns null when no tiles received`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_empty.mbtiles")

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ -> null }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                assertNull(result)
            }
        }

    @Test
    fun `downloadRegion with RMSP source deduplicates tiles`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_dedup.mbtiles")
                // A 3 km radius is covered by several precision-5 geohash cells, and every one of
                // them answers with this same 3-entry payload, two of which share (10, 163, 395):
                // duplicates therefore arrive inside one payload AND across fetches.
                val duplicateTileData =
                    createMockRmspTileData(
                        listOf(
                            Triple(10, 163, 395),
                            Triple(10, 163, 395), // Duplicate
                            Triple(10, 164, 395),
                        ),
                    )

                val requestedGeohashes = mutableListOf<String>()
                val requestedZoomRanges = mutableListOf<List<Int>>()
                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { geohash, zoomRange ->
                    requestedGeohashes += geohash
                    requestedZoomRanges += zoomRange
                    duplicateTileData
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                // Count what reaches the writer instead of letting it insert rows: `writeTile`
                // upserts on (zoom_level, tile_column, tile_row), so the finished MBTiles file
                // holds the same two rows whether or not the manager de-duplicated. Only the
                // write calls reveal the filtering, so this stubs that one method (open/close
                // and the SQLite schema stay real) and records its arguments.
                val writtenCoords = mutableListOf<Triple<Int, Int, Int>>()
                val writtenPayloads = mutableListOf<ByteArray>()
                every { anyConstructed<MBTilesWriter>().writeTile(any(), any(), any(), any()) } answers {
                    writtenCoords += Triple(firstArg<Int>(), secondArg<Int>(), thirdArg<Int>())
                    writtenPayloads += lastArg<ByteArray>().copyOf()
                }

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 3,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                assertEquals(outputFile, result)
                assertTrue(
                    "Several geohash cells must be requested so cross-fetch duplicates exist, got $requestedGeohashes",
                    requestedGeohashes.size > 1,
                )
                assertEquals(
                    "Every geohash cell must be requested once with the configured zoom range",
                    List(requestedGeohashes.size) { listOf(10, 10) },
                    requestedZoomRanges,
                )
                assertEquals(
                    "Only the two unique tiles, in unpack order, each written exactly once",
                    listOf(Triple(10, 163, 395), Triple(10, 164, 395)),
                    writtenCoords,
                )
                assertTrue(
                    "The ${requestedGeohashes.size * 3} unpacked entries must be filtered down to " +
                        "${writtenCoords.size} writes",
                    writtenCoords.size < requestedGeohashes.size * 3,
                )
                assertEquals(
                    "Each unique tile must reach the writer with the exact payload bytes it was served",
                    listOf(mockPbfTilePayload.toList(), mockPbfTilePayload.toList()),
                    writtenPayloads.map { it.toList() },
                )
            }
        }

    @Test
    fun `downloadRegion with RMSP source handles empty tile data gracefully`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_empty_data.mbtiles")

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ ->
                    ByteArray(0) // Empty data
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                // Should return null because no tiles were received
                assertNull(result)
            }
        }

    // ========== Progress Callback Tests ==========

    @Test
    fun `downloadRegion with RMSP updates progress status through lifecycle`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_progress.mbtiles")
                val tileData = createMockRmspTileData(listOf(Triple(10, 163, 395)))

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ -> tileData }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val observedStatuses = mutableListOf<TileDownloadManager.DownloadProgress.Status>()
                val collectorReady = kotlinx.coroutines.CompletableDeferred<Unit>()

                // Collect progress updates
                val collectJob =
                    launch {
                        manager.progress
                            .onStart { collectorReady.complete(Unit) }
                            .collect { progress ->
                                if (progress.status !in observedStatuses) {
                                    observedStatuses.add(progress.status)
                                }
                            }
                    }

                // Wait for collector to actually be subscribed before starting download
                collectorReady.await()

                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()
                collectJob.cancel()

                // Verify the status progression, and that it actually terminates: COMPLETE must be
                // reached and reported both by the collector and by the StateFlow, and the final
                // progress record must describe a completed, error-free download.
                assertTrue(
                    "Should include CALCULATING status",
                    observedStatuses.contains(TileDownloadManager.DownloadProgress.Status.CALCULATING),
                )
                assertTrue(
                    "Should include DOWNLOADING status",
                    observedStatuses.contains(TileDownloadManager.DownloadProgress.Status.DOWNLOADING),
                )
                assertTrue(
                    "Should reach COMPLETE status",
                    observedStatuses.contains(TileDownloadManager.DownloadProgress.Status.COMPLETE),
                )
                assertEquals(
                    "The completed download must return its output file",
                    outputFile,
                    result,
                )
                val terminal = manager.progress.value
                assertEquals(
                    "Terminal progress status",
                    TileDownloadManager.DownloadProgress.Status.COMPLETE,
                    terminal.status,
                )
                assertEquals("Terminal totalTiles", 1, terminal.totalTiles)
                assertEquals("Terminal downloadedTiles", 1, terminal.downloadedTiles)
                assertEquals("Terminal failedTiles", 0, terminal.failedTiles)
                assertEquals("Terminal bytesDownloaded", 100L, terminal.bytesDownloaded)
                assertEquals("Terminal currentZoom", 10, terminal.currentZoom)
                assertNull("A completed download must carry no error message", terminal.errorMessage)
            }
        }

    // ========== Cancellation Tests ==========

    @Test
    fun `cancel method sets isCancelled flag`() =
        runTest {
            val manager = TileDownloadManager(context, TileSource.Http())

            // Cancel should not throw even when no download is in progress
            manager.cancel()

            // Verify progress is not changed (still IDLE since no download was running)
            assertEquals(TileDownloadManager.DownloadProgress.Status.IDLE, manager.progress.value.status)
        }

    @Test
    fun `cancel followed by reset restores idle state`() =
        runTest {
            val manager = TileDownloadManager(context, TileSource.Http())

            manager.cancel()
            manager.reset()

            val progress = manager.progress.value
            assertEquals(TileDownloadManager.DownloadProgress.Status.IDLE, progress.status)
        }

    // ========== Reset Tests ==========

    @Test
    fun `reset clears progress state`() =
        runTest {
            val manager = TileDownloadManager(context, TileSource.Http())

            // Manually modify progress state by calling cancel (which sets CANCELLED status indirectly)
            manager.cancel()

            // Reset should restore to initial state
            manager.reset()

            val progress = manager.progress.value
            assertEquals(TileDownloadManager.DownloadProgress.Status.IDLE, progress.status)
            assertEquals(0, progress.totalTiles)
            assertEquals(0, progress.downloadedTiles)
            assertEquals(0, progress.failedTiles)
            assertEquals(0L, progress.bytesDownloaded)
            assertEquals(0, progress.currentZoom)
            assertNull(progress.errorMessage)
        }

    // ========== Error Handling Tests ==========

    @Test
    fun `downloadRegion with RMSP sets ERROR status on exception`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_error.mbtiles")

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ ->
                    throw java.io.IOException("Simulated RMSP error")
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                assertNull(result)
                assertEquals(
                    TileDownloadManager.DownloadProgress.Status.ERROR,
                    manager.progress.value.status,
                )
                assertNotNull(manager.progress.value.errorMessage)
            }
        }

    @Test
    fun `error message is captured in progress state`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_error_msg.mbtiles")
                val expectedErrorMessage = "Custom RMSP fetch error"

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ ->
                    throw java.io.IOException(expectedErrorMessage)
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                manager.downloadRegion(
                    centerLat = 37.7749,
                    centerLon = -122.4194,
                    radiusKm = 1,
                    minZoom = 10,
                    maxZoom = 10,
                    name = "Test Region",
                    outputFile = outputFile,
                )

                advanceUntilIdle()

                assertEquals(UiMessage.Raw(expectedErrorMessage), manager.progress.value.errorMessage)
            }
        }

    // ========== Estimate Download Tests ==========

    @Test
    fun `estimateDownload returns reasonable tile count for small radius`() {
        val manager = TileDownloadManager(context, TileSource.Http())

        val (tileCount, estimatedSize) =
            manager.estimateDownload(
                centerLat = 37.7749,
                centerLon = -122.4194,
                radiusKm = 1,
                minZoom = 10,
                maxZoom = 12,
            )

        assertTrue("Tile count should be positive", tileCount > 0)
        assertTrue("Tile count should be reasonable for 1km radius", tileCount < 1000)
        assertEquals(
            "Estimated size should be tile count * average size",
            tileCount * TileDownloadManager.AVERAGE_TILE_SIZE_BYTES,
            estimatedSize,
        )
    }

    @Test
    fun `estimateDownload scales with radius`() {
        val manager = TileDownloadManager(context, TileSource.Http())

        val (smallCount, _) =
            manager.estimateDownload(
                centerLat = 37.7749,
                centerLon = -122.4194,
                radiusKm = 1,
                minZoom = 10,
                maxZoom = 10,
            )

        val (largeCount, _) =
            manager.estimateDownload(
                centerLat = 37.7749,
                centerLon = -122.4194,
                radiusKm = 10,
                minZoom = 10,
                maxZoom = 10,
            )

        assertTrue("Larger radius should have more tiles", largeCount > smallCount)
    }

    @Test
    fun `estimateDownload scales with zoom range`() {
        val manager = TileDownloadManager(context, TileSource.Http())

        val (smallZoomCount, _) =
            manager.estimateDownload(
                centerLat = 37.7749,
                centerLon = -122.4194,
                radiusKm = 5,
                minZoom = 10,
                maxZoom = 10,
            )

        val (largeZoomCount, _) =
            manager.estimateDownload(
                centerLat = 37.7749,
                centerLon = -122.4194,
                radiusKm = 5,
                minZoom = 10,
                maxZoom = 12,
            )

        assertTrue("Larger zoom range should have more tiles", largeZoomCount > smallZoomCount)
    }

    // ========== getOfflineMapsDir Tests ==========

    @Test
    fun `getOfflineMapsDir creates directory`() {
        val dir = TileDownloadManager.getOfflineMapsDir(context)

        assertTrue("Offline maps directory should exist", dir.exists())
        assertTrue("Should be a directory", dir.isDirectory)
        assertTrue("Should be named offline_maps", dir.name == "offline_maps")
    }

    @Test
    fun `getOfflineMapsDir returns same directory on multiple calls`() {
        val dir1 = TileDownloadManager.getOfflineMapsDir(context)
        val dir2 = TileDownloadManager.getOfflineMapsDir(context)

        assertEquals(dir1.absolutePath, dir2.absolutePath)
    }

    // ========== RMSP Tile Unpacking Tests ==========

    @Test
    fun `RMSP tile data with insufficient header bytes is handled`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_short_header.mbtiles")

                // Only 2 bytes - less than the 4-byte tile count header
                val shortData = ByteArray(2) { 0 }

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ -> shortData }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                // Should return null because no valid tiles were unpacked
                assertNull(result)
            }
        }

    @Test
    fun `RMSP tile data with truncated tile entry is handled`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_truncated.mbtiles")

                // Create data with tile count=1 but truncated tile entry
                val buffer = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
                buffer.putInt(1) // tile count = 1
                buffer.put(10.toByte()) // z
                buffer.putInt(163) // x (incomplete - missing y, size, data)

                val truncatedData = buffer.array()

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { _, _ -> truncatedData }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                val result =
                    manager.downloadRegion(
                        centerLat = 37.7749,
                        centerLon = -122.4194,
                        radiusKm = 1,
                        minZoom = 10,
                        maxZoom = 10,
                        name = "Test Region",
                        outputFile = outputFile,
                    )

                advanceUntilIdle()

                // Should return null because tile was truncated
                assertNull(result)
            }
        }

    // ========== RMSP Tile Validation Tests ==========

    @Test
    fun `unpackRmspTiles rejects negative tile count`() {
        val buffer = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(-1) // Invalid negative count

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for negative tile count", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects excessive tile count`() {
        val buffer = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1_000_001) // Exceeds 1,000,000 limit

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for excessive tile count", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects negative tile size`() {
        val buffer = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(10.toByte()) // z
        buffer.putInt(100) // x
        buffer.putInt(200) // y
        buffer.putInt(-1) // Invalid negative size

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for negative tile size", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects excessive tile size`() {
        val buffer = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(10.toByte()) // z
        buffer.putInt(100) // x
        buffer.putInt(200) // y
        buffer.putInt(1_000_001) // Exceeds 1MB limit

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for excessive tile size", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects invalid zoom level`() {
        val buffer = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(23.toByte()) // z = 23, exceeds max of 22
        buffer.putInt(0) // x
        buffer.putInt(0) // y
        buffer.putInt(10) // size

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for invalid zoom level", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects coordinates out of bounds for zoom`() {
        val buffer = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(5.toByte()) // z = 5, max coord = 31
        buffer.putInt(32) // x = 32, exceeds max of 31 for zoom 5
        buffer.putInt(0) // y
        buffer.putInt(10) // size

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for out-of-bounds coordinates", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles rejects negative coordinates`() {
        val buffer = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(10.toByte()) // z
        buffer.putInt(-1) // x = -1, invalid
        buffer.putInt(0) // y
        buffer.putInt(10) // size

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertTrue("Should return empty list for negative coordinates", tiles.isEmpty())
    }

    @Test
    fun `unpackRmspTiles accepts valid tile data`() {
        val tileData = ByteArray(50) { it.toByte() }
        val buffer = ByteBuffer.allocate(4 + 13 + tileData.size).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(1) // tile count = 1
        buffer.put(10.toByte()) // z
        buffer.putInt(100) // x
        buffer.putInt(200) // y
        buffer.putInt(tileData.size) // valid size
        buffer.put(tileData)

        val manager = TileDownloadManager(context, TileSource.Http())
        val tiles = manager.unpackRmspTiles(buffer.array())

        assertEquals("Should parse one valid tile", 1, tiles.size)
        assertEquals("Tile z should match", 10, tiles[0].z)
        assertEquals("Tile x should match", 100, tiles[0].x)
        assertEquals("Tile y should match", 200, tiles[0].y)
    }

    // ========== Geohash Precision Selection Tests ==========

    @Test
    fun `RMSP uses appropriate geohash precision for small radius`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_precision_small.mbtiles")
                val observedGeohashes = mutableListOf<String>()

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { geohash, _ ->
                    observedGeohashes.add(geohash)
                    createMockRmspTileData(listOf(Triple(10, 163, 395)))
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                manager.downloadRegion(
                    centerLat = 37.7749,
                    centerLon = -122.4194,
                    radiusKm = 3, // Small radius - should use precision 5
                    minZoom = 10,
                    maxZoom = 10,
                    name = "Test Region",
                    outputFile = outputFile,
                )

                advanceUntilIdle()

                // Verify geohashes have precision 5 (5 characters)
                assertTrue("Should have observed geohashes", observedGeohashes.isNotEmpty())
                assertTrue(
                    "Geohashes should have precision 5 for small radius",
                    observedGeohashes.all { it.length == 5 },
                )
            }
        }

    @Test
    fun `RMSP uses appropriate geohash precision for large radius`() =
        withMockedTileWriterConstructor {
            runTest {
                val outputFile = File(testOutputDir, "rmsp_precision_large.mbtiles")
                val observedGeohashes = mutableListOf<String>()

                val fetchTiles: suspend (String, List<Int>) -> ByteArray? = { geohash, _ ->
                    observedGeohashes.add(geohash)
                    createMockRmspTileData(listOf(Triple(10, 163, 395)))
                }
                val source = TileSource.Rmsp("test_server_hash", fetchTiles)

                val manager = TileDownloadManager(context, source)
                manager.downloadRegion(
                    centerLat = 37.7749,
                    centerLon = -122.4194,
                    radiusKm = 100, // Large radius - should use precision 3 (~150km cells)
                    minZoom = 10,
                    maxZoom = 10,
                    name = "Test Region",
                    outputFile = outputFile,
                )

                advanceUntilIdle()

                // Verify geohashes have precision 3 (3 characters) - precision 2 is too coarse (~630km)
                assertTrue("Should have observed geohashes", observedGeohashes.isNotEmpty())
                assertTrue(
                    "Geohashes should have precision 3 for large radius",
                    observedGeohashes.all { it.length == 3 },
                )
            }
        }

    // ========== Helper Functions ==========

    /** The mock PBF bytes [createMockRmspTileData] packs into every tile entry. */
    private val mockPbfTilePayload = ByteArray(100) { it.toByte() }

    /**
     * Creates mock RMSP tile data in the expected format.
     * Format: tile_count (u32), followed by tile_entries
     * Each tile_entry: z (u8), x (u32), y (u32), size (u32), data (bytes)
     */
    private fun createMockRmspTileData(tiles: List<Triple<Int, Int, Int>>): ByteArray {
        val tileDataContent = mockPbfTilePayload

        // Calculate buffer size: 4 (count) + tiles * (1 + 4 + 4 + 4 + dataSize)
        val entrySize = 1 + 4 + 4 + 4 + tileDataContent.size
        val bufferSize = 4 + tiles.size * entrySize

        val buffer = ByteBuffer.allocate(bufferSize).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(tiles.size)

        for ((z, x, y) in tiles) {
            buffer.put(z.toByte())
            buffer.putInt(x)
            buffer.putInt(y)
            buffer.putInt(tileDataContent.size)
            buffer.put(tileDataContent)
        }

        return buffer.array()
    }
}
