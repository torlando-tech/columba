package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaExpression

/**
 * Flags a `Scaffold` whose `floatingActionButton` slot draws something and whose content
 * scrolls, but which reserves no clearance for the button.
 *
 * Scaffold deliberately excludes the FAB from the contentPadding it hands down (material3
 * `Scaffold.kt`: bottom = bottomBarHeight ?: insets.calculateBottomPadding()) — the button
 * floats over the content. Without reserved clearance the last row's trailing action comes
 * to rest under the button (ThemeManagementScreen: device-reported; PropagationNodesScreen:
 * reserved nothing at all).
 *
 * Accepted clearance, checked syntactically inside the content lambda:
 * - `fabClearance()` (the shared helper; `bottomBarClearance()` also counts, for screens
 *   that reserve the FAB and the app bottom bar together),
 * - a clearance spacer: any `height(N.dp)` with N >= 72 (FAB 56dp + Scaffold's private 16dp
 *   FabSpacing) — the plain-`verticalScroll` equivalent, and the OfflineMapsScreen shape.
 *
 * Deliberate limits (best-effort, like every rule here): clearance routed through a variable
 * or hidden inside a called composable is invisible (false negative); a >= 72dp height
 * anywhere in the content counts as the spacer (false negative). A hardcoded
 * `bottom = N.dp` literal is *not* accepted — BottomBarInsetTrap bans those; route them
 * through the helper.
 */
class FabClearanceRule(
    config: Config = Config.empty,
) : Rule(config) {
    override val issue =
        Issue(
            id = "FabClearance",
            severity = Severity.Defect,
            description =
                "A Scaffold with a floating action button and scrolling content must reserve the " +
                    "button's clearance (fabClearance(), or a trailing >= 72dp clearance spacer): " +
                    "Scaffold excludes the FAB from its contentPadding, so without reserved " +
                    "clearance the last row's action comes to rest under the button.",
            debt = Debt.FIVE_MINS,
        )

    private var testSource = false

    override fun visitKtFile(file: KtFile) {
        val path = file.virtualFilePath.replace('\\', '/')
        testSource = "/src/test/" in path || "/src/androidTest/" in path
        super.visitKtFile(file)
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (testSource) return
        val callee = expression.calleeExpression?.text.orEmpty()
        if (callee != "Scaffold" && !callee.endsWith(".Scaffold")) return

        // The FAB slot must exist and draw something; absent or empty means no overlay.
        val fabArgument =
            expression.valueArguments.firstOrNull {
                it.getArgumentName()?.asName?.identifier == "floatingActionButton"
            } ?: return
        val fabLambda = fabArgument.getArgumentExpression() as? KtLambdaExpression ?: return
        if (fabLambda.bodyExpression?.text.orEmpty().replace(BRACES_AND_SPACE, "").isEmpty()) return

        // Content = the trailing lambda (Scaffold's content parameter).
        val contentLambda =
            expression.lambdaArguments.lastOrNull { it.getArgumentName() == null }
                ?.getLambdaExpression()
                ?: expression.valueArguments
                    .firstOrNull { it.getArgumentName()?.asName?.identifier == "content" }
                    ?.getArgumentExpression() as? KtLambdaExpression
                ?: return
        val content = contentLambda.text ?: return

        if (!SCROLLABLE_CALL.containsMatchIn(content)) return
        if (hasClearance(content)) return

        report(
            CodeSmell(
                issue = issue,
                entity = Entity.from(expression),
                message =
                    "Scaffold with a floating action button and scrolling content reserves no FAB " +
                        "clearance: the button floats over the last row's action. Reserve it with " +
                        "bottom = fabClearance() in the scroll host's contentPadding, or a trailing " +
                        "Spacer(Modifier.height(fabClearance())) for plain verticalScroll content.",
            ),
        )
    }

    private fun hasClearance(content: String): Boolean {
        // Comments must not vouch for clearance: a TODO naming the helper or a spacer removed
        // with the list documents a missing fix; it reserves nothing.
        val source = content.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")
        if (source.contains("fabClearance(") || source.contains("bottomBarClearance(")) {
            return true
        }
        return SPACER_HEIGHT.findAll(source).any {
            (it.groupValues[1].toIntOrNull() ?: 0) >= MIN_SPACER_DP
        }
    }

    companion object {
        private val SCROLLABLE_CALL =
            Regex("\\b(LazyColumn|LazyRow|LazyVerticalGrid|LazyHorizontalGrid|verticalScroll)\\s*[(\\{]")
        private val SPACER_HEIGHT = Regex("height\\((\\d+)\\.dp\\)")
        private val BRACES_AND_SPACE = Regex("[\\s{}]")
        private val BLOCK_COMMENT = Regex("/\\*[\\s\\S]*?\\*/")
        private val LINE_COMMENT = Regex("//[^\\n]*")
        private const val MIN_SPACER_DP = 72
    }
}