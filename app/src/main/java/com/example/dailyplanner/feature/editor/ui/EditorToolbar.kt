/**
 * Keeps keyboard navigation, undo/redo, and formatting accessible without blocking the planner canvas.
 * Renders a compact primary row above the IME and an expandable horizontally scrolling formatting row via "Aa".
 */
package com.example.dailyplanner.feature.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.editor.domain.EditorFonts
import com.example.dailyplanner.feature.editor.domain.EffectiveTextStyle
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.parseHexColor

private val INK_PALETTE_HEX = listOf(
    "#222222",
    "#5B7B5A",
    "#C9A66B",
    "#B3261E",
    "#3E8E5A",
    "#3A5A78",
    "#6B4C7A",
    "#6B6B6B"
)

/**
 * Lets the user step across fields, undo/redo, and toggle the formatting drawer cleanly above the keyboard.
 * Keeps Row 1 fixed to navigation + "Aa" + dismiss, and expands Row 2 when "Aa" is toggled open.
 */
@Composable
fun EditorToolbar(
    effectiveStyle: EffectiveTextStyle?,
    allowedActions: List<String>,
    hasPrevious: Boolean,
    hasNext: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onPreviousZone: () -> Unit,
    onNextZone: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onUpdateStyle: ((TextStyleSpec) -> TextStyleSpec) -> Unit,
    onDismissKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showFormattingRow by remember { mutableStateOf(false) }
    var showFontMenu by remember { mutableStateOf(false) }
    var showColorMenu by remember { mutableStateOf(false) }
    val actionSet = remember(allowedActions) { allowedActions.map { it.lowercase() }.toSet() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .padding(horizontal = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                IconButton(onClick = onPreviousZone, enabled = hasPrevious) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = null,
                        tint = if (hasPrevious) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }

                IconButton(onClick = onNextZone, enabled = hasNext) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = if (hasNext) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }

                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = null,
                        tint = if (canUndo) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }

                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Redo,
                        contentDescription = null,
                        tint = if (canRedo) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }

                if (effectiveStyle != null && actionSet.isNotEmpty()) {
                    val aaBg = if (showFormattingRow) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    }
                    val aaTint = if (showFormattingRow) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(aaBg)
                            .clickable { showFormattingRow = !showFormattingRow }
                            .padding(horizontal = Spacing.sm),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Aa",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = aaTint
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(onClick = onDismissKeyboard) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardHide,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = showFormattingRow && effectiveStyle != null && actionSet.isNotEmpty()) {
                if (effectiveStyle != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            if ("font" in actionSet) {
                                Box {
                                    TextButton(onClick = { showFontMenu = true }) {
                                        Text(
                                            text = effectiveStyle.fontName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showFontMenu,
                                        onDismissRequest = { showFontMenu = false }
                                    ) {
                                        EditorFonts.options.forEach { fontOption ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(fontOption, style = MaterialTheme.typography.bodyMedium)
                                                },
                                                onClick = {
                                                    showFontMenu = false
                                                    onUpdateStyle { it.copy(font = fontOption) }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            if ("size" in actionSet) {
                                val currentSize = effectiveStyle.size
                                TextButton(
                                    onClick = {
                                        val nextSize = (currentSize - 1f).coerceIn(8f, 40f)
                                        onUpdateStyle { it.copy(size = nextSize) }
                                    },
                                    enabled = currentSize > 8f
                                ) {
                                    Text("A-", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(
                                    onClick = {
                                        val nextSize = (currentSize + 1f).coerceIn(8f, 40f)
                                        onUpdateStyle { it.copy(size = nextSize) }
                                    },
                                    enabled = currentSize < 40f
                                ) {
                                    Text("A+", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            if ("color" in actionSet) {
                                val currentInk = effectiveStyle.resolvedColor(MaterialTheme.colorScheme.onSurface)
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(currentInk)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                            .clickable { showColorMenu = true }
                                    )
                                    DropdownMenu(
                                        expanded = showColorMenu,
                                        onDismissRequest = { showColorMenu = false }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                horizontal = Spacing.sm,
                                                vertical = Spacing.xs
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                                        ) {
                                            INK_PALETTE_HEX.forEach { hex ->
                                                val swatch = parseHexColor(hex, Color.Black)
                                                val selected = effectiveStyle.colorHex.equals(hex, ignoreCase = true)
                                                Box(
                                                    modifier = Modifier
                                                        .size(26.dp)
                                                        .clip(CircleShape)
                                                        .background(swatch)
                                                        .border(
                                                            width = if (selected) 2.dp else 1.dp,
                                                            color = if (selected) {
                                                                MaterialTheme.colorScheme.primary
                                                            } else {
                                                                MaterialTheme.colorScheme.outline
                                                            },
                                                            shape = CircleShape
                                                        )
                                                        .clickable {
                                                            showColorMenu = false
                                                            onUpdateStyle { it.copy(color = hex) }
                                                        }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if ("bold" in actionSet) {
                                ToolbarToggleIcon(
                                    selected = effectiveStyle.bold,
                                    icon = Icons.Outlined.FormatBold,
                                    onClick = {
                                        val next = !effectiveStyle.bold
                                        onUpdateStyle { it.copy(bold = next) }
                                    }
                                )
                            }

                            if ("italic" in actionSet) {
                                ToolbarToggleIcon(
                                    selected = effectiveStyle.italic,
                                    icon = Icons.Outlined.FormatItalic,
                                    onClick = {
                                        val next = !effectiveStyle.italic
                                        onUpdateStyle { it.copy(italic = next) }
                                    }
                                )
                            }

                            if ("align" in actionSet) {
                                val alignIcon = when (effectiveStyle.align.lowercase()) {
                                    "center" -> Icons.Outlined.FormatAlignCenter
                                    "end", "right" -> Icons.AutoMirrored.Outlined.FormatAlignRight
                                    else -> Icons.AutoMirrored.Outlined.FormatAlignLeft
                                }
                                IconButton(
                                    onClick = {
                                        val nextAlign = when (effectiveStyle.align.lowercase()) {
                                            "start", "left" -> "center"
                                            "center" -> "end"
                                            else -> "start"
                                        }
                                        onUpdateStyle { it.copy(align = nextAlign) }
                                    }
                                ) {
                                    Icon(
                                        imageVector = alignIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            if ("bullets" in actionSet) {
                                ToolbarToggleIcon(
                                    selected = effectiveStyle.bullets,
                                    icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                    onClick = {
                                        val next = !effectiveStyle.bullets
                                        onUpdateStyle {
                                            it.copy(
                                                bullets = next,
                                                numbered = if (next) false else it.numbered
                                            )
                                        }
                                    }
                                )
                            }

                            if ("numbered" in actionSet) {
                                ToolbarToggleIcon(
                                    selected = effectiveStyle.numbered,
                                    icon = Icons.Outlined.FormatListNumbered,
                                    onClick = {
                                        val next = !effectiveStyle.numbered
                                        onUpdateStyle {
                                            it.copy(
                                                numbered = next,
                                                bullets = if (next) false else it.bullets
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarToggleIcon(
    selected: Boolean,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val iconTint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
    }
}
