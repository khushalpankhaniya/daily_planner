/**
 * Single borderless text input used across all typed zones so typing feels like writing on paper.
 * Uses Compose TextFieldState per zone key with debounced persistence, TextMeasurer shrink-to-fit, and baseline padding.
 */
package com.example.dailyplanner.feature.editor.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.feature.editor.domain.EffectiveTextStyle
import com.example.dailyplanner.feature.editor.domain.InputSpec
import com.example.dailyplanner.feature.editor.domain.LinesSpec
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/**
 * Keeps oversized user text inside its zone boundaries without clipping words.
 * Steps font size down by 0.5 canvas units until [fits] succeeds or hits 60% floor.
 */
fun computeShrinkToFitSize(
    baseSize: Float,
    minFactor: Float = 0.6f,
    step: Float = 0.5f,
    fits: (candidateSize: Float) -> Boolean
): Float {
    val minSize = (baseSize * minFactor).coerceAtLeast(6f)
    var candidate = baseSize
    while (candidate > minSize) {
        if (fits(candidate)) return candidate
        candidate = (candidate - step).coerceAtLeast(minSize)
    }
    return minSize
}

/**
 * Computes touch-box dimensions in dp without expanding horizontally beyond the parent container width.
 * Why: narrow table cells must never overlap sibling cells with a hardcoded 48dp minimum width.
 */
internal fun resolveZoneTouchDimensionsDp(
    widthDp: Float,
    heightDp: Float,
    expandTouchHeight: Boolean
): Pair<Float, Float> {
    val constrainedWidth = widthDp.coerceAtLeast(1f)
    val touchHeight = if (expandTouchHeight) maxOf(heightDp, 48f) else heightDp.coerceAtLeast(1f)
    return constrainedWidth to touchHeight
}

/**
 * Determines whether a zone placeholder should render visually without writing it into user content.
 * Why: placeholders remain visible when empty (both unfocused and focused) and disappear once text exists.
 */
internal fun shouldShowZonePlaceholder(text: String, placeholder: String): Boolean {
    return text.isEmpty() && placeholder.isNotEmpty()
}

private class ListContinuationTransformation(
    private val bullets: Boolean,
    private val numbered: Boolean
) : InputTransformation {
    @OptIn(ExperimentalFoundationApi::class)
    override fun TextFieldBuffer.transformInput() {
        if (!bullets && !numbered) return
        if (changes.changeCount != 1) return
        val range = changes.getRange(0)
        if (range.length != 1) return
        val insertedChar = asCharSequence().getOrNull(range.start) ?: return
        if (insertedChar != '\n') return

        val beforeNewline = asCharSequence().subSequence(0, range.start).toString()
        val lineStart = beforeNewline.lastIndexOf('\n').let { if (it == -1) 0 else it + 1 }
        val currentLine = beforeNewline.substring(lineStart)

        if (bullets) {
            if (currentLine.trim() == "•") {
                replace(lineStart, range.end, "")
                selection = TextRange(lineStart)
            } else {
                replace(range.end, range.end, "• ")
                selection = TextRange(range.end + 2)
            }
            return
        }

        if (numbered) {
            val match = NUMBERED_LINE_REGEX.matchEntire(currentLine)
            if (match != null) {
                val num = match.groupValues[1].toIntOrNull() ?: 1
                val body = match.groupValues[2]
                if (body.isBlank()) {
                    replace(lineStart, range.end, "")
                    selection = TextRange(lineStart)
                } else {
                    val nextPrefix = "${num + 1}. "
                    replace(range.end, range.end, nextPrefix)
                    selection = TextRange(range.end + nextPrefix.length)
                }
            }
        }
    }

    private companion object {
        val NUMBERED_LINE_REGEX = Regex("""^\s*(\d+)\.\s*(.*)$""")
    }
}

@Composable
fun ZoneTextField(
    zoneKey: String,
    initialText: String,
    externalText: String,
    restoreRevision: Long,
    placeholder: String,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    baseScale: Float,
    style: EffectiveTextStyle,
    editable: Boolean,
    onTextChanged: (String) -> Unit,
    onFocusZone: (zoneKey: String, rectCanvas: Rect) -> Unit,
    onBlurZone: (zoneKey: String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    maxLines: Int? = null,
    linesSpec: LinesSpec? = null,
    legacyLineHeight: Float? = null,
    lined: Boolean = false,
    inputSpec: InputSpec? = null,
    legacyMaxLength: Int? = null,
    overflowMode: String? = null,
    strikethrough: Boolean = false,
    expandTouchHeight: Boolean = true,
    focusRequester: FocusRequester = remember(zoneKey) { FocusRequester() },
    previousFocusRequester: FocusRequester? = null,
    nextFocusRequester: FocusRequester? = null,
    onRegisterFlush: ((zoneKey: String, flush: () -> Unit) -> Unit)? = null,
    onUnregisterFlush: ((zoneKey: String) -> Unit)? = null,
    onNextAction: (() -> Unit)? = null,
    onBackspaceEmpty: (() -> Unit)? = null
) {
    key(zoneKey) {
        val density = LocalDensity.current
        val keyboardController = LocalSoftwareKeyboardController.current
        val textMeasurer = rememberTextMeasurer()

        val state = rememberTextFieldState(initialText = initialText)
        val latestOnTextChanged by rememberUpdatedState(onTextChanged)
        val latestOnFocusZone by rememberUpdatedState(onFocusZone)
        val latestOnBlurZone by rememberUpdatedState(onBlurZone)

        val lastCommittedRef = remember(zoneKey) {
            object {
                var value: String = initialText
            }
        }

        // Keep in-memory draft synchronized without triggering persistence or cursor reset.
        LaunchedEffect(zoneKey, state) {
            snapshotFlow { state.text.toString() }
                .distinctUntilChanged()
                .collect { currentText ->
                    if (currentText != lastCommittedRef.value) {
                        lastCommittedRef.value = currentText
                        latestOnTextChanged(currentText)
                    }
                }
        }

        // Apply explicit undo/redo or external non-typing updates only when restoreRevision increments.
        LaunchedEffect(restoreRevision) {
            if (restoreRevision > 0L) {
                val current = state.text.toString()
                if (current != externalText) {
                    lastCommittedRef.value = externalText
                    state.setTextAndPlaceCursorAtEnd(externalText)
                }
            }
        }

        val flushNow = remember(zoneKey, state) {
            {
                val current = state.text.toString()
                if (current != lastCommittedRef.value) {
                    lastCommittedRef.value = current
                    latestOnTextChanged(current)
                }
            }
        }

        DisposableEffect(zoneKey) {
            onRegisterFlush?.invoke(zoneKey, flushNow)
            onDispose {
                flushNow()
                onUnregisterFlush?.invoke(zoneKey)
            }
        }

        val widthPx = (w * baseScale).coerceAtLeast(1f)
        val heightPx = (h * baseScale).coerceAtLeast(1f)
        val widthDp = with(density) { widthPx.toDp() }
        val heightDp = with(density) { heightPx.toDp() }
        val padPx = (style.padding * baseScale).coerceAtLeast(0f)
        val padDp = with(density) { padPx.toDp() }

        val availableWidthPx = (widthPx - padPx * 2f).roundToInt().coerceAtLeast(1)
        val availableHeightPx = (heightPx - padPx * 2f).roundToInt().coerceAtLeast(1)

        val textColor = style.resolvedColor(MaterialTheme.colorScheme.onSurface)
        val placeholderColor = textColor.copy(alpha = 0.35f)
        val fontFamily = remember(style.fontName) { style.resolvedFontFamily() }

        val effectiveMaxLines = when {
            singleLine -> 1
            inputSpec?.maxLines != null -> inputSpec.maxLines.coerceAtLeast(1)
            maxLines != null -> maxLines.coerceAtLeast(1)
            linesSpec?.count != null -> linesSpec.count.coerceAtLeast(1)
            else -> Int.MAX_VALUE
        }

        val lineLimits = if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            TextFieldLineLimits.MultiLine(
                minHeightInLines = 1,
                maxHeightInLines = effectiveMaxLines
            )
        }

        val effectiveOverflow = overflowMode?.lowercase() ?: "shrink"
        val pitchCanvas = linesSpec?.pitch ?: legacyLineHeight
        val useLinedMetrics = linesSpec != null || (lined && pitchCanvas != null)
        val currentTextSnapshot = state.text.toString()

        val fittedCanvasSize = remember(
            currentTextSnapshot,
            style.size,
            style.fontName,
            style.bold,
            style.italic,
            availableWidthPx,
            availableHeightPx,
            effectiveMaxLines,
            effectiveOverflow,
            useLinedMetrics,
            pitchCanvas,
            baseScale
        ) {
            if (effectiveOverflow != "shrink" || currentTextSnapshot.isEmpty()) {
                style.size
            } else {
                computeShrinkToFitSize(baseSize = style.size) { candidateCanvasSize ->
                    val candidateSp = with(density) { (candidateCanvasSize * baseScale).toSp() }
                    val candidateLineHeightSp = with(density) {
                        val lh = if (useLinedMetrics) {
                            pitchCanvas ?: (candidateCanvasSize * 1.4f)
                        } else {
                            candidateCanvasSize * 1.4f
                        }
                        (lh * baseScale).toSp()
                    }
                    val result = textMeasurer.measure(
                        text = currentTextSnapshot,
                        style = TextStyle(
                            fontFamily = fontFamily,
                            fontSize = candidateSp,
                            fontWeight = style.fontWeight,
                            fontStyle = style.fontStyle,
                            lineHeight = candidateLineHeightSp,
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        maxLines = effectiveMaxLines,
                        softWrap = !singleLine,
                        constraints = Constraints(maxWidth = availableWidthPx)
                    )
                    !result.hasVisualOverflow && result.size.height <= availableHeightPx
                }
            }
        }

        val fontSizeSp = with(density) { (fittedCanvasSize * baseScale).toSp() }
        val resolvedPitchCanvas = if (useLinedMetrics) {
            pitchCanvas ?: (fittedCanvasSize * 1.4f)
        } else {
            fittedCanvasSize * 1.4f
        }
        val lineHeightSp = with(density) { (resolvedPitchCanvas * baseScale).toSp() }

        val textStyle = TextStyle(
            fontFamily = fontFamily,
            fontSize = fontSizeSp,
            fontWeight = style.fontWeight,
            fontStyle = style.fontStyle,
            color = textColor,
            textAlign = style.textAlign,
            lineHeight = lineHeightSp,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Bottom,
                trim = LineHeightStyle.Trim.None
            ),
            textDecoration = if (strikethrough) TextDecoration.LineThrough else TextDecoration.None,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )

        val baselineTopPadDp = remember(
            linesSpec?.firstBaseline,
            y,
            baseScale,
            fontSizeSp,
            lineHeightSp,
            style.fontName,
            style.bold,
            style.italic
        ) {
            val firstBaseline = linesSpec?.firstBaseline ?: return@remember 0.dp
            val measured = textMeasurer.measure("Ag", style = textStyle)
            val firstLineBaselinePx = if (measured.lineCount > 0) measured.getLineBaseline(0) else 0f
            val desiredBaselinePx = (firstBaseline - y) * baseScale
            val offsetPx = (desiredBaselinePx - firstLineBaselinePx - padPx).coerceAtLeast(0f)
            with(density) { offsetPx.toDp() }
        }

        val contentAlignment = when {
            useLinedMetrics -> when (style.textAlign) {
                TextAlign.Center -> Alignment.TopCenter
                TextAlign.End -> Alignment.TopEnd
                else -> Alignment.TopStart
            }
            style.valign.equals("center", ignoreCase = true) ||
                style.valign.equals("middle", ignoreCase = true) ||
                singleLine -> when (style.textAlign) {
                TextAlign.Center -> Alignment.Center
                TextAlign.End -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            else -> when (style.textAlign) {
                TextAlign.Center -> Alignment.TopCenter
                TextAlign.End -> Alignment.TopEnd
                else -> Alignment.TopStart
            }
        }

        val zoneRectCanvas = remember(x, y, w, h) {
            Rect(left = x, top = y, right = x + w, bottom = y + h)
        }

        val (touchWidthVal, touchHeightVal) = resolveZoneTouchDimensionsDp(
            widthDp = widthDp.value,
            heightDp = heightDp.value,
            expandTouchHeight = expandTouchHeight
        )
        val minTouchWidth = touchWidthVal.dp
        val minTouchHeight = touchHeightVal.dp

        Box(
            modifier = modifier
                .fillMaxSize()
                .let { if (!expandTouchHeight) it.clipToBounds() else it }
        ) {
            val innerScrollModifier = if (effectiveOverflow == "scroll" && !singleLine) {
                Modifier.verticalScroll(rememberScrollState())
            } else {
                Modifier
            }

            if (editable) {
                val maxLen = inputSpec?.maxLength ?: legacyMaxLength
                val maxLengthTransform = remember(maxLen) {
                    if (maxLen != null && maxLen > 0) InputTransformation.maxLength(maxLen) else null
                }
                val listTransform = remember(singleLine, style.bullets, style.numbered) {
                    if (!singleLine && (style.bullets || style.numbered)) {
                        ListContinuationTransformation(bullets = style.bullets, numbered = style.numbered)
                    } else {
                        null
                    }
                }
                val combinedTransformation = remember(maxLengthTransform, listTransform) {
                    when {
                        maxLengthTransform != null && listTransform != null ->
                            maxLengthTransform.then(listTransform)
                        maxLengthTransform != null -> maxLengthTransform
                        else -> listTransform
                    }
                }

                val resolvedImeAction = when (inputSpec?.ime?.lowercase()) {
                    "done" -> ImeAction.Done
                    "next" -> ImeAction.Next
                    "default" -> ImeAction.Default
                    else -> if (singleLine) {
                        if (nextFocusRequester != null) ImeAction.Next else ImeAction.Done
                    } else {
                        ImeAction.Default
                    }
                }

                val keyboardOptions = remember(inputSpec, resolvedImeAction) {
                    KeyboardOptions(
                        capitalization = when (inputSpec?.capitalize?.lowercase()) {
                            "words" -> KeyboardCapitalization.Words
                            "characters" -> KeyboardCapitalization.Characters
                            "none" -> KeyboardCapitalization.None
                            else -> KeyboardCapitalization.Sentences
                        },
                        keyboardType = when (inputSpec?.keyboard?.lowercase()) {
                            "number" -> KeyboardType.Number
                            "email" -> KeyboardType.Email
                            "phone" -> KeyboardType.Phone
                            else -> KeyboardType.Text
                        },
                        imeAction = resolvedImeAction
                    )
                }

                var isFocused by remember(zoneKey) { mutableStateOf(false) }
                val touchInteractionSource = remember(zoneKey) { MutableInteractionSource() }
                val focusOutlineShape = remember { RoundedCornerShape(4.dp) }
                val focusModifier = if (isFocused) {
                    Modifier
                        .background(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                            shape = focusOutlineShape
                        )
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                            shape = focusOutlineShape
                        )
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .requiredSize(width = minTouchWidth, height = minTouchHeight)
                        .clickable(
                            interactionSource = touchInteractionSource,
                            indication = null
                        ) {
                            focusRequester.requestFocus()
                            keyboardController?.show()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .requiredSize(width = widthDp, height = heightDp)
                            .then(focusModifier)
                            .clipToBounds()
                            .padding(horizontal = padDp)
                            .padding(top = padDp + baselineTopPadDp, bottom = padDp)
                            .then(innerScrollModifier),
                        contentAlignment = contentAlignment
                    ) {
                        BasicTextField(
                            state = state,
                            enabled = true,
                            readOnly = false,
                            textStyle = textStyle,
                            lineLimits = lineLimits,
                            inputTransformation = combinedTransformation,
                            keyboardOptions = keyboardOptions,
                            onKeyboardAction = KeyboardActionHandler { performDefaultAction ->
                                if (onNextAction != null) {
                                    flushNow()
                                    onNextAction()
                                } else if (resolvedImeAction == ImeAction.Next && nextFocusRequester != null) {
                                    flushNow()
                                    nextFocusRequester.requestFocus()
                                } else if (resolvedImeAction == ImeAction.Done) {
                                    flushNow()
                                    keyboardController?.hide()
                                    latestOnBlurZone(zoneKey)
                                } else {
                                    performDefaultAction()
                                }
                            },
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorator = TextFieldDecorator { innerTextField ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = contentAlignment
                                ) {
                                    if (shouldShowZonePlaceholder(state.text.toString(), placeholder)) {
                                        Text(
                                            text = placeholder,
                                            style = textStyle.copy(color = placeholderColor),
                                            maxLines = effectiveMaxLines,
                                            overflow = if (effectiveOverflow == "clip") TextOverflow.Clip else TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .focusRequester(focusRequester)
                                .focusProperties {
                                    nextFocusRequester?.let { next = it }
                                    previousFocusRequester?.let { previous = it }
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown &&
                                        event.key == Key.Backspace &&
                                        state.text.isEmpty() &&
                                        onBackspaceEmpty != null
                                    ) {
                                        onBackspaceEmpty()
                                        true
                                    } else {
                                        false
                                    }
                                }
                                .onFocusChanged { focusState ->
                                    if (focusState.isFocused) {
                                        isFocused = true
                                        latestOnFocusZone(zoneKey, zoneRectCanvas)
                                    } else if (isFocused) {
                                        isFocused = false
                                        flushNow()
                                        latestOnBlurZone(zoneKey)
                                    }
                                }
                        )
                    }
                }
            } else {
                val readOnlyText = externalText.ifEmpty { initialText }
                val showReadOnlyPlaceholder = shouldShowZonePlaceholder(readOnlyText, placeholder)
                if (readOnlyText.isNotEmpty() || showReadOnlyPlaceholder) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .padding(horizontal = padDp)
                            .padding(top = padDp + baselineTopPadDp, bottom = padDp),
                        contentAlignment = contentAlignment
                    ) {
                        Text(
                            text = if (readOnlyText.isNotEmpty()) readOnlyText else placeholder,
                            style = if (readOnlyText.isNotEmpty()) textStyle else textStyle.copy(color = placeholderColor),
                            maxLines = effectiveMaxLines,
                            overflow = if (effectiveOverflow == "clip") TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}
