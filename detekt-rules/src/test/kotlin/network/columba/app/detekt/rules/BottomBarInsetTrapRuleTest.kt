package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BottomBarInsetTrapRuleTest {

    private val rule = BottomBarInsetTrapRule(Config.empty)

    @Test
    fun `historical broken clearance implementation reports`() {
        val code = """
            import androidx.compose.material3.NavigationBarDefaults
            import androidx.compose.foundation.layout.WindowInsets
            import androidx.compose.foundation.layout.systemBars

            fun clearance() = NavigationBarDefaults.windowInsets.getBottom(androidx.compose.ui.platform.LocalDensity.current)
            fun clearance2() = WindowInsets.navigationBars - WindowInsets.systemBars
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(2, findings.size, "Both historical trap shapes must report")
    }

    @Test
    fun `inset difference between WindowInsets values reports`() {
        val code = """
            import androidx.compose.foundation.layout.WindowInsets
            import androidx.compose.foundation.layout.navigationBars

            fun band() = WindowInsets.navigationBars.getBottom(null) - 0
            fun bug(w1: Any, w2: Any) = WindowInsets.navigationBars - WindowInsets.systemBars
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "Only the WindowInsets-minus-WindowInsets expression reports")
    }

    @Test
    fun `correct ViewCompat-based helper passes`() {
        val code = """
            import androidx.compose.ui.platform.LocalView
            import androidx.core.view.ViewCompat
            import androidx.core.view.WindowInsetsCompat

            fun systemNavPx(): Int =
                ViewCompat.getRootWindowInsets(LocalView.current)
                    ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "The sanctioned helper pattern must pass")
    }

    @Test
    fun `plain dp arithmetic and other NavigationBarDefaults members pass`() {
        val code = """
            import androidx.compose.material3.NavigationBarDefaults
            import androidx.compose.ui.unit.dp

            val color = NavigationBarDefaults.containerColor
            fun total(barPx: Int, navPx: Int) = barPx - navPx
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "Non-trap code must not report")
    }

    @Test
    fun `clearance-sized hardcoded bottom padding reports`() {
        val code = """
            import androidx.compose.foundation.layout.PaddingValues
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp

            fun list(modifier: Modifier) = modifier.padding(bottom = 80.dp)
            fun pad() = PaddingValues(bottom = 88.dp)
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(2, findings.size, "padding(bottom=80.dp) and PaddingValues(bottom=88.dp) must report")
    }

    @Test
    fun `ordinary paddings and helper-based clearance pass`() {
        val code = """
            import androidx.compose.foundation.layout.PaddingValues
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp

            fun gap(modifier: Modifier) = modifier.padding(bottom = 16.dp)
            fun bar() = PaddingValues(bottom = 48.dp)
            fun ok(modifier: Modifier, clearance: () -> Int) =
                modifier.padding(bottom = clearance().dp)
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "Small spacings and non-literal clearance must not report")
    }

    @Test
    fun `screen level imePadding reports`() {
        val code = """
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.imePadding
            import androidx.compose.ui.Modifier

            fun screen(modifier: Modifier) = modifier.fillMaxSize().imePadding()
            fun bare() = imePadding()
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(2, findings.size, "Screen-local imePadding must report in both chained and bare form")
    }

    @Test
    fun `aliased imePadding import reports`() {
        val code = """
            import androidx.compose.foundation.layout.imePadding as keyboardPadding
            import androidx.compose.ui.Modifier

            fun screen(modifier: Modifier) = modifier.keyboardPadding()
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "Aliased imePadding must report like the direct call")
    }
}
