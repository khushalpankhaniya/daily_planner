package com.example.dailyplanner.core.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val Primary = Color(0xFF5B7B5A)
val OnPrimary = Color(0xFFFFFFFF)
val PrimaryContainer = Color(0xFFE4ECE3)
val Background = Color(0xFFFAF8F4)
val Surface = Color(0xFFFFFFFF)
val OnBackground = Color(0xFF222222)
val OnSurface = Color(0xFF222222)
val OnSurfaceVariant = Color(0xFF6B6B6B)
val Outline = Color(0xFFE6E2DA)
val Tertiary = Color(0xFFC9A66B)
val Error = Color(0xFFB3261E)
val Success = Color(0xFF3E8E5A)

@Immutable
data class PlannerExtendedColors(
    val success: Color = Success
)

val LocalExtendedColors = staticCompositionLocalOf { PlannerExtendedColors() }
