package network.columba.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R

/**
 * Bottom sheet that shows options for a received file attachment.
 *
 * Provides two options:
 * - Open with: Opens the file using an external app via Intent chooser
 * - Save to device: Saves the file to a user-selected location
 *
 * @param filename The name of the file to display
 * @param onOpenWith Callback when "Open with..." is selected
 * @param onSaveToDevice Callback when "Save to device" is selected
 * @param onUpdatePyxis Optional callback for a recognized Pyxis update package
 * @param onDismiss Callback when the sheet is dismissed
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming")
@Composable
fun FileAttachmentOptionsSheet(
    filename: String,
    onOpenWith: () -> Unit,
    onSaveToDevice: () -> Unit,
    onUpdatePyxis: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets(0) },
        modifier = Modifier.systemBarsPadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Filename header
            Text(
                text = filename,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            HorizontalDivider()

            if (onUpdatePyxis != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.pyxis_update_attachment_action)) },
                    supportingContent = { Text(stringResource(R.string.pyxis_update_attachment_action_description)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    modifier = Modifier.clickable { onUpdatePyxis() },
                )
            }

            // Open with option
            ListItem(
                headlineContent = { Text(stringResource(R.string.file_attach_opts_open_with)) },
                supportingContent = { Text(stringResource(R.string.file_attach_opts_open_with_description)) },
                leadingContent = {
                    Icon(
                        Icons.Default.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                modifier = Modifier.clickable { onOpenWith() },
            )

            // Save to device option
            ListItem(
                headlineContent = { Text(stringResource(R.string.file_attach_opts_save_to_device)) },
                supportingContent = { Text(stringResource(R.string.file_attach_opts_save_description)) },
                leadingContent = {
                    Icon(
                        Icons.Default.Save,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                modifier = Modifier.clickable { onSaveToDevice() },
            )
        }
    }
}
