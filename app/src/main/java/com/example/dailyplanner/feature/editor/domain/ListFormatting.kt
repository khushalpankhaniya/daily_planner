/**
 * Provides idempotent bullet and numbered-list formatting for multi-line text zones and row lists.
 * Ensures toggling list styles on empty or populated fields never duplicates markers or corrupts text.
 */
package com.example.dailyplanner.feature.editor.domain

/**
 * Pure list-formatting helpers shared between [EditorViewModel] style actions and unit tests.
 * Why: toggling bullets or numbering in the toolbar must seed empty fields (`"• "` / `"1. "`) and convert existing lines cleanly.
 * How: strips existing bullet/number prefixes idempotently before applying the requested marker style.
 */
object ListFormatting {
    private val LEADING_MARKER_REGEX = Regex("""^\s*(?:•\s*|\d+\.\s*)""")

    /**
     * Removes any leading bullet or numbered-list markers from a single line without touching body text.
     */
    fun stripLinePrefix(line: String): String {
        var current = line
        while (true) {
            val stripped = current.replaceFirst(LEADING_MARKER_REGEX, "")
            if (stripped == current) break
            current = stripped
        }
        return current
    }

    /**
     * Applies bullet, numbered, or plain formatting to a multi-line text string without duplicating markers.
     */
    fun formatText(text: String, bullets: Boolean, numbered: Boolean): String {
        if (!bullets && !numbered) {
            if (text.isEmpty()) return ""
            return text.split('\n').joinToString("\n") { line -> stripLinePrefix(line) }
        }

        if (bullets) {
            if (text.isEmpty()) return "• "
            return text.split('\n').joinToString("\n") { line ->
                val clean = stripLinePrefix(line)
                "• $clean"
            }
        }

        // Numbered list
        if (text.isEmpty()) return "1. "
        var seq = 1
        return text.split('\n').joinToString("\n") { line ->
            val clean = stripLinePrefix(line)
            "${seq++}. $clean"
        }
    }

    /**
     * Applies bullet, numbered, or plain formatting across a [RowsElement]'s row items.
     * Seeds [focusedRowIndex] when all rows are empty so typing starts immediately with a valid list marker.
     */
    fun formatRows(
        items: List<String>,
        rowCount: Int,
        bullets: Boolean,
        numbered: Boolean,
        focusedRowIndex: Int = 0
    ): List<String> {
        val targetSize = maxOf(rowCount, items.size, 1)
        val normalized = MutableList(targetSize) { idx -> items.getOrElse(idx) { "" } }

        if (!bullets && !numbered) {
            return normalized.map { stripLinePrefix(it) }
        }

        val hasAnyContent = normalized.any { stripLinePrefix(it).isNotBlank() }
        val safeFocusIdx = focusedRowIndex.coerceIn(0, targetSize - 1)

        if (bullets) {
            if (!hasAnyContent) {
                normalized[safeFocusIdx] = "• "
                return normalized
            }
            return normalized.mapIndexed { idx, row ->
                val clean = stripLinePrefix(row)
                if (clean.isNotBlank() || idx == safeFocusIdx) "• $clean" else ""
            }
        }

        // Numbered rows
        if (!hasAnyContent) {
            normalized[safeFocusIdx] = "1. "
            return normalized
        }
        var seq = 1
        return normalized.mapIndexed { idx, row ->
            val clean = stripLinePrefix(row)
            if (clean.isNotBlank() || idx == safeFocusIdx) "${seq++}. $clean" else ""
        }
    }

    /**
     * Resolves the tick/check tint hex for a [ChecklistElement] in priority order:
     * `check_color` -> `tick_color` -> `styleOverride.color` -> `style.color` -> `color` -> `templateDefaults.color`.
     */
    fun resolveChecklistTickColorHex(
        element: ChecklistElement,
        templateDefaults: TextStyleSpec
    ): String? {
        return element.checkColor?.takeIf { it.isNotBlank() }
            ?: element.tickColor?.takeIf { it.isNotBlank() }
            ?: element.styleOverride?.color?.takeIf { it.isNotBlank() }
            ?: element.style?.color?.takeIf { it.isNotBlank() }
            ?: element.color?.takeIf { it.isNotBlank() }
            ?: templateDefaults.color?.takeIf { it.isNotBlank() }
    }
}
