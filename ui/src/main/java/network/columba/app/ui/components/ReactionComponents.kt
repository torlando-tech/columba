package network.columba.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import network.columba.app.ui.R
import network.columba.app.ui.model.ReactionUi
import kotlinx.coroutines.launch

/**
 * Standard emoji reactions available for selection.
 * Matches Signal-style reaction picker with 6 common emotions: 👍 ❤️ 😂 😮 😢 😡
 */
val REACTION_EMOJIS =
    listOf(
        "\uD83D\uDC4D",
        "\u2764\uFE0F",
        "\uD83D\uDE02",
        "\uD83D\uDE2E",
        "\uD83D\uDE22",
        "\uD83D\uDE21",
    )

/**
 * Extended emoji list for the full emoji picker tray.
 * Contains a broader selection of commonly used emojis.
 * Curated list of common reaction emojis organized by category.
 */
val EXTENDED_EMOJIS =
    listOf(
        // Smileys & People: 😀😃😄😁😆😅😂🤣😊😇🙂🙃😉😌😍🥰😘😗😚😙🤗🤔🤨😐😑😶😏😒🙄😬😮😯😲😳🥺😦😧😨😰😥😢😭😱😖😣😞😓😩😪🤤😴😷🤒🤕🤢🤮🤧🥵🥶😵🤯🤠🥳😎🤓🧐😕😟🙁☹️😤😡😠🤬
        "\uD83D\uDE00",
        "\uD83D\uDE03",
        "\uD83D\uDE04",
        "\uD83D\uDE01",
        "\uD83D\uDE06",
        "\uD83D\uDE05",
        "\uD83D\uDE02",
        "\uD83E\uDD23",
        "\uD83D\uDE0A",
        "\uD83D\uDE07",
        "\uD83D\uDE42",
        "\uD83D\uDE43",
        "\uD83D\uDE09",
        "\uD83D\uDE0C",
        "\uD83D\uDE0D",
        "\uD83E\uDD70",
        "\uD83D\uDE18",
        "\uD83D\uDE17",
        "\uD83D\uDE1A",
        "\uD83D\uDE19",
        "\uD83E\uDD17",
        "\uD83E\uDD14",
        "\uD83E\uDD28",
        "\uD83D\uDE10",
        "\uD83D\uDE11",
        "\uD83D\uDE36",
        "\uD83D\uDE0F",
        "\uD83D\uDE12",
        "\uD83D\uDE44",
        "\uD83D\uDE2C",
        "\uD83D\uDE2E",
        "\uD83D\uDE2F",
        "\uD83D\uDE32",
        "\uD83D\uDE33",
        "\uD83E\uDD7A",
        "\uD83D\uDE26",
        "\uD83D\uDE27",
        "\uD83D\uDE28",
        "\uD83D\uDE30",
        "\uD83D\uDE25",
        "\uD83D\uDE22",
        "\uD83D\uDE2D",
        "\uD83D\uDE31",
        "\uD83D\uDE16",
        "\uD83D\uDE23",
        "\uD83D\uDE1E",
        "\uD83D\uDE13",
        "\uD83D\uDE29",
        "\uD83D\uDE2A",
        "\uD83E\uDD24",
        "\uD83D\uDE34",
        "\uD83D\uDE37",
        "\uD83E\uDD12",
        "\uD83E\uDD15",
        "\uD83E\uDD22",
        "\uD83E\uDD2E",
        "\uD83E\uDD27",
        "\uD83E\uDD75",
        "\uD83E\uDD76",
        "\uD83D\uDE35",
        "\uD83E\uDD2F",
        "\uD83E\uDD20",
        "\uD83E\uDD73",
        "\uD83D\uDE0E",
        "\uD83E\uDD13",
        "\uD83E\uDDD0",
        "\uD83D\uDE15",
        "\uD83D\uDE1F",
        "\uD83D\uDE41",
        "\uD83D\uDE2E",
        "\uD83D\uDE24",
        "\uD83D\uDE21",
        "\uD83D\uDE20",
        "\uD83E\uDD2C",
        // Gestures: 👍👎👊✊🤛🤜👏🙌👐🤲🤝🙏✌️🤞🤟🤘👌👈👉👆👇☝️✋🤚🖐️👋🤙💪
        "\uD83D\uDC4D",
        "\uD83D\uDC4E",
        "\uD83D\uDC4A",
        "\u270A",
        "\uD83E\uDD1B",
        "\uD83E\uDD1C",
        "\uD83D\uDC4F",
        "\uD83D\uDE4C",
        "\uD83D\uDC50",
        "\uD83E\uDD32",
        "\uD83E\uDD1D",
        "\uD83D\uDE4F",
        "\u270C\uFE0F",
        "\uD83E\uDD1E",
        "\uD83E\uDD1F",
        "\uD83E\uDD18",
        "\uD83D\uDC4C",
        "\uD83D\uDC48",
        "\uD83D\uDC49",
        "\uD83D\uDC46",
        "\uD83D\uDC47",
        "\u261D\uFE0F",
        "\u270B",
        "\uD83E\uDD1A",
        "\uD83D\uDD90\uFE0F",
        "\uD83D\uDC4B",
        "\uD83E\uDD19",
        "\uD83D\uDCAA",
        // Hearts & Love: ❤️🧡💛💚💙💜🖤🤍🤎💔❣️💕💞💓💗💖💘💝
        "\u2764\uFE0F",
        "\uD83E\uDDE1",
        "\uD83D\uDC9B",
        "\uD83D\uDC9A",
        "\uD83D\uDC99",
        "\uD83D\uDC9C",
        "\uD83D\uDDA4",
        "\uD83E\uDD0D",
        "\uD83E\uDD0E",
        "\uD83D\uDC94",
        "\u2763\uFE0F",
        "\uD83D\uDC95",
        "\uD83D\uDC9E",
        "\uD83D\uDC93",
        "\uD83D\uDC97",
        "\uD83D\uDC96",
        "\uD83D\uDC98",
        "\uD83D\uDC9D",
        // Celebrations: 🎉🎊🎎🎁🎄🎆🎇✨🎈
        "\uD83C\uDF89",
        "\uD83C\uDF8A",
        "\uD83C\uDF8E",
        "\uD83C\uDF81",
        "\uD83C\uDF84",
        "\uD83C\uDF86",
        "\uD83C\uDF87",
        "\u2728",
        "\uD83C\uDF88",
        // Fire & Stars: 🔥⭐🌟💫⚡
        "\uD83D\uDD25",
        "\u2B50",
        "\uD83C\uDF1F",
        "\uD83D\uDCAB",
        "\u26A1",
        // Other common: 👋👀💀💩🤡👻👽🤖💥💯💤💬💡💎🌈☀️🌙❄️🌻🌹🌷
        "\uD83D\uDC4B",
        "\uD83D\uDC40",
        "\uD83D\uDC80",
        "\uD83D\uDCA9",
        "\uD83E\uDD21",
        "\uD83D\uDC7B",
        "\uD83D\uDC7D",
        "\uD83E\uDD16",
        "\uD83D\uDCA5",
        "\uD83D\uDCAF",
        "\uD83D\uDCA4",
        "\uD83D\uDCAC",
        "\uD83D\uDCA1",
        "\uD83D\uDC8E",
        "\uD83C\uDF08",
        "\u2600\uFE0F",
        "\uD83C\uDF19",
        "\u2744\uFE0F",
        "\uD83C\uDF3B",
        "\uD83C\uDF39",
        "\uD83C\uDF37",
    )

/**
 * Inline emoji bar that appears above a message on long-press (Signal-style).
 *
 * Unlike the dialog version, this is positioned inline within the message layout,
 * appearing directly above the message bubble. It shows immediately on long-press
 * without requiring an extra tap in a context menu.
 *
 * @param onReactionSelected Callback when an emoji is selected, receives the emoji string
 * @param onShowFullPicker Callback to show the full emoji picker dialog
 */
@Composable
fun InlineReactionBar(
    onReactionSelected: (String) -> Unit,
    onShowFullPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            REACTION_EMOJIS.forEach { emoji ->
                ReactionEmojiButton(
                    emoji = emoji,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onReactionSelected(emoji)
                    },
                )
            }
            // "+" button to open full emoji picker
            AddMoreEmojiButton(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    onShowFullPicker()
                },
            )
        }
    }
}

/**
 * Signal-style message action bar that appears above a message on long-press.
 *
 * Combines emoji reactions with action buttons in a unified UI.
 * This replaces the DropdownMenu approach to avoid touch event blocking issues.
 * The action bar includes:
 * - Row 1: Quick emoji reactions + "+" button for more emojis
 * - Row 2: Action buttons (Reply, Copy, and optional Retry/Details)
 *
 * @param onReactionSelected Callback when an emoji is selected
 * @param onShowFullPicker Callback to show the full emoji picker dialog
 * @param onReply Callback when Reply is tapped
 * @param onCopy Callback when Copy is tapped
 * @param onViewDetails Optional callback for View Details (all messages)
 * @param onRetry Optional callback for Retry (failed messages only)
 */
@Composable
fun MessageActionBar(
    onReactionSelected: (String) -> Unit,
    onShowFullPicker: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onViewDetails: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Row 1: Emoji reactions
            Row(
                modifier = Modifier.padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                REACTION_EMOJIS.forEach { emoji ->
                    ReactionEmojiButton(
                        emoji = emoji,
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            onReactionSelected(emoji)
                        },
                    )
                }
                // "+" button to open full emoji picker
                AddMoreEmojiButton(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onShowFullPicker()
                    },
                )
            }

            // Row 2: Action buttons
            Row(
                modifier = Modifier.padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Retry button (only for failed messages)
                if (onRetry != null) {
                    ActionButton(
                        icon = Icons.Default.Refresh,
                        label = stringResource(R.string.call_history_retry),
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            onRetry()
                        },
                    )
                }

                // Reply button
                ActionButton(
                    icon = Icons.AutoMirrored.Filled.Reply,
                    label = stringResource(R.string.reply_comp_reply),
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onReply()
                    },
                )

                // Copy button
                ActionButton(
                    icon = Icons.Default.ContentCopy,
                    label = stringResource(R.string.qr_composables_copy),
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onCopy()
                    },
                )

                // Details button (shown for all messages)
                if (onViewDetails != null) {
                    ActionButton(
                        icon = Icons.Default.Info,
                        label = stringResource(R.string.reaction_details),
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            onViewDetails()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Individual action button for the message action bar.
 */
@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Modal dialog picker for selecting an emoji reaction.
 *
 * Displays a horizontal row of 6 emoji options (👍 ❤️ 😂 😮 😢 😡) plus a "+" button
 * to open the full emoji picker with more options.
 * Provides haptic feedback when an emoji is selected.
 * Dismisses automatically when an emoji is selected or user taps outside.
 *
 * @param onReactionSelected Callback when an emoji is selected, receives the emoji string
 * @param onDismiss Callback when the dialog is dismissed without selection
 */
@Composable
fun ReactionPickerDialog(
    onReactionSelected: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    var showFullEmojiPicker by remember { mutableStateOf(false) }

    if (showFullEmojiPicker) {
        FullEmojiPickerDialog(
            onEmojiSelected = { emoji ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onReactionSelected(emoji)
            },
            onDismiss = {
                showFullEmojiPicker = false
            },
        )
    } else {
        Dialog(onDismissRequest = onDismiss) {
            Surface(
                modifier = modifier,
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Row(
                    modifier =
                        Modifier
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    REACTION_EMOJIS.forEach { emoji ->
                        ReactionEmojiButton(
                            emoji = emoji,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                onReactionSelected(emoji)
                            },
                        )
                    }
                    // "+" button to open full emoji picker
                    AddMoreEmojiButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            showFullEmojiPicker = true
                        },
                    )
                }
            }
        }
    }
}

/**
 * Full emoji picker dialog with a grid of all available emojis.
 *
 * Displays a scrollable grid of emojis from [EXTENDED_EMOJIS].
 * Provides haptic feedback when an emoji is selected.
 *
 * @param onEmojiSelected Callback when an emoji is selected, receives the emoji string
 * @param onDismiss Callback when the dialog is dismissed without selection
 */
@Composable
fun FullEmojiPickerDialog(
    onEmojiSelected: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier =
                modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.reaction_choose),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(7),
                    modifier = Modifier.height(300.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(EXTENDED_EMOJIS) { emoji ->
                        Surface(
                            modifier =
                                Modifier
                                    .size(40.dp)
                                    .semantics { role = Role.Button }
                                    .clickable {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onEmojiSelected(emoji)
                                    },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = emoji,
                                    fontSize = 24.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * "+" button to open the full emoji picker.
 *
 * @param onClick Callback when the button is tapped
 */
@Composable
private fun AddMoreEmojiButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .size(48.dp)
                .semantics { role = Role.Button }
                .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.reaction_more_emojis),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Individual emoji button within the reaction picker.
 *
 * Displays a single emoji that can be tapped to select it.
 * Sized appropriately for easy touch targeting.
 *
 * @param emoji The emoji character to display
 * @param onClick Callback when this emoji is tapped
 */
@Composable
private fun ReactionEmojiButton(
    emoji: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .size(48.dp)
                .semantics { role = Role.Button }
                .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = emoji,
                fontSize = 28.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Horizontal row of reaction chips displayed below a message bubble.
 *
 * Shows each reaction emoji with its count as a compact chip.
 * Positioned appropriately for sent/received messages using alignment.
 * Chips are styled with Material3 colors that adapt to the message type.
 * Own reactions are highlighted with a distinct surfaceVariant color per Material Design 3.
 *
 * @param reactions List of reactions to display (emoji + count)
 * @param isFromMe Whether the parent message is from the current user (affects alignment)
 * @param myIdentityHash The current user's identity hash to identify own reactions
 */
@Composable
fun ReactionDisplayRow(
    reactions: List<ReactionUi>,
    isFromMe: Boolean,
    myIdentityHash: String? = null,
    modifier: Modifier = Modifier,
) {
    if (reactions.isEmpty()) return

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        horizontalArrangement =
            if (isFromMe) {
                Arrangement.End
            } else {
                Arrangement.Start
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            reactions.forEach { reaction ->
                // Check if the current user has reacted with this emoji
                val isOwnReaction =
                    myIdentityHash != null &&
                        reaction.senderHashes.any { it.equals(myIdentityHash, ignoreCase = true) }

                ReactionChip(
                    reaction = reaction,
                    isOwnReaction = isOwnReaction,
                )
            }
        }
    }
}

/**
 * Individual reaction chip displaying an emoji with its count.
 *
 * Styled as a compact pill-shaped surface with the emoji and count.
 * Colors adapt based on whether the current user has reacted with this emoji.
 * Per Material Design 3: own reactions use surfaceVariant for visual distinction.
 *
 * @param reaction The reaction data (emoji and count)
 * @param isOwnReaction Whether the current user has reacted with this emoji
 */
@Composable
private fun ReactionChip(
    reaction: ReactionUi,
    isOwnReaction: Boolean,
    modifier: Modifier = Modifier,
) {
    // Material Design 3: Use surfaceVariant for own reactions (highlighted)
    // and surfaceContainerHigh for others' reactions (neutral)
    val backgroundColor =
        if (isOwnReaction) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }

    val countColor =
        if (isOwnReaction) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    Surface(
        modifier = modifier.height(24.dp),
        shape = RoundedCornerShape(12.dp),
        color = backgroundColor,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = reaction.emoji,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            if (reaction.count > 1) {
                Text(
                    text = reaction.count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = countColor,
                )
            }
        }
    }
}

/**
 * Signal-style reaction mode overlay.
 *
 * Displays a full-screen dimmed scrim with elevated emoji bar and action buttons
 * positioned to avoid overlap. The background is faded to 50% opacity while the
 * selected message and UI elements remain at full brightness.
 *
 * @param messageId ID of the selected message
 * @param isFromMe Whether the message is from the current user
 * @param isFailed Whether the message failed to send
 * @param onReactionSelected Callback when an emoji is selected
 * @param onShowFullPicker Callback to show the full emoji picker
 * @param onReply Callback for the reply action
 * @param onCopy Callback for the copy action
 * @param onSelectText Optional callback to open a selectable-text view (text messages only)
 * @param onViewDetails Optional callback for viewing message details (all messages)
 * @param onRetry Optional callback for retrying failed messages
 * @param onDismiss Callback when the overlay is dismissed
 * @param modifier Optional modifier for the overlay
 */
@Suppress("UnusedParameter") // messageId and isFailed reserved for future use (e.g., logging, analytics)
@Composable
fun ReactionModeOverlay(
    messageId: String,
    isFromMe: Boolean,
    isFailed: Boolean,
    messageBitmap: androidx.compose.ui.graphics.ImageBitmap? = null,
    messageX: Float = 0f,
    messageY: Float = 0f,
    messageWidth: Int = 0,
    messageHeight: Int = 0,
    /**
     * The message's text content, used as a never-blank fallback when the
     * snapshot bitmap is missing or invalid (COLUMBA-20). When null or blank
     * the fallback is omitted and only the bars render.
     */
    messageContent: String? = null,
    onReactionSelected: (String) -> Unit,
    onShowFullPicker: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onSelectText: (() -> Unit)? = null,
    onViewDetails: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    /** Download the voice attachment of a sent message. Null = action hidden. */
    onVoiceDownload: (() -> Unit)? = null,
    /** Re-send a fresh copy of a sent voice message. Null = action hidden. */
    onVoiceResend: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    /** Threads P2: "Thread from here" (case 2). Null = action hidden (flag off or inside a thread). */
    onThreadFromHere: (() -> Unit)? = null,
    /** Called when dismiss animation starts */
    onDismissStarted: () -> Unit = {},
    /** Called when dismiss animation completes */
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var visible by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current

    // Fallback height for the (rare) case where the overlay is measured in an
    // unbounded/zero-height parent: use the full window height.
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val fallbackHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    // Animated offset for message position (animates from its in-chat position to
    // the resolved layout position, and back on dismiss)
    val animatedOffsetY = remember { Animatable(messageY) }

    // Become visible on mount. The position animation is driven from inside the
    // BoxWithConstraints below, where the resolved layout is known.
    LaunchedEffect(Unit) {
        visible = true
    }

    // Function to handle dismiss with reverse animation
    val handleDismiss: () -> Unit = {
        if (!isDismissing) {
            isDismissing = true
            onDismissStarted() // Show original message immediately
            scope.launch {
                // Start fade out immediately, then animate message back
                visible = false
                // Animate message back to original position (runs during fade out)
                animatedOffsetY.animateTo(
                    targetValue = messageY,
                    animationSpec =
                        spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow,
                        ),
                )
                // Dismiss after animation completes
                onDismiss()
            }
        }
    }

    // Wrap callbacks to trigger dismiss animation after action
    val wrappedOnReactionSelected: (String) -> Unit = { emoji ->
        onReactionSelected(emoji)
        handleDismiss()
    }

    val wrappedOnShowFullPicker: () -> Unit = {
        onShowFullPicker()
        // Note: Don't dismiss here - full picker dialog handles its own dismiss
    }

    val wrappedOnReply: () -> Unit = {
        onReply()
        handleDismiss()
    }

    val wrappedOnCopy: () -> Unit = {
        onCopy()
        handleDismiss()
    }

    val wrappedOnSelectText: (() -> Unit)? =
        onSelectText?.let {
            {
                // Exit reaction mode immediately before showing the selection dialog so the
                // dialog isn't layered behind the overlay scrim.
                onDismiss()
                it()
            }
        }

    val wrappedOnViewDetails: (() -> Unit)? =
        onViewDetails?.let {
            {
                // Exit reaction mode immediately before navigating (no animation needed)
                // This ensures back navigation returns to chat, not the overlay
                onDismiss()
                it()
            }
        }

    val wrappedOnRetry: (() -> Unit)? =
        onRetry?.let {
            {
                it()
                handleDismiss()
            }
        }

    val wrappedOnDelete: (() -> Unit)? =
        onDelete?.let {
            {
                it()
                // Note: Don't dismiss here - delete confirmation dialog handles its own dismiss
            }
        }

    val wrappedOnThreadFromHere: (() -> Unit)? =
        onThreadFromHere?.let {
            {
                it()
                handleDismiss()
            }
        }

    val wrappedOnVoiceDownload: (() -> Unit)? =
        onVoiceDownload?.let {
            {
                // Launch the document picker before the dismiss animation so the
                // launcher runs while composition is still active.
                it()
                handleDismiss()
            }
        }

    val wrappedOnVoiceResend: (() -> Unit)? =
        onVoiceResend?.let {
            {
                // The resend confirmation dialog handles its own dismiss.
                it()
            }
        }

    AnimatedVisibility(
        visible = visible,
        enter =
            fadeIn(
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            ),
        exit =
            fadeOut(
                animationSpec = tween(durationMillis = 150, easing = LinearOutSlowInEasing),
            ),
    ) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = handleDismiss,
                    ),
        ) {
            // Resolve the on-screen layout against the *measured* container size.
            // That can be smaller than the window height (system bar insets,
            // non-full-screen embedding, tests); laying out against it is what
            // keeps the context menu on screen in every case. Small messages are
            // centered with the bars adjacent; very long messages pin the bars to
            // the top/bottom safe areas and cap + scroll the message.
            val measuredHeightPx = constraints.maxHeight.toFloat()
            val screenHeightPx =
                if (measuredHeightPx.isFinite() && measuredHeightPx > 0f) measuredHeightPx
                else fallbackHeightPx
            val layout =
                calculateOverlayLayout(
                    messageHeight = messageHeight,
                    dimensions =
                        OverlayLayoutDimensions(
                            screenHeight = screenHeightPx,
                            // InlineReactionBar renders at 64dp (48dp emoji buttons +
                            // 8dp top + 8dp bottom Row padding); MessageActionButtons
                            // renders at 56dp (48dp icon buttons + 4dp top + 4dp bottom).
                            // The reservations must match the true rendered heights or
                            // the pinned layout under-reserves the reaction bar and the
                            // message preview / action bar overlap its lower 8dp.
                            emojiBarHeight = with(density) { 64.dp.toPx() },
                            emojiBarGap = with(density) { 76.dp.toPx() },
                            actionButtonsHeight = with(density) { 56.dp.toPx() },
                            actionButtonsGap = with(density) { 12.dp.toPx() },
                            topPadding = with(density) { 48.dp.toPx() },
                            bottomPadding = with(density) { 48.dp.toPx() },
                        ),
                )

            // Animate the message from its in-chat position to the resolved one.
            LaunchedEffect(layout.messageFinalY) {
                animatedOffsetY.animateTo(
                    targetValue = layout.messageFinalY,
                    animationSpec =
                        spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow,
                        ),
                )
            }

            // Dimmed scrim background
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f)),
            )

            // The emoji bar and action buttons are positioned at the resolved
            // on-screen layout coordinates. They render unconditionally (even when
            // the message snapshot is missing or recycled, COLUMBA-20) so the
            // context menu is never lost, and calculateOverlayLayout guarantees
            // they are fully on screen. For messages that fit, the bars sit
            // adjacent to the message (which springs into place); for very long
            // messages the bars are pinned to the top/bottom safe areas.
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, layout.emojiBarY.toInt()) },
            ) {
                InlineReactionBar(
                    onReactionSelected = wrappedOnReactionSelected,
                    onShowFullPicker = wrappedOnShowFullPicker,
                    modifier =
                        Modifier
                            .align(if (isFromMe) Alignment.TopEnd else Alignment.TopStart)
                            .padding(horizontal = 16.dp),
                )
            }

            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, layout.actionButtonsY.toInt()) },
            ) {
                MessageActionButtons(
                    onReply = wrappedOnReply,
                    onCopy = wrappedOnCopy,
                    onSelectText = wrappedOnSelectText,
                    onViewDetails = wrappedOnViewDetails,
                    onRetry = wrappedOnRetry,
                    onVoiceDownload = wrappedOnVoiceDownload,
                    onVoiceResend = wrappedOnVoiceResend,
                    onThreadFromHere = wrappedOnThreadFromHere,
                    onDelete = wrappedOnDelete,
                    modifier =
                        Modifier
                            .align(if (isFromMe) Alignment.TopEnd else Alignment.TopStart)
                            .padding(horizontal = 16.dp),
                )
            }

            // Message preview with animation.
            // Guard against recycled/invalid underlying bitmap (COLUMBA-20): when
            // the snapshot is missing we fall back to the message's text so the
            // preview area is never blank between the bars.
            val validBitmap =
                messageBitmap?.let { bitmap ->
                    try {
                        val androidBitmap = bitmap.asAndroidBitmap()
                        if (!androidBitmap.isRecycled) bitmap else null
                    } catch (_: Exception) {
                        null
                    }
                }
            val displayWidthDp = with(density) { messageWidth.toDp() }
            val containerHeightDp = with(density) { layout.messageContainerHeight.toDp() }
            // The snapshot is scaled so the whole preview fits the space between
            // the bars (down to the minimum legible scale). The scaled size is
            // computed from the *bitmap* dimensions times the layout scale so
            // the preview keeps the bubble's aspect ratio.
            val previewWidthDp = displayWidthDp * layout.previewScale
            val previewHeightDp =
                with(density) { (layout.bitmapHeight * layout.previewScale).toDp() }
            val bubbleShape =
                RoundedCornerShape(
                    topStart = 20.dp,
                    topEnd = 20.dp,
                    bottomStart = if (isFromMe) 20.dp else 4.dp,
                    bottomEnd = if (isFromMe) 4.dp else 20.dp,
                )
            val viewportModifier =
                Modifier
                    .offset {
                        IntOffset(messageX.toInt(), animatedOffsetY.value.toInt())
                    }
                    .width(displayWidthDp)
                    .height(containerHeightDp)
                    .clip(bubbleShape)
            if (validBitmap != null) {
                val bitmap = validBitmap
                // The preview keeps full opacity during the enter/exit
                // animation. When it is scrollable (scaled preview still
                // taller than the viewport) the scroll modifier is
                // outermost so the scroll range equals the overflow; the
                // surrounding viewport clips the corners. When the preview
                // fits, no scroll is attached.
                val previewModifier =
                    if (layout.messageScrollable) {
                        Modifier
                            .verticalScroll(rememberScrollState())
                            .width(previewWidthDp)
                            .height(previewHeightDp)
                            .align(if (isFromMe) Alignment.TopEnd else Alignment.TopStart)
                    } else {
                        Modifier
                            .width(previewWidthDp)
                            .height(previewHeightDp)
                            .align(if (isFromMe) Alignment.TopEnd else Alignment.TopStart)
                    }
                Box(viewportModifier) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.reaction_selected_message),
                        modifier = previewModifier,
                    )
                }
            } else {
                // Never-blank fallback: render the message text itself,
                // scrollable within the same viewport, so a failed or
                // missing snapshot never leaves a blank area.
                val fallbackText = messageContent?.takeIf { it.isNotBlank() }
                if (fallbackText != null) {
                    Box(viewportModifier) {
                        SelectableMessageText(
                            text = fallbackText,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Selectable copy of a message body.
 *
 * Wraps the text in a [SelectionContainer] so the user can highlight and copy arbitrary
 * substrings via the platform text-selection toolbar — which the chat bubble itself cannot
 * offer because its long-press gesture is reserved for reaction mode (issue #920).
 *
 * @param text The message body to display selectably
 * @param modifier Optional modifier for the text
 */
@Composable
fun SelectableMessageText(
    text: String,
    modifier: Modifier = Modifier,
) {
    // The SelectionContainer must claim the drag gesture uncontested, so the scroll lives
    // *inside* it on the Text rather than on the container — otherwise on long (>400dp)
    // messages the scroll handler steals drags meant to extend a selection.
    SelectionContainer(modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}

/**
 * Dialog that presents a message body as selectable text.
 *
 * Lets the user highlight and copy substrings of a message (issue #920). The chat bubble
 * reserves long-press for reaction mode, so substring selection is surfaced here instead.
 *
 * @param text The message body to display
 * @param onDismiss Callback when the dialog is dismissed
 */
@Composable
fun SelectableTextDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reaction_select_text)) },
        text = {
            SelectableMessageText(
                text = text,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.nomadnet_identify_done_button))
            }
        },
    )
}

/**
 * Action buttons for reaction mode overlay.
 * Displays a horizontal row of action buttons (Retry, Reply, Copy, View Details).
 *
 * @param onReply Callback for reply action
 * @param onCopy Callback for copy action
 * @param onSelectText Optional callback for the select-text action (shown only when non-null)
 * @param onViewDetails Optional callback for view details (shown for sent messages)
 * @param onRetry Optional callback for retry (shown for failed messages)
 * @param onDelete Optional callback for delete action
 * @param modifier Optional modifier for the buttons container
 */
@Composable
private fun MessageActionButtons(
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onSelectText: (() -> Unit)? = null,
    onViewDetails: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onVoiceDownload: (() -> Unit)? = null,
    onVoiceResend: (() -> Unit)? = null,
    onThreadFromHere: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Retry button (failed messages only)
            if (onRetry != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.Refresh,
                    label = stringResource(R.string.call_history_retry),
                    onClick = onRetry,
                )
            }

            // Reply button (all messages)
            ReactionModeActionButton(
                icon = Icons.AutoMirrored.Filled.Reply,
                label = stringResource(R.string.reply_comp_reply),
                onClick = onReply,
            )

            // Threads P2: start a thread from this message (Main view only)
            if (onThreadFromHere != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.Chat,
                    label = stringResource(R.string.thread_from_here),
                    onClick = onThreadFromHere,
                )
            }

            // Copy button (all messages)
            ReactionModeActionButton(
                icon = Icons.Default.ContentCopy,
                label = stringResource(R.string.qr_composables_copy),
                onClick = onCopy,
            )

            // Voice actions (sent voice messages only)
            if (onVoiceDownload != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.Download,
                    label = stringResource(R.string.message_voice_download),
                    onClick = onVoiceDownload,
                )
            }
            if (onVoiceResend != null) {
                ReactionModeActionButton(
                    icon = Icons.AutoMirrored.Filled.Send,
                    label = stringResource(R.string.message_voice_resend),
                    onClick = onVoiceResend,
                )
            }

            // Select text button (only for messages with selectable text content)
            if (onSelectText != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.SelectAll,
                    label = stringResource(R.string.reaction_select_text),
                    onClick = onSelectText,
                )
            }

            // View Details button (shown for all messages)
            if (onViewDetails != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.Info,
                    label = stringResource(R.string.reaction_details),
                    onClick = onViewDetails,
                )
            }

            // Delete button (all messages)
            if (onDelete != null) {
                ReactionModeActionButton(
                    icon = Icons.Default.Delete,
                    label = stringResource(R.string.delete),
                    onClick = onDelete,
                )
            }
        }
    }
}

/**
 * Individual action button for the reaction mode overlay.
 *
 * @param icon The icon to display
 * @param label The accessibility label
 * @param onClick Callback when the button is clicked
 * @param modifier Optional modifier
 */
@Composable
private fun ReactionModeActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current

    IconButton(
        onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
        modifier = modifier.size(48.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
    }
}
