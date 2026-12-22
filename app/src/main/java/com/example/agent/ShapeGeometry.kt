package com.example.agent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure geometry and visual-grounding helpers for high-precision taps and drawings.
 *
 * All public coordinate outputs are in real screen pixel coordinates (unless named *Norm).
 */
object ShapeGeometry {

    /**
     * Generates aspect-ratio-corrected pixel strokes for common geometric shapes
     * so circles, squares, stars, hearts, triangles, and houses never stretch vertically
     * on tall phone screens (e.g. 1080x2400).
     *
     * Inputs [cxNorm], [cyNorm], [widthNorm], [heightNorm], [radiusNorm] are normalized 0..1000.
     */
    fun generateShapeStrokesPx(
        shapeName: String,
        screenW: Int,
        screenH: Int,
        cxNorm: Int? = null,
        cyNorm: Int? = null,
        widthNorm: Int? = null,
        heightNorm: Int? = null,
        radiusNorm: Int? = null,
        boxNorm: List<Int>? = null,
        startXNorm: Int? = null,
        startYNorm: Int? = null,
        endXNorm: Int? = null,
        endYNorm: Int? = null,
    ): List<List<Pair<Float, Float>>> {
        val w = screenW.coerceAtLeast(1).toFloat()
        val h = screenH.coerceAtLeast(1).toFloat()
        val minDim = minOf(w, h)

        val resolvedBox = boxNorm?.takeIf { it.size == 4 }?.let { b ->
            val l = (minOf(b[0], b[2]).coerceIn(0, 1000) / 1000f) * w
            val t = (minOf(b[1], b[3]).coerceIn(0, 1000) / 1000f) * h
            val r = (maxOf(b[0], b[2]).coerceIn(0, 1000) / 1000f) * w
            val bt = (maxOf(b[1], b[3]).coerceIn(0, 1000) / 1000f) * h
            floatArrayOf(l, t, r, bt)
        }

        val cx = when {
            cxNorm != null -> (cxNorm.coerceIn(0, 1000) / 1000f) * w
            resolvedBox != null -> (resolvedBox[0] + resolvedBox[2]) / 2f
            else -> w * 0.5f
        }
        val cy = when {
            cyNorm != null -> (cyNorm.coerceIn(0, 1000) / 1000f) * h
            resolvedBox != null -> (resolvedBox[1] + resolvedBox[3]) / 2f
            else -> h * 0.5f
        }

        // Preserve isotropic pixels for circles/squares/stars/hearts when radius or single dim is given
        val halfW = when {
            widthNorm != null -> ((widthNorm.coerceIn(1, 1000) / 1000f) * w) / 2f
            radiusNorm != null -> (radiusNorm.coerceIn(1, 1000) / 1000f) * minDim
            resolvedBox != null -> ((resolvedBox[2] - resolvedBox[0]) / 2f).coerceAtLeast(4f)
            else -> minDim * 0.22f
        }
        val halfH = when {
            heightNorm != null -> ((heightNorm.coerceIn(1, 1000) / 1000f) * h) / 2f
            radiusNorm != null -> (radiusNorm.coerceIn(1, 1000) / 1000f) * minDim
            resolvedBox != null -> ((resolvedBox[3] - resolvedBox[1]) / 2f).coerceAtLeast(4f)
            else -> halfW
        }

        fun clampPt(x: Float, y: Float): Pair<Float, Float> =
            x.coerceIn(2f, w - 2f) to y.coerceIn(2f, h - 2f)

        val key = shapeName.trim().lowercase()
        return when (key) {
            "line", "segment", "ligne" -> {
                val x1 = ((startXNorm ?: boxNorm?.getOrNull(0) ?: 250).coerceIn(0, 1000) / 1000f) * w
                val y1 = ((startYNorm ?: boxNorm?.getOrNull(1) ?: 500).coerceIn(0, 1000) / 1000f) * h
                val x2 = ((endXNorm ?: boxNorm?.getOrNull(2) ?: 750).coerceIn(0, 1000) / 1000f) * w
                val y2 = ((endYNorm ?: boxNorm?.getOrNull(3) ?: 500).coerceIn(0, 1000) / 1000f) * h
                listOf(listOf(clampPt(x1, y1), clampPt(x2, y2)))
            }
            "circle", "cercle", "ring" -> {
                val r = minOf(halfW, halfH).coerceAtLeast(6f)
                listOf(sampleEllipse(cx, cy, r, r, segments = 32, ::clampPt))
            }
            "ellipse", "oval", "ovale" -> {
                listOf(sampleEllipse(cx, cy, halfW, halfH, segments = 32, ::clampPt))
            }
            "square", "carre", "carré" -> {
                val r = minOf(halfW, halfH).coerceAtLeast(6f)
                listOf(
                    listOf(
                        clampPt(cx - r, cy - r),
                        clampPt(cx + r, cy - r),
                        clampPt(cx + r, cy + r),
                        clampPt(cx - r, cy + r),
                        clampPt(cx - r, cy - r),
                    )
                )
            }
            "rect", "rectangle", "box" -> {
                listOf(
                    listOf(
                        clampPt(cx - halfW, cy - halfH),
                        clampPt(cx + halfW, cy - halfH),
                        clampPt(cx + halfW, cy + halfH),
                        clampPt(cx - halfW, cy + halfH),
                        clampPt(cx - halfW, cy - halfH),
                    )
                )
            }
            "triangle" -> {
                val r = minOf(halfW, halfH).coerceAtLeast(8f)
                listOf(
                    listOf(
                        clampPt(cx, cy - r),
                        clampPt(cx + r * 1.05f, cy + r * 0.85f),
                        clampPt(cx - r * 1.05f, cy + r * 0.85f),
                        clampPt(cx, cy - r),
                    )
                )
            }
            "star", "etoile", "étoile" -> {
                val outerR = minOf(halfW, halfH).coerceAtLeast(10f)
                val innerR = outerR * 0.42f
                val pts = mutableListOf<Pair<Float, Float>>()
                for (i in 0..10) {
                    val angle = -PI / 2.0 + i * (PI / 5.0)
                    val r = if (i % 2 == 0) outerR else innerR
                    pts.add(clampPt(cx + (cos(angle) * r).toFloat(), cy + (sin(angle) * r).toFloat()))
                }
                listOf(pts)
            }
            "heart", "coeur", "cœur" -> {
                val scale = minOf(halfW, halfH).coerceAtLeast(10f) / 16f
                val pts = mutableListOf<Pair<Float, Float>>()
                val steps = 36
                for (i in 0..steps) {
                    val t = (i.toDouble() / steps) * 2.0 * PI
                    val hx = 16.0 * sin(t) * sin(t) * sin(t)
                    val hy = -(13.0 * cos(t) - 5.0 * cos(2 * t) - 2.0 * cos(3 * t) - cos(4 * t))
                    pts.add(clampPt(cx + (hx * scale).toFloat(), cy + (hy * scale).toFloat()))
                }
                listOf(pts)
            }
            "house", "maison" -> {
                val r = minOf(halfW, halfH).coerceAtLeast(18f)
                val left = cx - r * 0.85f
                val right = cx + r * 0.85f
                val roofTop = cy - r * 0.95f
                val wallTop = cy - r * 0.15f
                val bottom = cy + r * 0.85f
                val doorW = r * 0.28f
                val doorTop = cy + r * 0.28f
                val body = listOf(
                    clampPt(left, wallTop),
                    clampPt(right, wallTop),
                    clampPt(right, bottom),
                    clampPt(left, bottom),
                    clampPt(left, wallTop),
                )
                val roof = listOf(
                    clampPt(left - r * 0.10f, wallTop),
                    clampPt(cx, roofTop),
                    clampPt(right + r * 0.10f, wallTop),
                )
                val door = listOf(
                    clampPt(cx - doorW, bottom),
                    clampPt(cx - doorW, doorTop),
                    clampPt(cx + doorW, doorTop),
                    clampPt(cx + doorW, bottom),
                )
                listOf(body, roof, door)
            }
            "smiley", "smile", "face", "visage" -> {
                val r = minOf(halfW, halfH).coerceAtLeast(16f)
                val head = sampleEllipse(cx, cy, r, r, segments = 32, ::clampPt)
                val eyeOffsetX = r * 0.35f
                val eyeY = cy - r * 0.22f
                val eyeR = (r * 0.08f).coerceAtLeast(4f)
                val leftEye = sampleEllipse(cx - eyeOffsetX, eyeY, eyeR, eyeR, segments = 12, ::clampPt)
                val rightEye = sampleEllipse(cx + eyeOffsetX, eyeY, eyeR, eyeR, segments = 12, ::clampPt)
                val mouth = (0..14).map { i ->
                    val angle = PI * 0.20 + (i / 14.0) * (PI * 0.60)
                    clampPt(
                        cx + (cos(angle) * r * 0.50f).toFloat(),
                        cy + r * 0.08f + (sin(angle) * r * 0.42f).toFloat(),
                    )
                }
                listOf(head, leftEye, rightEye, mouth)
            }
            "arrow", "fleche", "flèche" -> {
                val x1 = ((startXNorm ?: boxNorm?.getOrNull(0) ?: 250).coerceIn(0, 1000) / 1000f) * w
                val y1 = ((startYNorm ?: boxNorm?.getOrNull(1) ?: 500).coerceIn(0, 1000) / 1000f) * h
                val x2 = ((endXNorm ?: boxNorm?.getOrNull(2) ?: 750).coerceIn(0, 1000) / 1000f) * w
                val y2 = ((endYNorm ?: boxNorm?.getOrNull(3) ?: 500).coerceIn(0, 1000) / 1000f) * h
                val dx = x2 - x1
                val dy = y2 - y1
                val len = hypot(dx, dy).coerceAtLeast(1f)
                val headLen = (len * 0.22f).coerceIn(18f, minDim * 0.08f)
                val ux = dx / len
                val uy = dy / len
                val px = -uy
                val py = ux
                val shaft = listOf(clampPt(x1, y1), clampPt(x2, y2))
                val head = listOf(
                    clampPt(x2 - ux * headLen + px * headLen * 0.55f, y2 - uy * headLen + py * headLen * 0.55f),
                    clampPt(x2, y2),
                    clampPt(x2 - ux * headLen - px * headLen * 0.55f, y2 - uy * headLen - py * headLen * 0.55f),
                )
                listOf(shaft, head)
            }
            else -> emptyList()
        }
    }

    private fun sampleEllipse(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        segments: Int,
        clampPt: (Float, Float) -> Pair<Float, Float>,
    ): List<Pair<Float, Float>> =
        (0..segments).map { i ->
            val a = (i.toDouble() / segments) * 2.0 * PI
            clampPt(cx + (cos(a) * rx).toFloat(), cy + (sin(a) * ry).toFloat())
        }

    /**
     * Removes consecutive near-duplicate points that waste gesture segments or cause jitter.
     */
    fun filterDuplicatePoints(
        pointsPx: List<Pair<Float, Float>>,
        minDistancePx: Float = 2.0f,
    ): List<Pair<Float, Float>> {
        if (pointsPx.size <= 2) return pointsPx
        val out = mutableListOf(pointsPx.first())
        for (i in 1 until pointsPx.lastIndex) {
            val prev = out.last()
            val cur = pointsPx[i]
            if (hypot(cur.first - prev.first, cur.second - prev.second) >= minDistancePx) {
                out.add(cur)
            }
        }
        val last = pointsPx.last()
        val prevLast = out.last()
        if (hypot(last.first - prevLast.first, last.second - prevLast.second) >= 0.5f || out.size == 1) {
            out.add(last)
        }
        return out
    }

    /**
     * Computes a realistic stroke duration proportional to total path length so HTML5 canvases
     * (Kleki, Paint, Excalidraw) register pointerdown -> pointermove -> pointerup reliably.
     */
    fun computeOptimalStrokeDurationMs(
        pointsPx: List<Pair<Float, Float>>,
        requestedDurationMs: Long? = null,
    ): Long {
        if (requestedDurationMs != null && requestedDurationMs in 180L..4500L) {
            return requestedDurationMs
        }
        var length = 0f
        for (i in 1 until pointsPx.size) {
            length += hypot(
                pointsPx[i].first - pointsPx[i - 1].first,
                pointsPx[i].second - pointsPx[i - 1].second,
            )
        }
        // ~2.3 px/ms keeps browser canvas strokes uninterrupted while feeling crisp and responsive
        val lengthBased = (150L + (length * 0.42f).roundToInt())
        return lengthBased.coerceIn(190L, 2200L)
    }

    /**
     * Subdivides long straight segments into evenly-spaced points so HTML5 canvases
     * (Kleki, Paint, Excalidraw) receive dense pointermove events and preserve sharp corners.
     */
    fun densifyPolyline(
        pointsPx: List<Pair<Float, Float>>,
        maxSegmentPx: Float = 28f,
    ): List<Pair<Float, Float>> {
        if (pointsPx.size < 2 || maxSegmentPx <= 4f) return pointsPx
        val out = mutableListOf(pointsPx.first())
        for (i in 1 until pointsPx.size) {
            val prev = pointsPx[i - 1]
            val curr = pointsPx[i]
            val dist = hypot(curr.first - prev.first, curr.second - prev.second)
            if (dist > maxSegmentPx) {
                val steps = (dist / maxSegmentPx).roundToInt().coerceIn(2, 40)
                for (s in 1 until steps) {
                    val t = s.toFloat() / steps.toFloat()
                    out.add((prev.first + (curr.first - prev.first) * t) to (prev.second + (curr.second - prev.second) * t))
                }
            }
            out.add(curr)
        }
        return out
    }

    /**
     * Normalizes raw model coordinates to 0..1000.
     * Handles:
     * - Standard 0..1000 normalized values (unchanged)
     * - Float 0..1 fractions (scaled x1000 when both axes appear fractional)
     * - Accidental raw pixel coordinates (> 1000, scaled back using screenW / screenH)
     */
    fun normalizeCoord(
        value: Double,
        axisMaxPx: Int,
        treatAsFraction: Boolean = false,
        treatAsPixels: Boolean = false,
    ): Int {
        val raw = when {
            treatAsFraction && value in 0.0..1.0 -> value * 1000.0
            (treatAsPixels || value > 1000.0) && axisMaxPx > 100 -> (value / axisMaxPx.toDouble()) * 1000.0
            else -> value
        }
        return raw.roundToInt().coerceIn(0, 1000)
    }

    /**
     * Returns true when a stroke contains sharp corners or few vertices, indicating we should
     * trace exact straight segments ([lineTo]) instead of loose midpoint quadratic smoothing.
     */
    fun shouldUseExactPolyline(pointsPx: List<Pair<Float, Float>>): Boolean {
        if (pointsPx.size <= 5) return true
        for (i in 1 until pointsPx.lastIndex) {
            val a = pointsPx[i - 1]
            val b = pointsPx[i]
            val c = pointsPx[i + 1]
            val v1x = b.first - a.first
            val v1y = b.second - a.second
            val v2x = c.first - b.first
            val v2y = c.second - b.second
            val l1 = hypot(v1x, v1y)
            val l2 = hypot(v2x, v2y)
            if (l1 < 1f || l2 < 1f) continue
            val cosAngle = ((v1x * v2x) + (v1y * v2y)) / (l1 * l2)
            // Corner sharper than ~38 degrees -> preserve exact vertex!
            if (cosAngle < 0.79f) return true
        }
        return false
    }

    /**
     * Draws a subtle normalized 0..1000 calibration grid onto the screenshot copy sent to the AI.
     * Never drawn on the user's visible screen — dramatically boosts tap and drawing precision.
     */
    fun drawCalibrationGrid(bitmap: Bitmap): Bitmap {
        val mutable = if (bitmap.isMutable) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(mutable)
        val w = mutable.width.toFloat()
        val h = mutable.height.toFloat()

        val minorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(62, 56, 189, 248) // crisp translucent cyan
            strokeWidth = maxOf(1f, w / 460f)
            style = Paint.Style.STROKE
        }
        val majorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 56, 189, 248)
            strokeWidth = maxOf(1.4f, w / 340f)
            style = Paint.Style.STROKE
        }
        val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 7, 14, 28)
            style = Paint.Style.FILL
        }
        val textSizePx = maxOf(11f, minOf(w, h) * 0.026f)
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 125, 211, 252)
            textSize = textSizePx
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        // Draw lines at 100..900 (major lines at 500)
        for (tick in 100..900 step 100) {
            val fx = (tick / 1000f) * w
            val fy = (tick / 1000f) * h
            val paint = if (tick == 500) majorLinePaint else minorLinePaint
            canvas.drawLine(fx, 0f, fx, h, paint)
            canvas.drawLine(0f, fy, w, fy, paint)

            val label = tick.toString()
            val tw = labelPaint.measureText(label)
            val pad = 3f
            if (tick % 200 == 0 || tick == 500) {
                // Top edge X label
                canvas.drawRect(fx - tw / 2f - pad, 2f, fx + tw / 2f + pad, textSizePx + 6f, labelBgPaint)
                canvas.drawText(label, fx - tw / 2f, textSizePx + 2f, labelPaint)
                // Bottom edge X label
                canvas.drawRect(fx - tw / 2f - pad, h - textSizePx - 8f, fx + tw / 2f + pad, h - 2f, labelBgPaint)
                canvas.drawText(label, fx - tw / 2f, h - 5f, labelPaint)
                // Left edge Y label
                canvas.drawRect(2f, fy - textSizePx / 2f - pad, tw + 8f, fy + textSizePx / 2f + pad, labelBgPaint)
                canvas.drawText(label, 5f, fy + textSizePx * 0.36f, labelPaint)
            }
        }
        return mutable
    }
}
