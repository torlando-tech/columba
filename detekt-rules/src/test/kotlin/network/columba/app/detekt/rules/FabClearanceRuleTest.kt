package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FabClearanceRuleTest {

    private val rule = FabClearanceRule(Config.empty)

    @Test
    fun `lazy column under a fab without clearance reports`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "FAB over scrolling content with no clearance must report")
    }

    @Test
    fun `vertical scroll column under a fab without clearance reports`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.verticalScroll
            import androidx.compose.foundation.rememberScrollState

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("row")
                }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "The PropagationNodesScreen shape must report")
    }

    @Test
    fun `fully-qualified scaffold callee reports`() {
        val code = """
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = androidx.compose.material3.Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "The fully-qualified Scaffold call must report")
    }

    @Test
    fun `fabClearance contentPadding passes`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.layout.PaddingValues
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, bottom = fabClearance()),
                ) { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "The shared helper must count as reserved clearance")
    }

    @Test
    fun `bottomBarClearance passes for fab plus bottom bar screens`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.layout.PaddingValues
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = bottomBarClearance()),
                ) { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "bottomBarClearance covers FAB plus bottom bar together")
    }

    @Test
    fun `trailing clearance spacer item passes`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.layout.Spacer
            import androidx.compose.foundation.layout.height
            import androidx.compose.foundation.verticalScroll
            import androidx.compose.foundation.rememberScrollState

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("row")
                    Spacer(modifier = Modifier.height(80.dp))
                }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "The OfflineMapsScreen spacer shape must pass")
    }

    @Test
    fun `undersized spacer reports`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.layout.Spacer
            import androidx.compose.foundation.layout.height
            import androidx.compose.foundation.verticalScroll
            import androidx.compose.foundation.rememberScrollState

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("row")
                    Spacer(modifier = Modifier.height(40.dp))
                }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "40dp is shorter than the 56dp FAB plus its 16dp margin")
    }

    @Test
    fun `commented-out fabClearance mention still reports`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                // TODO: reserve the button: bottom = fabClearance()
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "A commented-out mention of the helper must not vouch for clearance")
    }

    @Test
    fun `commented-out spacer still reports`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                /* removed with the list: Spacer(Modifier.height(88.dp)) */
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "A commented-out spacer must not vouch for clearance")
    }

    @Test
    fun `scaffold without a fab passes`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold {
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "No FAB slot means no overlay to clear")
    }

    @Test
    fun `empty fab slot passes`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.foundation.lazy.LazyColumn

            fun Screen() = Scaffold(
                floatingActionButton = {},
            ) {
                LazyColumn { item { Text("row") } }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "An empty FAB slot draws nothing to clear")
    }

    @Test
    fun `fab over non-scrolling content passes`() {
        val code = """
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.FloatingActionButton

            fun Screen() = Scaffold(
                floatingActionButton = { FloatingActionButton(onClick = {}) {} },
            ) {
                Column {
                    Text("row")
                }
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "Fixed content cannot hide rows under the FAB")
    }
}