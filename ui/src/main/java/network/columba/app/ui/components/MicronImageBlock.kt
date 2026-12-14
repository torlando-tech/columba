package network.columba.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.ui.R
import network.columba.app.micron.MicronElement
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PageImageStatus
import network.columba.app.util.ImageUtils
import kotlin.math.roundToInt

/**
 * Renders one Micron `Image` element, upstream-parity chrome rules (Torlando
 * 2026-09-07):
 *
 * - LOADED: the image, raw and inline. No border, no card, no scrim — the
 *   terminal draws graphics with no chrome and neither do we. Tap does
 *   nothing; long-press is the only affordance (M3 modal bottom sheet:
 *   Save to gallery / Reload / Copy link).
 * - Everything else (placeholder, loading, denied, failed) is *text in place
 *   of the image* — a subtle dashed-outline low-emphasis box, mirroring the
 *   terminal's one-line placeholder, not a Material component.
 *
 * Sizing (locked decision: fixed constant, clamp to viewport):
 * `w=40` -> 40 * 8.dp, `h=10` -> 10 * 16.dp (2:1 terminal cell aspect),
 * `50%` -> fraction of available width, `n` -> intrinsic size clamped to
 * width, none -> full width with height derived from the image aspect.
 */

private const val DP_PER_COLUMN = 8f
private const val DP_PER_ROW = 16f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicronImageBlock(
    element: MicronElement.Image,
    state: PageImageState?,
    maxBlockSize: Dp = Dp.Unspecified,
    indentLevel: Int = 0,
    /**
     * Viewport width to fall back to when the element has no explicit `w=`
     * spec. In MONOSPACE_SCROLL the page Column is wrapped in a
     * `horizontalScroll`, which measures children with unbounded width -
     * `fillMaxWidth()` then resolves to 0 and the image collapses (issue:
     * "tap to load" loads but nothing renders). Passing the viewport width
     * (the screen already captures it in `BoxWithConstraints` before the
     * scrolls unbind) gives the image a finite width to lay out against.
     * Left `Unspecified` in bounded contexts (PROPORTIONAL_WRAP's
     * LazyColumn) where `fillMaxWidth` is correct.
     */
    minLineWidth: Dp = Dp.Unspecified,
    onImageTapToLoad: () -> Unit = {},
    onImageReload: () -> Unit = {},
    onCopyLink: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val indent = (indentLevel * 8).dp
    val effectiveState = state ?: PageImageState()

    // Long-press action sheet (M3: non-destructive item actions -> modal
    // bottom sheet, the Google Photos idiom).
    var showSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val defaultAlt = stringResource(R.string.micron_img_default_alt)

    val blockModifier =
        modifier
            .padding(start = indent, top = 6.dp, bottom = 6.dp)
            .let { m ->
                if (maxBlockSize != Dp.Unspecified) {
                    m.graphicsLayer { clip = false }
                } else {
                    m
                }
            }

    when (effectiveState.status) {
        PageImageStatus.LOADED -> {
            val file = effectiveState.file
            if (file != null) {
                val targetWidth = resolveImageSize(element.width, DP_PER_COLUMN)
                val targetHeight = resolveImageSize(element.height, DP_PER_ROW)
                // Percentage width -> parent-relative fraction (100% = full
                // width). Resolved separately from targetWidth (which only
                // handles explicit numeric dp values).
                val widthFraction = resolveImageFraction(element.width)
                // Decode the cached file directly off the main thread and
                // render a bitmap. Coil's rememberAsyncImagePainter gates its
                // load on onDraw, but this Image is laid out at height 0 while
                // the painter is in the Loading state (no intrinsic size), so
                // the load never dispatches and the state is stuck at Loading
                // forever - Coil 2.7.0 documents this: "will not finish
                // loading if onDraw is not called". The image cache enforces
                // the WebP magic before this status exists, so a local decode
                // cannot reject the payload; it only fails on corrupt files,
                // which fall back to the in-flight placeholder.
                // Key on the absolute path (not the File instance): the cache
                // hands back a fresh File wrapper per lookup, and File has
                // identity equality, so an instance key would re-decode on
                // every re-scan.
                val filePath = file.absolutePath
                var decoded by remember(filePath) { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(filePath) {
                    val loaded =
                        withContext(Dispatchers.IO) {
                            // Bounds-first, sampled decode: caps the decoded
                            // dimension so a page-controlled image cannot
                            // allocate an unbounded bitmap and crash the app
                            // with an uncaught OutOfMemoryError (issue 2).
                            decodePageImageFile(file)
                        }
                    // Guard against a stale decode landing after the file key
                    // changed (rapid re-scan): only apply the result for the
                    // path this launch started with.
                    if (decoded != loaded) decoded = loaded
                }
                // The Row is the block-level element (mirrors a text line, which
                // stays visible in MONOSPACE_SCROLL via widthIn(min = viewport)).
                // That mode wraps the page Column in a horizontalScroll that
                // measures children with unbounded width, so a child with no
                // explicit width (fillMaxWidth) resolves to ~0 and the image is
                // invisible even though fetch + cache + LOADED state all succeeded
                // (issue: "tap to load" loads but nothing renders). A hard
                // .width(viewport) - not widthIn(min) - is required: it bounds the
                // Row so the inner Image's fillMaxWidth resolves against a finite
                // width instead of infinity. In bounded contexts (PROPORTIONAL_
                // WRAP's LazyColumn) fillMaxWidth is correct as before.
                val rowModifier =
                    blockModifier
                        .let { m ->
                            if (minLineWidth != Dp.Unspecified) m.width(minLineWidth)
                            else m.fillMaxWidth()
                        }
                        .testTag("micron-image-loaded")
                Row(
                    modifier = rowModifier,
                    horizontalArrangement = horizontalArrangementFor(element.align),
                ) {
                    // Height: explicit h= wins; otherwise derive from the
                    // decoded bitmap's aspect ratio so the image scales to its
                    // width (full-width no-spec or explicit w=) instead of
                    // falling back to the bitmap's intrinsic height (which left
                    // a full-width square drawn small-and-centered). w=n keeps
                    // its intrinsic height.
                    val imageBitmap = decoded
                    // Compose aspectRatio is width/height.
                    val aspect = imageBitmap?.let { it.width.toFloat() / it.height.toFloat() }
                    val imageModifier =
                        Modifier
                            .combinedClickable(
                                onClick = {}, // tap-inert, upstream parity
                                onLongClick = { showSheet = true },
                            )
                            .let { m ->
                                when {
                                    // Percent width: a fraction of the Row,
                                    // which already carries the block width.
                                    // Resolves correctly in MONOSPACE_SCROLL
                                    // (bounded by the viewport) and bounded
                                    // layouts (the content column).
                                    widthFraction != null -> m.fillMaxWidth(widthFraction)
                                    // Explicit numeric width (narrower than the
                                    // Row, so horizontal alignment applies).
                                    targetWidth != null -> m.width(targetWidth.coerceAtLeast(0.dp))
                                    // w=n: intrinsic size, clamped to the viewport.
                                    element.width == "n" ->
                                        m.let { mm ->
                                            if (minLineWidth != Dp.Unspecified) mm.widthIn(max = minLineWidth) else mm
                                        }
                                    // No spec: fill the Row, which already carries
                                    // the block width.
                                    else -> m.fillMaxWidth()
                                }
                            }
                            .let { m ->
                                val h = targetHeight
                                if (h != null) m.height(h) else m
                            }
                            .let { m ->
                                // Responsive height for the width-constrained,
                                // height-free cases (no spec and explicit w=).
                                if (targetHeight == null && element.width != "n" && aspect != null) {
                                    m.aspectRatio(aspect)
                                } else {
                                    m
                                }
                            }
                    if (imageBitmap != null) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = element.alt.ifBlank { defaultAlt },
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier,
                        )
                    } else {
                        // Local decode in flight (bounded by the 16 MiB policy
                        // cap): hold a same-width blank so the row keeps its
                        // position until the bitmap lands.
                        Box(modifier = imageModifier)
                    }
                }
            } else {
                ImagePlaceholder(
                    element = element,
                    statusLine = null,
                    showTapAffordance = false,
                    onClick = onImageTapToLoad,
                    modifier = blockModifier,
                )
            }
        }

        PageImageStatus.LOADING -> {
            ImagePlaceholder(
                element = element,
                statusLine = loadingStatusLine(effectiveState),
                showTapAffordance = false,
                onClick = {},
                modifier = blockModifier.testTag("micron-image-loading"),
            )
        }

        PageImageStatus.DENIED -> {
            ImagePlaceholder(
                element = element,
                statusLine = stringResource(R.string.micron_img_access_denied),
                showTapAffordance = false,
                onClick = {},
                icon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                modifier = blockModifier.testTag("micron-image-denied"),
            )
        }

        PageImageStatus.FAILED -> {
            ImagePlaceholder(
                element = element,
                statusLine = effectiveState.error?.resolve(context) ?: context.getString(R.string.page_image_error_loading),
                showTapAffordance = true,
                onClick = onImageReload,
                modifier = blockModifier.testTag("micron-image-failed"),
            )
        }

        PageImageStatus.PLACEHOLDER -> {
            ImagePlaceholder(
                element = element,
                statusLine = null,
                showTapAffordance = true,
                onClick = onImageTapToLoad,
                modifier = blockModifier.testTag("micron-image-placeholder"),
            )
        }

        PageImageStatus.MALFORMED -> {
            // Structurally invalid image URL: render the error, but no
            // tap-to-retry affordance - it can never resolve to a fetch, so
            // offering a retry would be a dead no-op (issue 8).
            ImagePlaceholder(
                element = element,
                statusLine = effectiveState.error?.resolve(context) ?: context.getString(R.string.page_image_invalid_url),
                showTapAffordance = false,
                onClick = {},
                modifier = blockModifier.testTag("micron-image-malformed"),
            )
        }
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = sheetState,
            modifier = Modifier.testTag("micron-image-sheet"),
        ) {
            Text(
                text = element.alt.ifBlank { defaultAlt },
                style = typography.titleSmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            SheetAction(Icons.Outlined.SaveAlt, stringResource(R.string.micron_img_save_to_gallery)) {
                effectiveState.file?.let { f ->
                    saveImageToGallery(context, f.absolutePath, f.name)
                }
                scope.launch { sheetState.hide() }.invokeOnCompletion { showSheet = false }
            }
            SheetAction(Icons.Outlined.Refresh, stringResource(R.string.micron_img_reload)) {
                onImageReload()
                scope.launch { sheetState.hide() }.invokeOnCompletion { showSheet = false }
            }
            SheetAction(Icons.Outlined.Image, stringResource(R.string.micron_img_copy_link)) {
                onCopyLink(element.url)
                scope.launch { sheetState.hide() }.invokeOnCompletion { showSheet = false }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SheetAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick)
                .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Text(label, style = typography.bodyLarge, color = colorScheme.onSurface)
    }
}

@Composable
private fun ImagePlaceholder(
    element: MicronElement.Image,
    statusLine: String?,
    showTapAffordance: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
) {
    val dashColor = colorScheme.outlineVariant
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    drawRect(
                        color = dashColor,
                        style =
                            Stroke(
                                width = 1.dp.toPx(),
                                pathEffect =
                                    PathEffect.dashPathEffect(
                                        floatArrayOf(6.dp.toPx(), 6.dp.toPx()),
                                        0f,
                                    ),
                            ),
                    )
                }
                .combinedClickable(
                    onClick = onClick,
                    enabled = showTapAffordance,
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.invoke()
                ?: Icon(
                    Icons.Outlined.Image,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                )
            Spacer(Modifier.width(8.dp))
            Text(
                text = element.alt.ifBlank { stringResource(R.string.micron_img_placeholder_alt) },
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (statusLine != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = statusLine,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
        if (showTapAffordance) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.micron_img_tap_to_load),
                style = typography.labelSmall,
                color = colorScheme.primary,
            )
        }
    }
}

@Composable
private fun loadingStatusLine(state: PageImageState): String {
    val pct = (state.progress * 100).roundToInt()
    val sizePart =
        if (state.totalBytes > 0) {
            stringResource(
                R.string.micron_img_loading_size,
                formatBytes(state.receivedBytes),
                formatBytes(state.totalBytes),
            )
        } else {
            ""
        }
    val speedPart = state.speedBps?.let { " - ${formatSpeed(it)}" } ?: ""
    return "$pct%$sizePart$speedPart".ifBlank { stringResource(R.string.micron_img_loading) }
}

/**
 * Terminal-cell size spec -> Dp (locked decision: fixed constants, clamp to
 * viewport - width is `1 col = 8.dp`, height is `1 row = 16.dp`, the 2:1
 * terminal cell aspect). `NN` (a count of units) -> `NN * dpPerUnit` dp.
 * `NN%` -> null here (handled as a parent-relative fraction by
 * resolveImageFraction). `n` (intrinsic) -> null, letting the image use its
 * natural size clamped by the parent. Malformed specs -> null.
 */
internal fun resolveImageSize(
    spec: String?,
    dpPerUnit: Float,
): Dp? {
    // Percent specs are resolved as a parent-relative fraction
    // (resolveImageFraction), not an absolute dp value.
    if (spec == null || spec == "n" || spec.endsWith("%")) return null
    // `spec` is a count of width/height units; each unit maps to `dpPerUnit`
    // dp, so the product is already a dp value (no density conversion).
    return spec.toFloatOrNull()?.times(dpPerUnit)?.dp
}

/**
 * Percentage width spec -> fraction of the available (parent) width.
 * `100%` -> 1.0f (full width), `50%` -> 0.5f. Non-percent and malformed
 * specs -> null. The fraction is applied via `fillMaxWidth(fraction)`, which
 * Compose resolves against the parent width (the Row already carries the
 * block width), so it is correct in both MONOSPACE_SCROLL (bounded by the
 * viewport) and bounded layouts (the content column).
 */
internal fun resolveImageFraction(spec: String?): Float? {
    if (spec == null || !spec.endsWith("%")) return null
    return spec.removeSuffix("%").toFloatOrNull()?.let { (it.coerceIn(0f, 100f)) / 100f }
}

/**
 * Max decoded dimension (px) for an inline page image. A wire-size-compliant
 * WebP can still carry dimensions whose decoded pixel buffer (width * height *
 * 4 bytes) far exceeds the 16 MiB compressed-file cap, and an unrestricted
 * `BitmapFactory.decodeFile` on such a payload throws `OutOfMemoryError` - an
 * `Error` that `runCatching` does not catch - crashing the app while rendering
 * a page-controlled image. We bounds-first decode (read dimensions with
 * `inJustDecodeBounds`), pick an `inSampleSize` via [ImageUtils.calculateSampleSize],
 * and decode at the sampled size, mirroring the repository's existing preview
 * load path (`ImageUtils.loadBitmap`). Capping the decoded dimension to
 * [MAX_DECODED_IMAGE_DIMENSION] keeps the worst-case bitmap allocation bounded
 * (<= ~16 MB) instead of proportional to the source resolution.
 */
internal const val MAX_DECODED_IMAGE_DIMENSION = 2048

/**
 * Decode a cached page-image [file] to an [ImageBitmap] using a bounds-first,
 * sampled strategy (see [MAX_DECODED_IMAGE_DIMENSION]). Returns null if the
 * file is missing, not a decodable image, or the decoded bitmap is empty.
 * Call on a background dispatcher; this is a blocking file + decode operation.
 */
internal fun decodePageImageFile(
    file: java.io.File,
    maxDimensionPx: Int = MAX_DECODED_IMAGE_DIMENSION,
): ImageBitmap? {
    // Bounds pass: read only the dimensions, no pixel allocation.
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
    val sampleSize = ImageUtils.calculateSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
    // Sampled pass: the allocation is now bounded by maxDimensionPx.
    val options =
        if (sampleSize > 1) {
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
        } else {
            null
        }
    val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    if (bitmap.width <= 0 || bitmap.height <= 0) {
        bitmap.recycle()
        return null
    }
    return bitmap.asImageBitmap()
}

private fun horizontalArrangementFor(align: String?): Arrangement.Horizontal =
    when (align) {
        "left" -> Arrangement.Start
        "right" -> Arrangement.End
        else -> Arrangement.Center
    }

internal fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000 -> "%.1f KiB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

internal fun formatSpeed(bps: Long): String =
    when {
        bps >= 1_000_000 -> "%.1f Mbps".format(bps / 1_000_000.0)
        bps >= 1_000 -> "%.1f kbps".format(bps / 1000.0)
        else -> "$bps bps"
    }

/**
 * Insert a media file into the system gallery via MediaStore (user-initiated,
 * so no storage permission needed on API 29+).
 */
fun saveImageToGallery(
    context: android.content.Context,
    filePath: String,
    displayName: String,
) {
    val resolver = context.contentResolver
    val values =
        android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/webp")
            put(
                android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                "Pictures/Columba",
            )
        }
    val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    if (uri != null) {
        resolver.openOutputStream(uri)?.use { out ->
            java.io.File(filePath).inputStream().use { it.copyTo(out) }
        }
        android.widget.Toast
            .makeText(context, context.getString(R.string.micron_img_saved_to_gallery), android.widget.Toast.LENGTH_SHORT)
            .show()
    } else {
        android.widget.Toast
            .makeText(context, context.getString(R.string.micron_img_save_failed), android.widget.Toast.LENGTH_SHORT)
            .show()
    }
}
