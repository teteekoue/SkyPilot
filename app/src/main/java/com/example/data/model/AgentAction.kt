package com.example.data.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AgentActionCommand(
    @Json(name = "thought") val thought: String = "",
    @Json(name = "action") val action: String = "wait",
    @Json(name = "x") val x: Int? = null,
    @Json(name = "y") val y: Int? = null,
    @Json(name = "end_x") val endX: Int? = null,
    @Json(name = "end_y") val endY: Int? = null,
    @Json(name = "text") val text: String? = null,
    @Json(name = "label") val label: String? = null,
    @Json(name = "box") val box: List<Int>? = null,
    @Json(name = "points") val points: List<List<Int>>? = null,
    @Json(name = "strokes") val strokes: List<List<List<Int>>>? = null,
    @Json(name = "count") val count: Int? = null,
    @Json(name = "duration_ms") val durationMs: Int? = null,
    @Json(name = "interval_ms") val intervalMs: Int? = null,
    @Json(name = "annotation_type") val annotationType: String? = null,
    @Json(name = "keep_annotations") val keepAnnotations: Boolean = true,
    @Json(name = "skip_screenshot") val skipScreenshot: Boolean = false,
    @Json(name = "actions") val actions: List<AgentActionCommand>? = null,
    @Json(name = "requires_confirmation") val requiresConfirmation: Boolean = false,
    @Json(name = "confirmation_reason") val confirmationReason: String? = null,
    @Json(name = "sub_goal") val subGoal: String? = null,
    @Json(name = "escalate") val escalate: Boolean = false,
    @Json(name = "spoken_reply") val spokenReply: String? = null,
) {
    val normalizedAction: String
        get() = action.trim().lowercase()

    val normalizedAnnotationType: String
        get() = annotationType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "box"

    fun effectiveStrokes(): List<List<Pair<Int, Int>>> {
        val multi = strokes?.mapNotNull { stroke ->
            val pts = stroke.mapNotNull { pair ->
                if (pair.size >= 2) pair[0].coerceIn(0, 1000) to pair[1].coerceIn(0, 1000) else null
            }
            pts.takeIf { it.size >= 2 }
        }.orEmpty()
        if (multi.isNotEmpty()) return multi

        val single = points?.mapNotNull { pair ->
            if (pair.size >= 2) pair[0].coerceIn(0, 1000) to pair[1].coerceIn(0, 1000) else null
        }.orEmpty()
        if (single.size >= 2) return listOf(single)

        if (x != null && y != null && endX != null && endY != null) {
            return listOf(
                listOf(
                    x.coerceIn(0, 1000) to y.coerceIn(0, 1000),
                    endX.coerceIn(0, 1000) to endY.coerceIn(0, 1000),
                )
            )
        }
        return emptyList()
    }
}

data class ScreenElement(
    val id: Int,
    val role: String,
    val text: String,
    val contentDesc: String,
    val centerXNorm: Int,
    val centerYNorm: Int,
    val boundsNorm: List<Int>,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
)

data class ScreenSnapshot(
    val widthPx: Int,
    val heightPx: Int,
    val packageName: String,
    val elements: List<ScreenElement>,
    val screenshotBase64Jpeg: String? = null,
    val installedApps: List<String> = emptyList(),
) {
    fun toCompactUiSummary(): String {
        val sb = StringBuilder()
        sb.append("Application active: ").append(packageName)
        sb.append(" | Résolution: ").append(widthPx).append('x').append(heightPx).append('\n')
        if (installedApps.isNotEmpty()) {
            sb.append("Applications installées lançables via open_app: ")
                .append(installedApps.take(45).joinToString(", "))
                .append('\n')
        }
        if (elements.isEmpty()) {
            sb.append("Aucun élément accessible détecté.")
            return sb.toString()
        }
        sb.append("Éléments interactifs (coordonnées normalisées 0..1000):\n")
        elements.take(55).forEach { el ->
            val flags = buildList {
                if (el.clickable) add("clic")
                if (el.editable) add("texte")
                if (el.scrollable) add("scroll")
            }.joinToString(",")
            val label = when {
                el.text.isNotBlank() && el.contentDesc.isNotBlank() && el.text != el.contentDesc ->
                    "\"${el.text}\" (${el.contentDesc})"
                el.text.isNotBlank() -> "\"${el.text}\""
                el.contentDesc.isNotBlank() -> "(${el.contentDesc})"
                else -> ""
            }
            sb.append("#").append(el.id)
                .append(" [").append(el.role).append("] ")
                .append(label)
                .append(" @(").append(el.centerXNorm).append(',').append(el.centerYNorm).append(')')
            if (flags.isNotEmpty()) sb.append(" {").append(flags).append('}')
            sb.append('\n')
        }
        return sb.toString()
    }
}
