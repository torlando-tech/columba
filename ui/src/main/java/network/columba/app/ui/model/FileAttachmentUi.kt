package network.columba.app.ui.model

import androidx.compose.runtime.Immutable

/**
 * UI representation of a file attachment.
 *
 * Contains metadata for display purposes. The actual file bytes are loaded
 * on-demand when the user taps to save or open the file, avoiding memory
 * pressure from holding large attachments in memory.
 *
 * @property filename The original filename including extension
 * @property sizeBytes The size of the file in bytes
 * @property mimeType The MIME type for icon selection and file handling
 * @property index Position in the attachment list for loading the data later
 */
@Immutable
data class FileAttachmentUi(
    val filename: String,
    val sizeBytes: Int,
    val mimeType: String,
    val index: Int,
)
