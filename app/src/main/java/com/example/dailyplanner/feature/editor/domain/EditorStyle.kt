/**
 * Unifies typography, ink colors, alignment, and font resolution across every editor zone.
 * Cascades styles strictly as app default < template defaults < element style < user styleOverride.
 */
package com.example.dailyplanner.feature.editor.domain

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.style.TextAlign
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PoppinsFontFamily

/**
 * Concrete resolved typography attributes consumed directly by ZoneTextField and printed pickers.
 * Pairs parsed values with Compose FontWeight, FontStyle, Color, and FontFamily helpers.
 */
data class EffectiveTextStyle(
    val fontName: String = "Poppins",
    val size: Float = 14f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val colorHex: String = "#222222",
    val align: String = "start",
    val valign: String = "top",
    val padding: Float = 0f,
    val bullets: Boolean = false,
    val numbered: Boolean = false
) {
    val fontWeight: FontWeight
        get() = if (bold) FontWeight.Bold else FontWeight.Normal

    val fontStyle: FontStyle
        get() = if (italic) FontStyle.Italic else FontStyle.Normal

    val textAlign: TextAlign
        get() = when (align.lowercase()) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }

    fun resolvedColor(fallback: Color): Color = parseHexColor(colorHex, fallback)

    fun resolvedFontFamily(): FontFamily = EditorFonts.resolve(fontName)
}

object EditorFonts {
    private val googleFontProvider = GoogleFont.Provider(
        providerAuthority = "com.google.android.gms.fonts",
        providerPackage = "com.google.android.gms",
        certificates = R.array.com_google_android_gms_fonts_certs
    )

    private fun googleFontFamily(name: String): FontFamily {
        val font = GoogleFont(name)
        return FontFamily(
            Font(googleFont = font, fontProvider = googleFontProvider, weight = FontWeight.Normal),
            Font(googleFont = font, fontProvider = googleFontProvider, weight = FontWeight.Medium),
            Font(googleFont = font, fontProvider = googleFontProvider, weight = FontWeight.Bold),
            Font(
                googleFont = font,
                fontProvider = googleFontProvider,
                weight = FontWeight.Normal,
                style = FontStyle.Italic
            ),
            Font(
                googleFont = font,
                fontProvider = googleFontProvider,
                weight = FontWeight.Bold,
                style = FontStyle.Italic
            )
        )
    }

    val options: List<String> = listOf(
        "Poppins",
        "Lora",
        "Inter",
        "Caveat",
        "Roboto Mono"
    )

    private val registry: Map<String, FontFamily> by lazy {
        mapOf(
            "poppins" to PoppinsFontFamily,
            "lora" to googleFontFamily("Lora"),
            "inter" to googleFontFamily("Inter"),
            "caveat" to googleFontFamily("Caveat"),
            "roboto mono" to googleFontFamily("Roboto Mono")
        )
    }

    fun resolve(name: String?): FontFamily {
        val key = name?.trim()?.lowercase().orEmpty()
        return registry[key] ?: PoppinsFontFamily
    }
}

object EditorStyleResolver {
    fun resolve(
        templateDefaults: TextStyleSpec = TextStyleSpec(),
        elementStyle: TextStyleSpec? = null,
        legacyFont: String? = null,
        legacySize: Float? = null,
        legacyColor: String? = null,
        legacyAlign: String? = null,
        legacyValign: String? = null,
        legacyBullets: Boolean? = null,
        legacyNumbered: Boolean? = null,
        styleOverride: TextStyleSpec? = null,
        appDefaultSize: Float = 14f
    ): EffectiveTextStyle {
        val fontName = styleOverride?.font
            ?: elementStyle?.font
            ?: legacyFont
            ?: templateDefaults.font
            ?: "Poppins"

        val size = (styleOverride?.size
            ?: elementStyle?.size
            ?: legacySize
            ?: templateDefaults.size
            ?: appDefaultSize).coerceIn(6f, 72f)

        val elementBold = elementStyle?.bold ?: elementStyle?.weight?.let {
            it.equals("bold", ignoreCase = true) || it == "700" || it == "600"
        }
        val templateBold = templateDefaults.bold ?: templateDefaults.weight?.let {
            it.equals("bold", ignoreCase = true) || it == "700" || it == "600"
        }
        val bold = styleOverride?.bold ?: elementBold ?: templateBold ?: false

        val italic = styleOverride?.italic
            ?: elementStyle?.italic
            ?: templateDefaults.italic
            ?: false

        val colorHex = styleOverride?.color
            ?: elementStyle?.color
            ?: legacyColor
            ?: templateDefaults.color
            ?: "#222222"

        val align = styleOverride?.align
            ?: elementStyle?.align
            ?: legacyAlign
            ?: templateDefaults.align
            ?: "start"

        val valign = styleOverride?.valign
            ?: elementStyle?.valign
            ?: legacyValign
            ?: templateDefaults.valign
            ?: "top"

        val padding = (styleOverride?.padding
            ?: elementStyle?.padding
            ?: templateDefaults.padding
            ?: 0f).coerceAtLeast(0f)

        val bullets = styleOverride?.bullets
            ?: elementStyle?.bullets
            ?: legacyBullets
            ?: templateDefaults.bullets
            ?: false

        val numbered = styleOverride?.numbered
            ?: elementStyle?.numbered
            ?: legacyNumbered
            ?: templateDefaults.numbered
            ?: false

        return EffectiveTextStyle(
            fontName = fontName,
            size = size,
            bold = bold,
            italic = italic,
            colorHex = colorHex,
            align = align,
            valign = valign,
            padding = padding,
            bullets = bullets,
            numbered = numbered
        )
    }
}

val ALL_FORMAT_ACTIONS: List<String> = listOf(
    "bold",
    "italic",
    "bullets",
    "numbered",
    "color",
    "size",
    "font",
    "align"
)

fun PlannerElement.allowedFormatActions(): List<String> = when (this) {
    is TextElement -> {
        val isSingleLine = (input?.maxLines ?: maxLines) == 1
        val base = format ?: ALL_FORMAT_ACTIONS
        if (isSingleLine) base.filterNot { it == "bullets" || it == "numbered" } else base
    }
    is ChecklistElement -> format ?: listOf("bold", "italic", "color", "size", "font", "align")
    is RowsElement -> format ?: ALL_FORMAT_ACTIONS
    is ScheduleElement -> format ?: listOf("bold", "italic", "color", "size", "font", "align")
    is HabitElement -> format ?: listOf("bold", "italic", "color", "size", "font", "align")
    is TableElement -> format ?: listOf("bold", "italic", "color", "size", "font", "align")
    is AreaElement -> if (effectiveChildren.isEmpty() && (accepts.isEmpty() || acceptsMode("text"))) {
        val isSingleLine = (input?.maxLines ?: maxLines) == 1
        val base = format ?: ALL_FORMAT_ACTIONS
        if (isSingleLine) base.filterNot { it == "bullets" || it == "numbered" } else base
    } else {
        emptyList()
    }
    else -> emptyList()
}

