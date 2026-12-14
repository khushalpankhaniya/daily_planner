/**
 * Allows users to insert vision-board or journal photos clipped cleanly to circle/quadrant shapes.
 * Launches the system photo picker, validates <= 10 MB, downscales to 1600px JPEG, and saves locally.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.ImageElement
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.canvasZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val MAX_IMAGE_BYTES = 10L * 1024L * 1024L
private const val MAX_IMAGE_DIMENSION_PX = 1600
private const val JPEG_QUALITY = 85

/**
 * Lets users populate template photo zones directly from the Android system photo picker.
 * Copies downscaled JPEGs into app storage so local planners never break if the gallery photo moves.
 */
@Composable
fun ImageElementView(
    element: ImageElement,
    baseScale: Float,
    onElementUpdate: (ImageElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember(element.id) { MutableInteractionSource() }
    val errorMsg = stringResource(R.string.editor_image_too_large_or_invalid)

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                importAndCompressImage(context, uri)
            }
            if (savedPath != null) {
                onElementUpdate(element.copy(value = savedPath))
            } else {
                Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val clipShape: Shape? = remember(element.shape, element.circle, baseScale) {
        when {
            element.shape.equals("circle", ignoreCase = true) -> CircleShape
            element.shape.equals("circle_quadrant", ignoreCase = true) && element.circle != null ->
                circleQuadrantShape(element.x, element.y, element.circle, baseScale)
            else -> null
        }
    }

    val boxModifier = modifier
        .fillMaxSize()
        .let { if (clipShape != null) it.clip(clipShape) else it }
        .clickable(
            enabled = element.editable,
            interactionSource = interactionSource,
            indication = null
        ) {
            pickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

    Box(modifier = boxModifier, contentAlignment = Alignment.Center) {
        val rawValue = element.value?.takeIf { it.isNotBlank() }
        if (rawValue != null) {
            val resolvedModel = remember(rawValue) {
                if (rawValue.startsWith("/")) {
                    File(rawValue).takeIf { it.exists() }
                } else {
                    rawValue
                }
            }
            var loadError by remember(rawValue) { mutableStateOf(false) }

            if (resolvedModel != null && !loadError) {
                val contentScale = when (element.fit?.lowercase()) {
                    "contain", "fit" -> ContentScale.Fit
                    else -> ContentScale.Crop
                }
                AsyncImage(
                    model = resolvedModel,
                    contentDescription = element.placeholder,
                    contentScale = contentScale,
                    onState = { state ->
                        if (state is AsyncImagePainter.State.Error) {
                            loadError = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.BrokenImage,
                    contentDescription = element.placeholder,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

/**
 * Validates, downscales (<= 1600px), and writes a picked gallery image to internal app storage as JPEG.
 * Why: shared by [ImageElementView] and [AreaElementView] so local planners never break if gallery files move.
 */
internal fun importAndCompressImage(context: Context, uri: Uri): String? {
    val sizeBytes = queryFileSize(context, uri)
    if (sizeBytes != null && sizeBytes > MAX_IMAGE_BYTES) {
        return null
    }

    val rawBytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readBytes()
        if (bytes.size > MAX_IMAGE_BYTES) return null
        bytes
    } ?: return null

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
    if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

    val sampleSize = calculateInSampleSize(
        boundsOpts.outWidth,
        boundsOpts.outHeight,
        MAX_IMAGE_DIMENSION_PX
    )
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null

    val maxSide = maxOf(decoded.width, decoded.height)
    val scaled = if (maxSide > MAX_IMAGE_DIMENSION_PX) {
        val ratio = MAX_IMAGE_DIMENSION_PX.toFloat() / maxSide.toFloat()
        val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }

    // Read EXIF orientation from a fresh stream and rotate/flip if needed; keep scaled on any error.
    val oriented = runCatching {
        val orientation = context.contentResolver.openInputStream(uri)?.use { exifStream ->
            ExifInterface(exifStream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
        val transform = exifOrientationToTransform(orientation)
        if (transform.degrees == 0f && !transform.flipHorizontal) {
            scaled
        } else {
            val matrix = Matrix().apply {
                if (transform.flipHorizontal) postScale(-1f, 1f)
                if (transform.degrees != 0f) postRotate(transform.degrees)
            }
            Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, matrix, true).also {
                if (it !== scaled) scaled.recycle()
            }
        }
    }.getOrElse {
        scaled
    }

    val dir = File(context.filesDir, "planner_images").apply { mkdirs() }
    val outFile = File(dir, "${UUID.randomUUID()}.jpg")
    return try {
        FileOutputStream(outFile).use { fos ->
            oriented.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
        }
        outFile.absolutePath
    } finally {
        oriented.recycle()
    }
}

/**
 * Pure rotation/flip output derived from an EXIF orientation tag.
 * Why: lets EXIF orientation math be unit-tested on the JVM without Android framework classes.
 */
internal data class ExifOrientationTransform(
    val degrees: Float,
    val flipHorizontal: Boolean
)

/**
 * Maps an EXIF orientation constant to clockwise rotation degrees and an initial horizontal flip flag.
 * Why: corrects camera photos taken in portrait or mirrored orientations before JPEG compression.
 * How: represents all 8 EXIF symmetries as optional horizontal flip followed by 0/90/180/270 rotation.
 */
internal fun exifOrientationToTransform(orientation: Int): ExifOrientationTransform {
    return when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifOrientationTransform(0f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_180 -> ExifOrientationTransform(180f, flipHorizontal = false)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifOrientationTransform(180f, flipHorizontal = true)
        ExifInterface.ORIENTATION_TRANSPOSE -> ExifOrientationTransform(270f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_90 -> ExifOrientationTransform(90f, flipHorizontal = false)
        ExifInterface.ORIENTATION_TRANSVERSE -> ExifOrientationTransform(90f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_270 -> ExifOrientationTransform(270f, flipHorizontal = false)
        else -> ExifOrientationTransform(0f, flipHorizontal = false)
    }
}

private fun queryFileSize(context: Context, uri: Uri): Long? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (idx != -1 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else null
        }
    }.getOrNull()
}

private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
    var inSampleSize = 1
    while (width / inSampleSize > maxDim * 2 || height / inSampleSize > maxDim * 2) {
        inSampleSize *= 2
    }
    return inSampleSize
}

/**
 * Clips a zone to the intersection of its bounding box and a circle in template canvas coordinates.
 * Shared by [ImageElementView] and [AreaElementView] for `circle_quadrant` shapes.
 */
internal fun circleQuadrantShape(
    elementX: Float,
    elementY: Float,
    circle: ImageElement.CircleSpec,
    baseScale: Float
): Shape = CircleQuadrantShape(elementX, elementY, circle, baseScale)

private class CircleQuadrantShape(
    private val elementX: Float,
    private val elementY: Float,
    private val circle: ImageElement.CircleSpec,
    private val baseScale: Float
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val localCx = (circle.cx - elementX) * baseScale
        val localCy = (circle.cy - elementY) * baseScale
        val r = circle.r * baseScale
        val circlePath = Path().apply {
            addOval(Rect(localCx - r, localCy - r, localCx + r, localCy + r))
        }
        val boxPath = Path().apply {
            addRect(Rect(0f, 0f, size.width, size.height))
        }
        val clipped = Path().apply {
            op(boxPath, circlePath, PathOperation.Intersect)
        }
        return Outline.Generic(clipped)
    }
}

@Preview(showBackground = true)
@Composable
private fun ImageElementViewPreview() {
    PlannerTheme {
        CanvasZoneLayout(canvasWidth = 120f, canvasHeight = 120f, baseScale = 3f) {
            ImageElementView(
                element = ImageElement(id = "photo", x = 0f, y = 0f, w = 120f, h = 120f, shape = "circle"),
                baseScale = 3f,
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 0f, 120f, 120f, 120f, 120f)
            )
        }
    }
}
