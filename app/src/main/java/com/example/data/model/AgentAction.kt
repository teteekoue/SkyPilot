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
    @Json(name = "shape") val shape: String? = null,
    @Json(name = "cx") val cx: Int? = null,
    @Json(name = "cy") val cy: Int? = null,
    @Json(name = "radius") val radius: Int? = null,
    @Json(name = "width") val width: Int? = null,
    @Json(name = "height") val height: Int? = null,
    @Json(name = "submit") val submit: Boolean = false,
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
    @Json(name = "memory_note") val memoryNote: String? = null,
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
    val screenshotError: String? = null,
    val hasCalibrationGrid: Boolean = false,
) {
    fun toCompactUiSummary(): String {
        val sb = StringBuilder()
        val aspectRatio = if (heightPx > 0) widthPx.toFloat() / heightPx.toFloat() else 0.45f
        sb.append("Application active: ").append(packageName)
        sb.append(" | Écran: ").append(widthPx).append('x').append(heightPx)
        sb.append(" (ratio L/H = ").append(String.format(java.util.Locale.US, "%.2f", aspectRatio)).append(")\n")
        if (hasCalibrationGrid) {
            sb.append("Grille de calibration 0..1000 affichée sur l'image (traits tous les 100, repères 200/400/500/600/800).\n")
        }
        if (!screenshotError.isNullOrBlank()) {
            sb.append("ATTENTION CAPTURE ÉCRAN : ").append(screenshotError).append('\n')
        }
        if (installedApps.isNotEmpty()) {
            sb.append("Applications installées lançables via open_app: ")
                .append(installedApps.take(60).joinToString(", "))
                .append('\n')
        }
        if (elements.isEmpty()) {
            sb.append("Aucun élément accessible détecté.")
            return sb.toString()
        }
        sb.append("Éléments interactifs (coordonnées normalisées 0..1000):\n")
        elements.take(100).forEach { el ->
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
                .append(" box=").append(el.boundsNorm.joinToString(",", "[", "]"))
            if (flags.isNotEmpty()) sb.append(" {").append(flags).append('}')
            sb.append('\n')
        }
        return sb.toString()
    }
}
