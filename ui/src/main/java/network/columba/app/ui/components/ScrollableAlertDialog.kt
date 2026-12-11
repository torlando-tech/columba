package network.columba.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Material 3 AlertDialog with a scrollable text slot.
 *
 * Raw [AlertDialog] never scrolls its text body: a dialog whose content is
 * taller than the window hides the lower rows (and, in short landscape,
 * collapses rows to zero height). Prefer this variant over
 * [androidx.compose.material3.AlertDialog] — the detekt rule
 * `ScrollableAlertDialog` enforces that every call site uses it (or applies
 * the same scroll pattern explicitly).
 *
 * The inner content is composed inside a height-capped, vertically scrollable
 * column. Keep the text content in a plain `Column` (not a nested
 * `ScrollableOptionsContainer`); the exemplar scrollable dialogs compose
 * their own capped/scrolling body explicitly and need no wrapper.
 */
@Composable
fun ScrollableAlertDialog(
    onDismissRequest: () -> Unit,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    confirmButton: @Composable (() -> Unit),
    dismissButton: @Composable (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = icon,
        title = title,
        text =
            text?.let { content ->
                {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 400.dp)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        content()
                    }
                }
            },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}
