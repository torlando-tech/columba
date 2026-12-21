package network.columba.app.domain.util

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Manual performance harness (test source only; no timing threshold).
 *
 * Compares the migrated [HexCodec] with the legacy per-byte formatter and
 * chunked decoder using identical inputs in interleaved rounds. The harness
 * reports medians, min/max spread and per-call allocated bytes on the host JVM.
 * It is intentionally not an Android ART measurement; ART numbers must be
 * measured on the target device separately.
 */
class HexCodecBenchmarkTest {
    private var sink: Long = 0

    private fun legacyEncode(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun legacyDecode(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `benchmark reports legacy versus codec medians and allocation`() {
        val threadBean = ManagementFactory.getThreadMXBean()
        val allocationBean = threadBean as? ThreadMXBean
        val supportsAllocation = allocationBean?.isThreadAllocatedMemorySupported == true
        val threadId = Thread.currentThread().id
        val allocatedBytes: () -> Long = {
            if (supportsAllocation) {
                allocationBean!!.getThreadAllocatedBytes(threadId)
            } else {
                -1L
            }
        }

        val random = Random(0x5EEDC0DE)
        val inputs =
            listOf(16, 32, 64).map { size ->
                size to ByteArray(size).also { bytes -> random.nextBytes(bytes) }
            }

        println("HexCodecBenchmark JVM allocation supported=$supportsAllocation")
        println(
            "operation\tlegacy_median_ns\tcodec_median_ns\tspeedup\tlegacy_alloc_B\tcodec_alloc_B\talloc_reduction\tlegacy_spread_pct\tcodec_spread_pct",
        )
        measureByteSizes(inputs, allocatedBytes)
        measurePathTables(random, allocatedBytes)
        println("checksum=$sink")
    }

    private fun measureByteSizes(
        inputs: List<Pair<Int, ByteArray>>,
        allocatedBytes: () -> Long,
    ) {
        inputs.forEach { (size, bytes) ->
            val hexes = legacyEncode(bytes).also { legacy ->
                assertEquals(legacy, HexCodec.encode(bytes))
            }
            // Encode 16/32/64 with both arms seeing the same input bytes.
            measurePair(
                label = "encode-$size",
                count = 1,
                legacy = {
                    var result = ""
                    val arm =
                        Arm(
                            run = { result = legacyEncode(bytes) },
                            consume = { result.hashCode().toLong() },
                        )
                    measureArm(arm, allocatedBytes)
                },
                codec = {
                    var result = ""
                    val arm =
                        Arm(
                            run = { result = HexCodec.encode(bytes) },
                            consume = {
                                assertEquals(HexCodec.encode(bytes), legacyEncode(bytes))
                                result.hashCode().toLong()
                            },
                        )
                    measureArm(arm, allocatedBytes)
                },
            )
            // Decode 16/32/64 with both arms seeing the same hex string.
            measurePair(
                label = "decode-$size",
                count = 1,
                legacy = {
                    var result = ByteArray(0)
                    val arm =
                        Arm(
                            run = { result = legacyDecode(hexes) },
                            consume = { result.sumOf { it.toLong() } },
                        )
                    measureArm(arm, allocatedBytes)
                },
                codec = {
                    var result = ByteArray(0)
                    val arm =
                        Arm(
                            run = { result = HexCodec.decodeStrict(hexes) },
                            consume = {
                                assertArrayEquals(bytes, result)
                                result.sumOf { it.toLong() }
                            },
                        )
                    measureArm(arm, allocatedBytes)
                },
            )
        }
    }

    private fun measurePathTables(
        random: Random,
        allocatedBytes: () -> Long,
    ) {
        val tableSize = 2000
        val tableBytes = List(tableSize) { ByteArray(16).also { bytes -> random.nextBytes(bytes) } }
        val tableHexes = tableBytes.map { HexCodec.encode(it) }
        validateBulk(tableBytes, tableHexes)

        measurePair(
            label = "path-table-encode-2000x16",
            count = tableSize,
            legacy = {
                val outputs = arrayOfNulls<String>(tableSize)
                val arm =
                    Arm(
                        run = {
                            for (index in tableBytes.indices) outputs[index] = legacyEncode(tableBytes[index])
                        },
                        consume = { outputs.sumOf { it?.hashCode()?.toLong() ?: 0L } },
                    )
                measureArm(arm, allocatedBytes)
            },
            codec = {
                val outputs = arrayOfNulls<String>(tableSize)
                val arm =
                    Arm(
                        run = {
                            for (index in tableBytes.indices) outputs[index] = HexCodec.encode(tableBytes[index])
                        },
                        consume = { outputs.sumOf { it?.hashCode()?.toLong() ?: 0L } },
                    )
                measureArm(arm, allocatedBytes)
            },
        )
        measurePair(
            label = "path-table-decode-2000x16",
            count = tableSize,
            legacy = {
                val outputs = arrayOfNulls<ByteArray>(tableSize)
                val arm =
                    Arm(
                        run = {
                            for (index in tableHexes.indices) outputs[index] = legacyDecode(tableHexes[index])
                        },
                        consume = { outputs.sumOf { bytes -> bytes?.sumOf { it.toLong() } ?: 0L } },
                    )
                measureArm(arm, allocatedBytes)
            },
            codec = {
                val outputs = arrayOfNulls<ByteArray>(tableSize)
                val arm =
                    Arm(
                        run = {
                            for (index in tableHexes.indices) outputs[index] = HexCodec.decodeStrict(tableHexes[index])
                        },
                        consume = { outputs.sumOf { bytes -> bytes?.sumOf { it.toLong() } ?: 0L } },
                    )
                measureArm(arm, allocatedBytes)
            },
        )
    }

    private fun validateBulk(
        bytesList: List<ByteArray>,
        hexList: List<String>,
    ) {
        bytesList.forEachIndexed { index, bytes ->
            assertEquals(hexList[index], HexCodec.encode(bytes))
            assertArrayEquals(bytes, HexCodec.decodeStrict(hexList[index]))
            assertArrayEquals(bytes, legacyDecode(hexList[index]))
        }
    }

    private class Arm(
        val run: () -> Unit,
        val consume: () -> Long,
    )

    private class Measurement(
        val timeNs: Long,
        val allocatedBytes: Long,
    )

    private fun measureArm(
        arm: Arm,
        allocatedBytes: () -> Long,
    ): Measurement {
        val beforeAlloc = allocatedBytes()
        val start = System.nanoTime()
        arm.run()
        val end = System.nanoTime()
        val afterAlloc = allocatedBytes()
        val checksum = arm.consume()
        sink = sink xor checksum
        val allocation = if (beforeAlloc >= 0 && afterAlloc >= 0) afterAlloc - beforeAlloc else -1L
        return Measurement(end - start, allocation)
    }

    private fun measurePair(
        label: String,
        count: Int,
        legacy: () -> Measurement,
        codec: () -> Measurement,
    ) {
        repeat(4) {
            legacy()
            codec()
        }
        val legacyMeasurements = ArrayList<Measurement>(7)
        val codecMeasurements = ArrayList<Measurement>(7)
        repeat(7) {
            legacyMeasurements += legacy()
            codecMeasurements += codec()
        }
        val legacyMedianTime = median(legacyMeasurements.map { it.timeNs })
        val codecMedianTime = median(codecMeasurements.map { it.timeNs })
        val legacyMedianAlloc = median(legacyMeasurements.map { it.allocatedBytes })
        val codecMedianAlloc = median(codecMeasurements.map { it.allocatedBytes })
        val legacySpread = spreadPercent(legacyMeasurements.map { it.timeNs }, legacyMedianTime)
        val codecSpread = spreadPercent(codecMeasurements.map { it.timeNs }, codecMedianTime)
        val speedup =
            if (codecMedianTime > 0) {
                "%.2f".format(legacyMedianTime.toDouble() / codecMedianTime.toDouble())
            } else {
                "n/a"
            }
        val allocReduction =
            if (legacyMedianAlloc > 0 && codecMedianAlloc >= 0) {
                "%.1f%%".format((1.0 - codecMedianAlloc.toDouble() / legacyMedianAlloc.toDouble()) * 100.0)
            } else {
                "n/a"
            }
        println(
            listOf(
                label,
                formatPerUnit(legacyMedianTime, count),
                formatPerUnit(codecMedianTime, count),
                speedup,
                formatPerUnit(legacyMedianAlloc, count),
                formatPerUnit(codecMedianAlloc, count),
                allocReduction,
                "%.1f%%".format(legacySpread),
                "%.1f%%".format(codecSpread),
            ).joinToString("\t"),
        )
    }

    private fun formatPerUnit(
        value: Long,
        count: Int,
    ): String = if (value < 0) "n/a" else "%.2f".format(value.toDouble() / count.toDouble())

    private fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun spreadPercent(
        values: List<Long>,
        median: Long,
    ): Double {
        val min = values.min()
        val max = values.max()
        if (median <= 0) return 0.0
        return (max - min).toDouble() / median.toDouble() * 100.0
    }
}
