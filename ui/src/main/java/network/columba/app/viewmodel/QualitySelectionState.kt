package network.columba.app.viewmodel

import android.content.Context
import android.net.Uri
import network.columba.app.ui.model.ImageCompressionPreset

/**
 * State for the image quality selection dialog.
 *
 * @property imageUri The URI of the image to be compressed
 * @property context The Android context for image processing
 * @property recommendedPreset The preset recommended based on link speed probe
 * @property transferTimeEstimates Map of preset to estimated transfer time string
 */
data class QualitySelectionState(
    val imageUri: Uri,
    val context: Context,
    val recommendedPreset: ImageCompressionPreset,
    val transferTimeEstimates: Map<ImageCompressionPreset, String?>,
)
