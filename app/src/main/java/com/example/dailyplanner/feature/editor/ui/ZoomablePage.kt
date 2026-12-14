/**
 * Provides one unified pan, zoom, and viewport-reveal container for planner pages.
 * Wraps an unbounded page box in a single graphicsLayer transform and isolates multi-touch gestures.
 */
package com.example.dailyplanner.feature.editor.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Dimension
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.components.ErrorState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PAGE_ANIMATION_MS = 250

/**
 * Owns the single scale and pan offset shared between scrolling, pinch-zoom, and IME reveal.
 * Clamps offsets inside the current viewport bounds and persists state across rotation via [Saver].
 */
@Stable
class PageTransformState(
    initialScale: Float = 1f,
    initialOffset: Offset = Offset.Zero
) {
    var scale by mutableFloatStateOf(initialScale)
        private set
    var offset by mutableStateOf(initialOffset)
        private set

    fun updateTransform(
        newScale: Float,
        newOffset: Offset,
        viewportW: Float,
        viewportH: Float,
        pageW: Float,
        pageH: Float
    ) {
        val clampedScale = newScale.coerceIn(1f, 4f)
        scale = clampedScale
        offset = clampOffset(newOffset, clampedScale, viewportW, viewportH, pageW, pageH)
    }

    /**
     * Toggles between full-page fit and zoomed detail reading cleanly on double-tap.
     * Computes centroid-anchored target transform and interpolates over 250ms.
     */
    suspend fun animateDoubleTap(
        tap: Offset,
        viewportW: Float,
        viewportH: Float,
        pageW: Float,
        pageH: Float
    ) {
        val targetScale = if (scale > 1.2f) 1f else 2.5f
        val factor = targetScale / scale
        val rawTargetOffset = if (targetScale == 1f) {
            Offset(0f, offset.y / scale)
        } else {
            (offset - tap) * factor + tap
        }
        val targetOffset = clampOffset(rawTargetOffset, targetScale, viewportW, viewportH, pageW, pageH)
        animateTransformTo(targetScale, targetOffset)
    }

    /**
     * Prevents blank gaps after the keyboard opens/closes or device rotates.
     * Re-applies viewport clamping bounds against the current scale.
     */
    fun reclamp(viewportW: Float, viewportH: Float, pageW: Float, pageH: Float) {
        val clamped = clampOffset(offset, scale, viewportW, viewportH, pageW, pageH)
        if (clamped != offset) {
            offset = clamped
        }
    }

    /**
     * Keeps tiny focused zones readable above the keyboard without switching to a popup.
     * Auto-zooms zones shorter than 32dp to ~1.8x centered, otherwise pans within a 16dp margin.
     */
    suspend fun revealZone(
        rectInCanvasUnits: Rect,
        baseScale: Float,
        viewportW: Float,
        viewportH: Float,
        pageW: Float,
        pageH: Float,
        minHeightPx: Float,
        marginPx: Float
    ) {
        if (viewportW <= 0f || viewportH <= 0f || baseScale <= 0f) return
        val zonePageRect = Rect(
            left = rectInCanvasUnits.left * baseScale,
            top = rectInCanvasUnits.top * baseScale,
            right = rectInCanvasUnits.right * baseScale,
            bottom = rectInCanvasUnits.bottom * baseScale
        )
        val currentScreenHeight = zonePageRect.height * scale
        val needsAutoZoom = currentScreenHeight < minHeightPx
        val targetScale = if (needsAutoZoom) {
            maxOf(scale, 1.8f).coerceIn(1f, 4f)
        } else {
            scale
        }

        val rawTargetOffset = if (needsAutoZoom) {
            val centerX = (zonePageRect.left + zonePageRect.right) / 2f
            val centerY = (zonePageRect.top + zonePageRect.bottom) / 2f
            Offset(
                x = viewportW / 2f - centerX * targetScale,
                y = viewportH / 2f - centerY * targetScale
            )
        } else {
            val topOnScreen = zonePageRect.top * targetScale + offset.y
            val bottomOnScreen = zonePageRect.bottom * targetScale + offset.y
            val leftOnScreen = zonePageRect.left * targetScale + offset.x
            val rightOnScreen = zonePageRect.right * targetScale + offset.x
            var dx = 0f
            var dy = 0f
            if (bottomOnScreen > viewportH - marginPx) {
                dy = (viewportH - marginPx) - bottomOnScreen
            } else if (topOnScreen < marginPx) {
                dy = marginPx - topOnScreen
            }
            if (rightOnScreen > viewportW - marginPx) {
                dx = (viewportW - marginPx) - rightOnScreen
            } else if (leftOnScreen < marginPx) {
                dx = marginPx - leftOnScreen
            }
            offset + Offset(dx, dy)
        }

        val targetOffset = clampOffset(rawTargetOffset, targetScale, viewportW, viewportH, pageW, pageH)
        animateTransformTo(targetScale, targetOffset)
    }

    private suspend fun animateTransformTo(targetScale: Float, targetOffset: Offset) {
        if (targetScale == scale && targetOffset == offset) return
        val startScale = scale
        val startOffset = offset
        animate(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = tween(durationMillis = PAGE_ANIMATION_MS)
        ) { fraction, _ ->
            scale = startScale + (targetScale - startScale) * fraction
            offset = Offset(
                x = startOffset.x + (targetOffset.x - startOffset.x) * fraction,
                y = startOffset.y + (targetOffset.y - startOffset.y) * fraction
            )
        }
    }

    private fun clampOffset(
        raw: Offset,
        currentScale: Float,
        viewportW: Float,
        viewportH: Float,
        pageW: Float,
        pageH: Float
    ): Offset {
        val minX = (viewportW - pageW * currentScale).coerceAtMost(0f)
        val minY = (viewportH - pageH * currentScale).coerceAtMost(0f)
        return Offset(
            x = raw.x.coerceIn(minX, 0f),
            y = raw.y.coerceIn(minY, 0f)
        )
    }

    companion object {
        val Saver: Saver<PageTransformState, Any> = listSaver(
            save = { listOf(it.scale, it.offset.x, it.offset.y) },
            restore = { saved ->
                PageTransformState(
                    initialScale = saved[0],
                    initialOffset = Offset(saved[1], saved[2])
                )
            }
        )
    }
}

@Composable
fun ZoomablePage(
    canvasWidth: Float,
    canvasHeight: Float,
    backgroundUrl: String,
    modifier: Modifier = Modifier,
    thumbnailUrl: String? = null,
    transformState: PageTransformState = rememberSaveable(saver = PageTransformState.Saver) {
        PageTransformState()
    },
    onTapEmptyArea: () -> Unit = {},
    content: @Composable BoxScope.(baseScale: Float, viewportW: Float, viewportH: Float) -> Unit
) {
    val density = LocalDensity.current
    var viewportW by remember { mutableFloatStateOf(0f) }
    var viewportH by remember { mutableFloatStateOf(0f) }

    val safeCanvasW = canvasWidth.coerceAtLeast(1f)
    val safeCanvasH = canvasHeight.coerceAtLeast(1f)
    val baseScale = if (viewportW > 0f) viewportW / safeCanvasW else 1f
    val pageW = viewportW.coerceAtLeast(1f)
    val pageH = (safeCanvasH * baseScale).coerceAtLeast(1f)

    LaunchedEffect(viewportW, viewportH, pageH) {
        if (viewportW > 0f && viewportH > 0f) {
            transformState.reclamp(viewportW, viewportH, pageW, pageH)
        }
    }

    val pageWidthDp = with(density) { pageW.toDp() }
    val pageHeightDp = with(density) { pageH.toDp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clipToBounds()
            .onSizeChanged { size ->
                viewportW = size.width.toFloat()
                viewportH = size.height.toFloat()
            }
            .multiTouchZoomModifier(transformState, viewportW, viewportH, pageW, pageH)
            .singleFingerPanModifier(transformState, viewportW, viewportH, pageW, pageH)
            .doubleTapZoomModifier(
                state = transformState,
                viewportW = viewportW,
                viewportH = viewportH,
                pageW = pageW,
                pageH = pageH,
                onTapEmptyArea = onTapEmptyArea
            )
    ) {
        if (viewportW > 0f) {
            Box(
                modifier = Modifier
                    .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                    .requiredSize(width = pageWidthDp, height = pageHeightDp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = transformState.scale
                        scaleY = transformState.scale
                        translationX = transformState.offset.x
                        translationY = transformState.offset.y
                    }
            ) {
                PageBackgroundImage(
                    backgroundUrl = backgroundUrl,
                    thumbnailUrl = thumbnailUrl,
                    viewportWidthPx = viewportW
                )
                content(baseScale, viewportW, viewportH)
            }
        }
    }
}

@Composable
private fun PageBackgroundImage(
    backgroundUrl: String,
    thumbnailUrl: String?,
    viewportWidthPx: Float
) {
    val context = LocalContext.current
    var retryToken by remember { mutableIntStateOf(0) }
    var imageState by remember(backgroundUrl, retryToken) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val maxDecodeWidth = (viewportWidthPx * 2.5f).roundToInt().coerceAtLeast(1)
    val fullRequest = remember(backgroundUrl, maxDecodeWidth, retryToken) {
        ImageRequest.Builder(context)
            .data(backgroundUrl)
            .size(Dimension(maxDecodeWidth), Dimension.Undefined)
            .build()
    }
    val fullLoaded = imageState is AsyncImagePainter.State.Success
    val fullAlpha by animateFloatAsState(
        targetValue = if (fullLoaded) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "bgCrossfade"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center
    ) {
        if (!thumbnailUrl.isNullOrBlank() && fullAlpha < 1f) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (backgroundUrl.isNotBlank()) {
            AsyncImage(
                model = fullRequest,
                contentDescription = stringResource(R.string.cd_template_preview),
                contentScale = ContentScale.FillWidth,
                onState = { imageState = it },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = fullAlpha }
            )
        }

        when {
            imageState is AsyncImagePainter.State.Loading && thumbnailUrl.isNullOrBlank() -> {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }

            backgroundUrl.isBlank() || imageState is AsyncImagePainter.State.Error -> {
                ErrorState(
                    message = stringResource(R.string.editor_bg_error),
                    onRetry = { retryToken++ }
                )
            }
        }
    }
}

@Composable
private fun Modifier.multiTouchZoomModifier(
    state: PageTransformState,
    viewportW: Float,
    viewportH: Float,
    pageW: Float,
    pageH: Float
): Modifier {
    val curViewportW by rememberUpdatedState(viewportW)
    val curViewportH by rememberUpdatedState(viewportH)
    val curPageW by rememberUpdatedState(pageW)
    val curPageH by rememberUpdatedState(pageH)
    return pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressedCount = event.changes.count { it.pressed }
                if (pressedCount >= 2) {
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (centroid != Offset.Unspecified) {
                        val newScale = (state.scale * zoom).coerceIn(1f, 4f)
                        val factor = newScale / state.scale
                        val newOffset = (state.offset - centroid) * factor + centroid + pan
                        state.updateTransform(
                            newScale,
                            newOffset,
                            curViewportW,
                            curViewportH,
                            curPageW,
                            curPageH
                        )
                    }
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
private fun Modifier.singleFingerPanModifier(
    state: PageTransformState,
    viewportW: Float,
    viewportH: Float,
    pageW: Float,
    pageH: Float
): Modifier {
    val curViewportW by rememberUpdatedState(viewportW)
    val curViewportH by rememberUpdatedState(viewportH)
    val curPageW by rememberUpdatedState(pageW)
    val curPageH by rememberUpdatedState(pageH)
    return pointerInput(state) {
        detectDragGestures { change, dragAmount ->
            change.consume()
            val delta = if (state.scale <= 1f) Offset(0f, dragAmount.y) else dragAmount
            state.updateTransform(
                state.scale,
                state.offset + delta,
                curViewportW,
                curViewportH,
                curPageW,
                curPageH
            )
        }
    }
}

@Composable
private fun Modifier.doubleTapZoomModifier(
    state: PageTransformState,
    viewportW: Float,
    viewportH: Float,
    pageW: Float,
    pageH: Float,
    onTapEmptyArea: () -> Unit
): Modifier {
    val scope = rememberCoroutineScope()
    val curViewportW by rememberUpdatedState(viewportW)
    val curViewportH by rememberUpdatedState(viewportH)
    val curPageW by rememberUpdatedState(pageW)
    val curPageH by rememberUpdatedState(pageH)
    val curOnTapEmptyArea by rememberUpdatedState(onTapEmptyArea)
    return pointerInput(state) {
        detectTapGestures(
            onTap = { curOnTapEmptyArea() },
            onDoubleTap = { tapOffset ->
                scope.launch {
                    state.animateDoubleTap(
                        tapOffset,
                        curViewportW,
                        curViewportH,
                        curPageW,
                        curPageH
                    )
                }
            }
        )
    }
}
