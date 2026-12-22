package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NullableBackendFlowTest {
    private fun scan(vararg files: String): List<Finding> =
        NullableBackendFlow.scan(
            files.mapIndexed { index, code ->
                Source(
                    "rns-host/src/main/kotlin/network/columba/app/rns/host/ipc/Fixture$index.kt",
                    DumpEnv.parse("Fixture$index.kt", code),
                )
            },
        )

    @Test
    fun `flags nullable backend filterNotNull flatMapLatest even when suppressed`() {
        val findings = scan(
            """
            class BadBinding(private val backendFlow: StateFlow<RnsBackend?>) {
                val packets = backendFlow.filterNotNull().flatMapLatest { it.core.observePackets() }
                fun links() = backendFlow.filterNotNull().flatMapLatest { it.core.observeLinks() }
                @Suppress("NullableBackendFlow")
                val suppressed = backendFlow.filterNotNull().flatMapLatest { it.core.networkStatus }
            }
            """.trimIndent(),
        )

        assertEquals(3, findings.size)
        assertEquals(
            setOf("BadBinding.packets", "BadBinding.links", "BadBinding.suppressed"),
            findings.map { it.owner }.toSet(),
        )
        findings.forEach {
            assertEquals("NullableBackendFlow", it.rule)
            assertEquals("filterNotNull().flatMapLatest", it.operation)
            assertTrue(it.violation != null)
        }
    }

    @Test
    fun `flags nullable backend Flow chains and other nullable root references`() {
        val findings = scan(
            """
            class FlowBinding(private val backendFlow: Flow<RnsBackend?>) {
                fun packets() = backendFlow.filterNotNull().flatMapLatest { it.core.observePackets() }
            }
            class AliasBinding(private val backendFlow: StateFlow<RnsBackend?>) {
                val packets = (backendFlow).filterNotNull().flatMapLatest { it.core.observePackets() }
            }
            """.trimIndent(),
        )

        assertEquals(
            setOf("FlowBinding.packets", "AliasBinding.packets"),
            findings.map { it.owner }.toSet(),
        )
        assertEquals(2, findings.size)
    }

    @Test
    fun `allows null mapping helpers and unrelated nullable flows`() {
        val findings = scan(
            """
            class GoodBinding(private val backendFlow: StateFlow<RnsBackend?>) {
                val packets = backendFlow.flatMapLatest { backend ->
                    backend?.core?.observePackets() ?: emptyFlow()
                }
                val availability = backendFlow
                    .backendStateFlow(false) { backend -> backend.transportAdmin.rnodeAvailableFlow }
                val mapped = backendFlow.filterNotNull().map { it }
                suspend fun awaitBound() = backendFlow.filterNotNull().first()
                val unrelatedFlow: StateFlow<String?> = MutableStateFlow<String?>(null)
                val unrelated = unrelatedFlow.filterNotNull().flatMapLatest { it + "!" }
            }
            """.trimIndent(),
        )

        assertEquals(emptyList<Finding>(), findings)
    }
}
