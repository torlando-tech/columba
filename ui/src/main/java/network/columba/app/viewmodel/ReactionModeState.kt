package network.columba.app.viewmodel

import androidx.compose.ui.graphics.ImageBitmap

data class ReactionModeState(
    val messageId: String,
    val targetScrollIndex: Int,
    val isFromMe: Boolean,
    val isFailed: Boolean = false,
    val messageBitmap: ImageBitmap? = null,
    val messageX: Float = 0f,
    val messageY: Float = 0f,
    val messageWidth: Int = 0,
    val messageHeight: Int = 0,
    // Unique ID for each overlay instance
    val instanceId: Long = System.currentTimeMillis(),
    // Controls message visibility during overlay animation
    val isMessageHidden: Boolean = true,
)
