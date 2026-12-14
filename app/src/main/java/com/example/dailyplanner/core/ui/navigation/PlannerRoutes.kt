/**
 * Defines type-safe Navigation Compose route templates and percent-encoded route builders.
 * Encodes all path and query parameters so IDs with spaces, slashes, symbols, or Unicode never corrupt routes.
 */
package com.example.dailyplanner.core.ui.navigation

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Centralizes route patterns, argument keys, and RFC-3986-safe route builders for [PlannerNavHost].
 */
object PlannerRoutes {
    const val HOME = "home"
    const val TEMPLATES = "templates"
    const val PLANNERS = "planners"
    const val CALENDAR = "calendar"
    const val PREVIEW = "preview/{templateId}"
    const val EDITOR = "editor/{plannerId}?templateId={templateId}"
    const val REMINDERS =
        "reminders?plannerId={plannerId}&dateIso={dateIso}&create={create}"

    const val ARG_TEMPLATE_ID = "templateId"
    const val ARG_PLANNER_ID = "plannerId"
    const val ARG_DATE_ISO = "dateIso"
    const val ARG_CREATE = "create"

    /**
     * Percent-encodes a single route path or query component using UTF-8 (`+` normalized to `%20`).
     */
    fun encodeArg(raw: String): String {
        return URLEncoder.encode(raw, Charsets.UTF_8.name())
            .replace("+", "%20")
    }

    /**
     * Percent-decodes an encoded route component safely, returning `null` if input is null or blank.
     */
    fun decodeArg(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return null
        return runCatching {
            URLDecoder.decode(encoded, Charsets.UTF_8.name())
        }.getOrNull()
    }

    fun preview(templateId: String): String = "preview/${encodeArg(templateId)}"

    fun editor(plannerId: String, templateId: String? = null): String {
        val safePlannerId = encodeArg(plannerId)
        return if (templateId.isNullOrBlank()) {
            "editor/$safePlannerId"
        } else {
            "editor/$safePlannerId?templateId=${encodeArg(templateId)}"
        }
    }

    fun reminders(
        plannerId: String? = null,
        dateIso: String? = null,
        create: Boolean = false
    ): String {
        val params = buildList {
            if (!plannerId.isNullOrBlank()) add("plannerId=${encodeArg(plannerId)}")
            if (!dateIso.isNullOrBlank()) add("dateIso=${encodeArg(dateIso)}")
            if (create) add("create=true")
        }
        return if (params.isEmpty()) "reminders" else "reminders?${params.joinToString("&")}"
    }
}
