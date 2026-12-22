package network.columba.app.rns.backend.py

import android.content.Context
import io.mockk.mockk
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.ReticulumConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonRuntimeAppliedConfigBaselineTest {
    private fun runtime() = PythonRnsRuntime(appContext = mockk<Context>())

    private fun tcp(name: String, host: String, port: Int) =
        InterfaceConfig.TCPClient(name = name, targetHost = host, targetPort = port)

    private fun config(interfaces: List<InterfaceConfig>) =
        ReticulumConfig(storagePath = "/tmp", enabledInterfaces = interfaces)

    @Test
    fun `applied baseline detects replaced endpoint and removed row`() {
        val runtime = runtime()
        val x = tcp("X", "127.0.0.1", 4242)
        val y = tcp("Y", "127.0.0.1", 4243)
        runtime.upsertAppliedInterface(x.name, x)
        runtime.upsertAppliedInterface(y.name, y)

        assertTrue(runtime.hasAppliedEquivalentTo(config(listOf(x, y))))
        assertFalse(runtime.hasAppliedEquivalentTo(config(listOf(tcp("X", "127.0.0.1", 4244), y))))
        assertFalse(runtime.hasAppliedEquivalentTo(config(listOf(x))))
    }

    @Test
    fun `updating an applied entry replaces its parameters while keeping order`() {
        val runtime = runtime()
        val x = tcp("X", "127.0.0.1", 4242)
        val y = tcp("Y", "127.0.0.1", 4243)
        runtime.upsertAppliedInterface(x.name, x)
        runtime.upsertAppliedInterface(y.name, y)
        val x2 = tcp("X", "127.0.0.1", 4244)
        runtime.upsertAppliedInterface(x.name, x2)

        assertTrue(runtime.hasAppliedEquivalentTo(config(listOf(x2, y))))
        assertEquals(listOf("X", "Y"), runtime.lastAppliedInterfaces.keys.toList())
    }

    @Test
    fun `reorder aligns baseline with configured priority`() {
        val runtime = runtime()
        val x = tcp("X", "127.0.0.1", 4242)
        val y = tcp("Y", "127.0.0.1", 4243)
        runtime.upsertAppliedInterface(x.name, x)
        runtime.upsertAppliedInterface(y.name, y)

        runtime.reorderAppliedInterfaces(listOf("Y", "X"))

        assertTrue(runtime.hasAppliedEquivalentTo(config(listOf(y, x))))
        assertFalse(runtime.hasAppliedEquivalentTo(config(listOf(x, y))))
        assertEquals(listOf("Y", "X"), runtime.lastAppliedInterfaces.keys.toList())
        assertEquals(mapOf("Y" to y, "X" to x), runtime.lastAppliedInterfaces)
    }

    @Test
    fun `disabled rows are not part of the applied baseline`() {
        val runtime = runtime()
        val x = tcp("X", "127.0.0.1", 4242)
        runtime.upsertAppliedInterface(x.name, x)

        val withDisabledExtra =
            config(
                listOf(
                    x,
                    tcp("disabled", "127.0.0.1", 4243).copy(enabled = false),
                ),
            )

        assertTrue(runtime.hasAppliedEquivalentTo(withDisabledExtra))
        runtime.forgetAppliedInterface(x.name)
        assertFalse(runtime.hasAppliedEquivalentTo(config(listOf(x))))
    }
}
