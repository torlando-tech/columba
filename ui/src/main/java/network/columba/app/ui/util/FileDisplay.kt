package network.columba.app.ui.util

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

/**
 * Get the appropriate Material icon for a MIME type.
 *
 * @param mimeType The MIME type to get an icon for
 * @return An ImageVector icon appropriate for the file type
 */
fun fileIconForMimeType(mimeType: String): ImageVector =
    when {
        mimeType.startsWith("application/pdf") -> Icons.Default.PictureAsPdf
        mimeType.startsWith("text/") -> Icons.Default.Description
        mimeType.startsWith("audio/") -> Icons.Default.AudioFile
        mimeType.startsWith("video/") -> Icons.Default.VideoFile
        mimeType.contains("zip") ||
            mimeType.contains("compressed") ||
            mimeType.contains("archive") ||
            mimeType.contains("tar") ||
            mimeType.contains("gzip") -> Icons.Default.FolderZip
        else -> Icons.Default.InsertDriveFile
    }

/**
 * Format file size in human-readable format.
 *
 * @param bytes The file size in bytes
 * @return A formatted string like "1.5 KB" or "512 B"
 */
fun formatFileSize(bytes: Int): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
