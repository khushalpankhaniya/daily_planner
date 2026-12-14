/**
 * Renders generic template `area` zones (shapes, fills, borders, media/text content, or child elements).
 * Preserves the printed template artwork when optional fill/border properties are absent and scales cleanly with zoom.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.example.dailyplanner.R
import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.PlannerElement
import com.example.dailyplanner.feature.editor.domain.parseHexColor
import com.example.dailyplanner.feature.editor.domain.withPosition
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ElementRegistry
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Normalizes a child element's position into area-local coordinates `[0..area.w, 0..area.h]`.
 * Why: template authors may author child coordinates relative to either the page canvas or parent area.
 */
internal fun resolveChildInArea(area: AreaElement, child: PlannerElement): PlannerElement {
    val isCanvasAbsolute = child.x >= area.x &&
        child.y >= area.y &&
        (child.x + child.w) <= (area.x + area.w + 1f) &&
        (child.y + child.h) <= (area.y + area.h + 1f)
    return if (isCanvasAbsolute) {
        child.withPosition(
            x = (child.x - area.x).coerceAtLeast(0f),
            y = (child.y - area.y).coerceAtLeast(0f),
            w = child.w.coerceAtMost(area.w),
            h = child.h.coerceAtMost(area.h)
        )
    } else {
        child.withPosition(
            x = child.x.coerceIn(0f, area.w),
            y = child.y.coerceIn(0f, area.h),
            w = child.w.coerceAtMost(area.w),
            h = child.h.coerceAtMost(area.h)
        )
    }
}

/**
 * Generic renderer for template `"area"` elements supporting shaped containers, child zones, media, and inline text.
 * Why: renders Vision Board and future template regions purely from JSON metadata with no template hardcoding.
 * How: clips to JSON shape, applies optional fill/border, renders children or leaf media/text inputs inside bounds.
 */
@Composable
fun AreaElementView(
    element: AreaElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    onClearTextFocus: () -> Unit,
    onToggleChecklistItem: (elementId: String, rowIdx: Int, done: Boolean) -> Unit,
    onToggleHabitCell: (elementId: String, rowIdx: Int, colIdx: Int) -> Unit,
    onElementChange: (String, PlannerElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember(element.id) { MutableInteractionSource() }
    val errorMsg = stringResource(R.string.editor_image_too_large_or_invalid)

    val clipShape: Shape = remember(element.shape, element.circle, element.effectiveCornerRadius, baseScale, density) {
        val cornerPx = (element.effectiveCornerRadius ?: 0f).coerceAtLeast(0f) * baseScale
        when {
            element.shape.equals("circle", ignoreCase = true) -> CircleShape
            element.shape.equals("circle_quadrant", ignoreCase = true) && element.circle != null ->
                circleQuadrantShape(element.x, element.y, element.circle, baseScale)
            cornerPx > 0f -> RoundedCornerShape(with(density) { cornerPx.toDp() })
            element.shape.equals("rounded", ignoreCase = true) -> {
                RoundedCornerShape(with(density) { (12f * baseScale).toDp() })
            }
            else -> RectangleShape
        }
    }

    val fillColor = remember(element.effectiveFillColor) {
        parseHexColor(element.effectiveFillColor, Color.Unspecified)
    }
    val borderColor = remember(element.effectiveBorderColor) {
        parseHexColor(element.effectiveBorderColor, Color.Unspecified)
    }
    val borderWidthDp = remember(element.effectiveBorderWidth, baseScale, density) {
        val raw = element.effectiveBorderWidth ?: 0f
        if (raw > 0f) with(density) { (raw * baseScale).toDp() } else 0.dp
    }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                importAndCompressImage(context, uri)
            }
            if (savedPath != null) {
                onElementChange(element.id, element.copy(value = savedPath))
            } else {
                Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val children = remember(element.children, element.elements) { element.effectiveChildren }
    val acceptsImage = remember(element.accepts) { element.acceptsMode("image") }
    val acceptsText = remember(element.accepts, acceptsImage) {
        element.acceptsMode("text") || (!acceptsImage && element.accepts.isEmpty())
    }

    var menuExpanded by remember(element.id) { mutableStateOf(false) }
    var textInputActive by remember(element.id, element.text) {
        mutableStateOf(element.text.isNotBlank() || (acceptsText && !acceptsImage))
    }
    var pendingTextFocus by remember(element.id) { mutableStateOf(false) }
    var isAreaTextFocused by remember(element.id) { mutableStateOf(false) }

    val focusRequester = wiring.requesterFor(element.id) ?: remember(element.id) { FocusRequester() }

    LaunchedEffect(textInputActive, pendingTextFocus) {
        if (textInputActive && pendingTextFocus) {
            pendingTextFocus = false
            runCatching { focusRequester.requestFocus() }
        }
    }

    val styledContainerModifier = modifier
        .fillMaxSize()
        .clip(clipShape)
        .let { if (fillColor != Color.Unspecified) it.background(fillColor, clipShape) else it }
        .let {
            if (borderColor != Color.Unspecified && borderWidthDp > 0.dp) {
                it.border(borderWidthDp, borderColor, clipShape)
            } else {
                it
            }
        }
        .let { base ->
            // Attach container-level tap only for leaf areas without children so child taps stay unblocked.
            val needsTapMenu = children.isEmpty() && element.editable && acceptsImage &&
                (!acceptsText || !textInputActive)
            if (needsTapMenu) {
                base.clickable(
                    interactionSource = interactionSource,
                    indication = null
                ) {
                    onClearTextFocus()
                    if (acceptsText) {
                        menuExpanded = true
                    } else {
                        pickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                }
            } else {
                base
            }
        }

    Box(modifier = styledContainerModifier, contentAlignment = Alignment.Center) {
        val rawImageValue = element.value?.takeIf { it.isNotBlank() }
        if (rawImageValue != null) {
            val resolvedModel = remember(rawImageValue) {
                if (rawImageValue.startsWith("/")) {
                    File(rawImageValue).takeIf { it.exists() }
                } else {
                    rawImageValue
                }
            }
            var loadError by remember(rawImageValue) { mutableStateOf(false) }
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

        if (children.isNotEmpty()) {
            // Render child elements at preserved coordinates inside this area container.
            CanvasZoneLayout(
                canvasWidth = element.w,
                canvasHeight = element.h,
                baseScale = baseScale,
                modifier = Modifier.fillMaxSize()
            ) {
                children.forEach { rawChild ->
                    val localChild = resolveChildInArea(element, rawChild)
                    ElementRegistry.Render(
                        element = localChild,
                        canvasWidth = element.w,
                        canvasHeight = element.h,
                        baseScale = baseScale,
                        wiring = wiring,
                        onClearTextFocus = onClearTextFocus,
                        onToggleChecklistItem = onToggleChecklistItem,
                        onToggleHabitCell = onToggleHabitCell,
                        onElementChange = { childId, updated ->
                            // Restore original child coordinates so area-local rendering never shifts persisted child position.
                            val restored = if (childId == rawChild.id) {
                                updated.withPosition(rawChild.x, rawChild.y, rawChild.w, rawChild.h)
                            } else {
                                updated
                            }
                            onElementChange(childId, restored)
                        }
                    )
                }
            }
        } else if (acceptsText && textInputActive) {
            val resolvedStyle = remember(wiring.templateDefaults, element) {
                EditorStyleResolver.resolve(
                    templateDefaults = wiring.templateDefaults,
                    elementStyle = element.style,
                    legacyFont = element.font,
                    legacySize = element.size,
                    legacyColor = element.color,
                    legacyAlign = element.align,
                    legacyValign = element.valign,
                    legacyBullets = element.bullets,
                    legacyNumbered = element.numbered,
                    styleOverride = element.styleOverride
                )
            }
            val singleLine = (element.input?.maxLines ?: element.maxLines) == 1
            val insetPadding = if (element.shape.equals("circle", ignoreCase = true)) 0.14f else 0f
            val horizontalPadPx = element.w * baseScale * insetPadding
            val padDp = with(density) { horizontalPadPx.toDp() }

            ZoneTextField(
                zoneKey = element.id,
                initialText = element.text,
                externalText = element.text,
                restoreRevision = wiring.restoreRevision,
                placeholder = element.placeholder,
                x = element.x,
                y = element.y,
                w = element.w,
                h = element.h,
                baseScale = baseScale,
                style = resolvedStyle,
                editable = element.editable,
                onTextChanged = { updatedText -> wiring.onTextChanged(element.id, null, updatedText) },
                onFocusZone = { key, rectCanvas ->
                    isAreaTextFocused = true
                    wiring.onFocusZone(key, rectCanvas)
                },
                onBlurZone = { key ->
                    isAreaTextFocused = false
                    wiring.onBlurZone(key)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padDp),
                singleLine = singleLine,
                maxLines = element.maxLines,
                inputSpec = element.input,
                overflowMode = element.overflow,
                expandTouchHeight = true,
                focusRequester = focusRequester,
                previousFocusRequester = wiring.previousRequesterFor(element.id),
                nextFocusRequester = wiring.nextRequesterFor(element.id),
                onRegisterFlush = wiring.onRegisterFlush,
                onUnregisterFlush = wiring.onUnregisterFlush
            )

            // Expose a subtle photo action only while focused inside a mixed image+text area.
            if (acceptsImage && isAreaTextFocused) {
                FilledTonalIconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddPhotoAlternate,
                        contentDescription = stringResource(R.string.editor_choose_image),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (acceptsImage) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.editor_choose_image)) },
                    leadingIcon = { Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        pickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                if (acceptsText) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.editor_area_write_text)) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            textInputActive = true
                            pendingTextFocus = true
                        }
                    )
                }
                if (rawImageValue != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.editor_remove_image)) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onElementChange(element.id, element.copy(value = null))
                        }
                    )
                }
            }
        }
    }
}
