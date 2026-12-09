package network.columba.app.ui.model

import androidx.compose.runtime.Immutable

/**
 * UI representation of a reply preview.
 *
 * Contains the minimal data needed to display a reply preview in a message bubble.
 * This includes sender info, truncated content, and attachment indicators.
 *
 * @property messageId The ID of the original message being replied to
 * @property senderName "You" if from current user, otherwise the peer's display name
 * @property contentPreview Truncated content (max 100 chars) for preview
 * @property hasImage Whether the original message has an image attachment
 * @property hasFileAttachment Whether the original message has file attachments
 * @property firstFileName First filename if file attachments present
 * @property isDeletedPlaceholder True when the quoted message is gone; the UI
 *   renders the localized "message deleted" placeholder instead of [contentPreview].
 */
@Immutable
data class ReplyPreviewUi(
    val messageId: String,
    val senderName: String,
    val contentPreview: String,
    val hasImage: Boolean = false,
    val hasFileAttachment: Boolean = false,
    val firstFileName: String? = null,
    val isDeletedPlaceholder: Boolean = false,
)

/**
 * UI representation of an emoji reaction on a message.
 *
 * Represents a single emoji type with all senders who reacted with it.
 * Parsed from LXMF Field 16 reactions dictionary.
 *
 * @property emoji The emoji character (e.g., "👍", "❤️")
 * @property senderHashes List of destination hashes of users who sent this reaction
 * @property count Number of users who reacted with this reaction (derived from senderHashes.size)
 */
@Immutable
data class ReactionUi(
    val emoji: String,
    val senderHashes: List<String>,
    val count: Int = senderHashes.size,
)
