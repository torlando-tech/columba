package network.columba.app.ui.model

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Result of decoding image data from a message.
 *
 * @property rawBytes Raw image bytes (for animated GIFs with Coil)
 * @property bitmap Decoded static bitmap (for non-animated images)
 * @property isAnimated True if this is an animated GIF
 */
data class DecodedImageResult(
    val rawBytes: ByteArray,
    val bitmap: ImageBitmap?,
    val isAnimated: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as DecodedImageResult

        if (!rawBytes.contentEquals(other.rawBytes)) return false
        if (bitmap != other.bitmap) return false
        if (isAnimated != other.isAnimated) return false

        return true
    }

    override fun hashCode(): Int {
        var result = rawBytes.contentHashCode()
        result = 31 * result + (bitmap?.hashCode() ?: 0)
        result = 31 * result + isAnimated.hashCode()
        return result
    }
}
