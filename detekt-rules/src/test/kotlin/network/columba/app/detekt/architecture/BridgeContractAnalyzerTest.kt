package network.columba.app.detekt.architecture

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BridgeContractAnalyzerTest {
    private fun analyze(text: String) =
        BridgeContractAnalyzer.analyzeSource(
            module = "rns-backend-py",
            sourceSet = "main",
            relPath = "rns-backend-py/src/main/kotlin/network/columba/app/rns/backend/py/Fixture.kt",
            text = text,
        )

    @Test
    fun `dictBytes in private callback handler is reported despite suppression`() {
        val fixture =
            """
            @Suppress("HexDecodedCallbackField", "UNUSED")
            class PythonEventBridge {
                val onAnnounce = PyEventCallback { payload -> handleAnnounce(payload) }
                private fun handleAnnounce(payload: PyObject) {
                    val destination = payload.dictBytes("destination_hash")
                    val appData = payload.dictBytes("app_data")
                    val aspect = payload.dictStr("aspect")
                    println(destination?.size)
                    println(appData?.size)
                    println(aspect)
                }
            }
            """.trimIndent()

        val (consumers, _, findings) = analyze(fixture)
        assertEquals(
            listOf("app_data" to "HEX_DECODE", "aspect" to "TEXT", "destination_hash" to "HEX_DECODE"),
            consumers.filter { it.callbackProperty == "onAnnounce" }
                .map { it.field to it.consumerKind }
                .sortedBy { it.first },
            consumers.toString(),
        )
        assertEquals(2, findings.size, findings.toString())
        assertTrue(findings.all { it.ruleId == BridgeContractAnalyzer.HEX_DECODED_CALLBACK_FIELD_RULE })
        assertTrue(findings.all { it.enclosingSymbol == "handleAnnounce" })
        val causes = findings.map { it.cause }
        assertTrue(causes.any { it.contains("destination_hash") }, causes.toString())
        assertTrue(causes.any { it.contains("app_data") }, causes.toString())
    }

    @Test
    fun `direct announce reader and direct signature evidence are classified without findings`() {
        val fixture =
            """
            class PythonEventBridge {
                val onAnnounce = PyEventCallback { payload -> handleAnnounce(payload) }
                val onLxmfDelivery = PyEventCallback { payload -> handleLxmfDelivery(payload) }

                private fun handleAnnounce(payload: PyObject) {
                    val destination = payload.announceBytes("destination_hash")
                    val identityHash = payload.announceBytes("identity_hash")
                    val publicKey = payload.announceBytes("public_key")
                    val appData = payload.announceBytes("app_data")
                    val packetHash = payload.announceBytes("announce_packet_hash")
                    val hops = payload.dictInt("hops")
                    println(listOf(destination, identityHash, publicKey, appData, packetHash, hops))
                }

                private fun handleLxmfDelivery(payload: PyObject) {
                    val sourceHash = payload.deliveryBytes("source_hash")
                    val destinationHash = payload.deliveryBytes("destination_hash")
                    val evidence = payload.dictGet("signature_evidence")?.toJava(ByteArray::class.java)
                    val hash = payload.dictStr("hash")
                    println(listOf(sourceHash, destinationHash, evidence, hash))
                }
            }
            """.trimIndent()

        val (consumers, _, findings) = analyze(fixture)
        assertTrue(findings.isEmpty(), findings.toString())
        val kinds = consumers.groupBy { it.callbackProperty }
            .mapValues { (_, rows) -> rows.associate { it.field to it.consumerKind } }
        assertEquals(
            mapOf(
                "destination_hash" to "DIRECT_BYTES",
                "identity_hash" to "DIRECT_BYTES",
                "public_key" to "DIRECT_BYTES",
                "app_data" to "DIRECT_BYTES",
                "announce_packet_hash" to "DIRECT_BYTES",
                "hops" to "SCALAR",
            ),
            kinds["onAnnounce"],
        )
        assertEquals(
            mapOf(
                "source_hash" to "DIRECT_BYTES",
                "destination_hash" to "DIRECT_BYTES",
                "signature_evidence" to "DIRECT_BYTES",
                "hash" to "TEXT",
            ),
            kinds["onLxmfDelivery"],
        )
    }

    @Test
    fun `scalar reader through callback handler is inventoried`() {
        val fixture =
            """
            class PythonEventBridge {
                private val _rnodeAvailable = MutableStateFlow(false)
                val onRNodeAvailability = PyEventCallback { payload -> handleRNodeAvailability(payload) }

                private fun handleRNodeAvailability(payload: PyObject) {
                    _rnodeAvailable.value = payload.dictBool("available")
                }
            }
            """.trimIndent()

        val (consumers, _, findings) = analyze(fixture)
        assertTrue(findings.isEmpty(), findings.toString())
        assertEquals(
            listOf(Triple("onRNodeAvailability", "handleRNodeAvailability", "available" to "SCALAR")),
            consumers.map { Triple(it.callbackProperty, it.handler, it.field to it.consumerKind) },
        )
    }

    @Test
    fun `callAttr wiring binds Python callback positions structurally`() {
        val fixture =
            """
            fun wire(eventBridge: PyObject, onAnnounce: PyEventCallback, onPacket: PyEventCallback) {
                eventBridge.callAttr(
                    "register_callbacks",
                    rnsTransport,
                    router,
                    onAnnounce,
                    onPacket,
                    onLinkEvent,
                    onLxmfDelivery,
                    onLxmfFailure,
                    events.onRNodeAvailability,
                )
            }

            fun attach(
                eventBridge: PyObject,
                events: Events,
                lxmessage: PyObject,
                tryPropagation: Boolean,
                originatingIdentityHash: String?,
            ) {
                eventBridge.callAttr(
                    "attach_lxmessage_callbacks",
                    lxmessage,
                    events.onLxmfDelivered,
                    events.onLxmfFailure,
                    events.onLxmfRetryingPropagated,
                    tryPropagation,
                    originatingIdentityHash,
                )
            }
            """.trimIndent()

        val (consumers, bindings, findings) = analyze(fixture)
        assertTrue(consumers.isEmpty())
        assertTrue(findings.isEmpty(), findings.toString())
        assertEquals(
            listOf(
                Triple("register_callbacks", 2, "onAnnounce"),
                Triple("register_callbacks", 4, "onLinkEvent"),
                Triple("register_callbacks", 5, "onLxmfDelivery"),
                Triple("register_callbacks", 6, "onLxmfFailure"),
                Triple("register_callbacks", 7, "onRNodeAvailability"),
                Triple("register_callbacks", 3, "onPacket"),
                Triple("attach_lxmessage_callbacks", 1, "onLxmfDelivered"),
                Triple("attach_lxmessage_callbacks", 2, "onLxmfFailure"),
                Triple("attach_lxmessage_callbacks", 3, "onLxmfRetryingPropagated"),
            ).sortedWith(compareBy({ it.first }, { it.second })),
            bindings
                .sortedWith(compareBy({ it.callSite }, { it.argumentIndex }, { it.callbackProperty }))
                .map { Triple(it.callSite, it.argumentIndex, it.callbackProperty) },
        )
    }

    @Test
    fun `production fixture scan ignores test sources and reports production violations`(@TempDir root: Path) {
        val module = root.resolve("rns-backend-py")
        Files.createDirectories(module.resolve("src/main/kotlin/network/columba/app/rns/backend/py"))
        Files.createDirectories(module.resolve("src/test/kotlin/network/columba/app/rns/backend/py"))
        Files.writeString(module.resolve("build.gradle.kts"), "")
        val production =
            """
            class PythonEventBridge {
                val onAnnounce = PyEventCallback { payload -> handleAnnounce(payload) }
                private fun handleAnnounce(payload: PyObject) {
                    payload.dictBytes("destination_hash")
                }
            }
            """.trimIndent()
        Files.writeString(
            module.resolve("src/main/kotlin/network/columba/app/rns/backend/py/PythonEventBridge.kt"),
            production,
        )
        Files.writeString(
            module.resolve("src/test/kotlin/network/columba/app/rns/backend/py/PythonEventBridgeTest.kt"),
            production,
        )

        val inventory = BridgeContractAnalyzer.scan(root.toFile())
        assertEquals(1, inventory.findings.size, inventory.toString())
        assertTrue(inventory.findings.all { it.file.contains("/src/main/") })
        assertTrue(inventory.consumers.all { it.file.contains("/src/main/") })
        assertFalse(inventory.findings.any { it.file.contains("/src/test/") })
    }
}
