package com.example.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import com.example.agent.ShapeGeometry
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private data class OverlayAnnotation(
    val rect: RectF,
    val label: String,
    val style: AnnotationStyle,
    val createdAtMs: Long = System.currentTimeMillis(),
)

/**
 * Full-screen non-touchable overlay canvas rendering the animated SkyPilot cursor arrow,
 * expanding tap ripples, swipe light trails, and persistent Skydive-style multi-annotations
 * (corner-bracket boxes, pulsing spotlight circles, curved directional arrows, callout labels).
 */
class CursorOverlayView(context: Context) : View(context) {

    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var cursorScale: Float = 1.0f
    private var moveDurationMs: Long = 200L
    private var showLabel: Boolean = true
    private var showAnnotations: Boolean = true

    private var cursorVisible: Boolean = false
    private var cursorX: Float = 240f
    private var cursorY: Float = 420f
    private var currentLabel: String = ""

    private var rippleProgress: Float = 1f
    private var rippleX: Float = 0f
    private var rippleY: Float = 0f

    private var trailAlpha: Float = 0f
    private var trailStartX: Float = 0f
    private var trailStartY: Float = 0f
    private var trailEndX: Float = 0f
    private var trailEndY: Float = 0f

    private val annotations = mutableListOf<OverlayAnnotation>()
    private var pulsePhase: Float = 0f

    private var drawTrailAlpha: Float = 0f
    private val drawTrailPath = Path()
    private var drawTrailAnimator: ValueAnimator? = null

    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var trailAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null

    private val density = context.resources.displayMetrics.density

    private val cursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeJoin = Paint.Join.ROUND
        color = accentColor
    }

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(55, 56, 189, 248)
    }

    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = accentColor
    }

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f * density
        color = accentColor
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(238, 10, 18, 34)
    }

    private val labelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * density
        color = accentColor
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private val annotationFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 56, 189, 248)
    }

    private val annotationDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
        color = accentColor
    }

    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4f * density
        color = accentColor
    }

    private val arrowAnnotationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3.8f * density
        color = accentColor
    }

    private val arrowHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accentColor
    }

    private val arrowPath = Path()
    private val curvePath = Path()
    private val headPath = Path()
    private val labelRect = RectF()

    init {
        // Hardware acceleration keeps the full-screen overlay silky-smooth during real-time canvas drawing.
    }

    fun applyConfig(config: CursorVisualConfig) {
        accentColor = config.colorPreset.hex.toInt()
        cursorScale = config.scale
        moveDurationMs = config.animationDurationMs.toLong()
        showLabel = config.showLabel
        showAnnotations = config.showAnnotations

        cursorStrokePaint.color = accentColor
        ripplePaint.color = accentColor
        trailPaint.color = accentColor
        labelBorderPaint.color = accentColor
        annotationDashPaint.color = accentColor
        bracketPaint.color = accentColor
        arrowAnnotationPaint.color = accentColor
        arrowHeadPaint.color = accentColor

        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        haloPaint.color = Color.argb(62, r, g, b)
        annotationFillPaint.color = Color.argb(38, r, g, b)
        invalidate()
    }

    fun getAnnotationCount(): Int = annotations.size

    fun handleCommand(command: CursorCommand) {
        when (command) {
            is CursorCommand.MoveAndTap -> {
                animateCursorTo(command.xPx, command.yPx, command.label) {
                    triggerRipple(command.xPx, command.yPx)
                    if (command.doubleTap) {
                        postDelayed({ triggerRipple(command.xPx, command.yPx) }, 140L)
                    }
                }
            }
            is CursorCommand.LongPress -> {
                animateCursorTo(command.xPx, command.yPx, command.label) {
                    triggerRipple(command.xPx, command.yPx, longDuration = true)
                }
            }
            is CursorCommand.Swipe -> {
                cursorVisible = true
                currentLabel = command.label
                trailStartX = command.startX
                trailStartY = command.startY
                trailEndX = command.endX
                trailEndY = command.endY
                animateTrailFade()
                animateCursorTo(
                    command.endX,
                    command.endY,
                    command.label,
                    fromX = command.startX,
                    fromY = command.startY,
                )
            }
            is CursorCommand.DrawPath -> {
                if (command.pointsPx.size >= 2) {
                    cursorVisible = true
                    currentLabel = command.label
                    drawTrailPath.reset()
                    val first = command.pointsPx.first()
                    drawTrailPath.moveTo(first.first, first.second)
                    if (command.pointsPx.size == 2 || ShapeGeometry.shouldUseExactPolyline(command.pointsPx)) {
                        for (i in 1 until command.pointsPx.size) {
                            val pt = command.pointsPx[i]
                            drawTrailPath.lineTo(pt.first, pt.second)
                        }
                    } else {
                        for (i in 1 until command.pointsPx.size - 1) {
                            val curr = command.pointsPx[i]
                            val next = command.pointsPx[i + 1]
                            val mx = (curr.first + next.first) / 2f
                            val my = (curr.second + next.second) / 2f
                            drawTrailPath.quadTo(curr.first, curr.second, mx, my)
                        }
                        val lastPt = command.pointsPx.last()
                        drawTrailPath.lineTo(lastPt.first, lastPt.second)
                    }
                    val last = command.pointsPx.last()
                    animateDrawTrailFade()
                    animateCursorTo(last.first, last.second, command.label, fromX = first.first, fromY = first.second)
                }
            }
            is CursorCommand.RapidTap -> {
                cursorVisible = true
                cursorX = command.xPx
                cursorY = command.yPx
                currentLabel = command.label
                triggerRipple(command.xPx, command.yPx, longDuration = false)
                invalidate()
            }
            is CursorCommand.ShowAnnotation -> {
                if (!showAnnotations) return
                if (!command.keepExisting) {
                    annotations.clear()
                }
                if (annotations.size >= 6) {
                    annotations.removeAt(0)
                }
                annotations.add(
                    OverlayAnnotation(
                        rect = RectF(command.left, command.top, command.right, command.bottom),
                        label = command.label,
                        style = command.style,
                    )
                )
                ensurePulseRunning()
                invalidate()
            }
            is CursorCommand.SetStatusLabel -> {
                currentLabel = command.label
                invalidate()
            }
            CursorCommand.HideCursor -> {
                cursorVisible = false
                currentLabel = ""
                invalidate()
            }
            CursorCommand.ClearAnnotation -> {
                annotations.clear()
                pulseAnimator?.cancel()
                pulseAnimator = null
                invalidate()
            }
        }
    }

    private fun ensurePulseRunning() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                pulsePhase = anim.animatedValue as Float
                if (annotations.isNotEmpty()) invalidate()
            }
            start()
        }
    }

    private fun animateCursorTo(
        targetX: Float,
        targetY: Float,
        label: String,
        fromX: Float = cursorX,
        fromY: Float = cursorY,
        onArrive: (() -> Unit)? = null,
    ) {
        cursorVisible = true
        currentLabel = label
        moveAnimator?.cancel()
        val startX = fromX
        val startY = fromY
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = moveDurationMs.coerceAtLeast(80L)
            interpolator = PathInterpolator(0.32f, 0.0f, 0.16f, 1.0f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                cursorX = startX + (targetX - startX) * f
                cursorY = startY + (targetY - startY) * f
                invalidate()
                if (f >= 1f) {
                    onArrive?.invoke()
                }
            }
            start()
        }
    }

    private fun triggerRipple(x: Float, y: Float, longDuration: Boolean = false) {
        rippleX = x
        rippleY = y
        rippleAnimator?.cancel()
        rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (longDuration) 620L else 400L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                rippleProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateTrailFade() {
        trailAnimator?.cancel()
        trailAlpha = 1f
        trailAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 750L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                trailAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateDrawTrailFade() {
        drawTrailAnimator?.cancel()
        drawTrailAlpha = 1f
        drawTrailAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 1100L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                drawTrailAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        if (showAnnotations && annotations.isNotEmpty()) {
            annotations.forEach { ann ->
                val entryAlpha = ((now - ann.createdAtMs) / 220f).coerceIn(0f, 1f)
                when (ann.style) {
                    AnnotationStyle.BOX -> drawBoxAnnotation(canvas, ann, entryAlpha)
                    AnnotationStyle.CIRCLE -> drawCircleAnnotation(canvas, ann, entryAlpha)
                    AnnotationStyle.ARROW -> drawArrowAnnotation(canvas, ann, entryAlpha)
                    AnnotationStyle.LABEL -> drawLabelAnnotation(canvas, ann, entryAlpha)
                }
            }
        }

        // Swipe trail
        if (trailAlpha > 0.02f) {
            trailPaint.alpha = (215 * trailAlpha).toInt()
            canvas.drawLine(trailStartX, trailStartY, trailEndX, trailEndY, trailPaint)
        }

        // Smooth freehand drawing ink trail
        if (drawTrailAlpha > 0.02f) {
            arrowAnnotationPaint.alpha = (225 * drawTrailAlpha).toInt()
            canvas.drawPath(drawTrailPath, arrowAnnotationPaint)
        }

        // Tap ripple
        if (rippleProgress < 1f) {
            val outerRadius = (10f + 44f * rippleProgress) * density * cursorScale
            val innerRadius = (5f + 24f * rippleProgress) * density * cursorScale
            val alpha = ((1f - rippleProgress) * 235).toInt().coerceIn(0, 255)
            ripplePaint.alpha = alpha
            canvas.drawCircle(rippleX, rippleY, outerRadius, ripplePaint)
            ripplePaint.alpha = (alpha * 0.65f).toInt()
            canvas.drawCircle(rippleX, rippleY, innerRadius, ripplePaint)
        }

        if (!cursorVisible) return

        // Cursor arrow + halo
        canvas.drawCircle(cursorX + 4f * density, cursorY + 4f * density, 14f * density * cursorScale, haloPaint)

        val s = 26f * density * cursorScale
        arrowPath.reset()
        arrowPath.moveTo(cursorX, cursorY)
        arrowPath.lineTo(cursorX + s * 0.08f, cursorY + s * 1.02f)
        arrowPath.lineTo(cursorX + s * 0.34f, cursorY + s * 0.74f)
        arrowPath.lineTo(cursorX + s * 0.56f, cursorY + s * 1.12f)
        arrowPath.lineTo(cursorX + s * 0.74f, cursorY + s * 1.03f)
        arrowPath.lineTo(cursorX + s * 0.51f, cursorY + s * 0.66f)
        arrowPath.lineTo(cursorX + s * 0.88f, cursorY + s * 0.64f)
        arrowPath.close()

        canvas.drawPath(arrowPath, cursorFillPaint)
        canvas.drawPath(arrowPath, cursorStrokePaint)

        if (showLabel && currentLabel.isNotBlank()) {
            val pillX = min(cursorX + 24f * density * cursorScale, (width - 180f * density).coerceAtLeast(12f))
            val pillY = (cursorY + 28f * density * cursorScale).coerceAtMost((height - 48f * density).coerceAtLeast(12f))
            drawPill(canvas, pillX, pillY, currentLabel, 1f)
        }
    }

    private fun drawBoxAnnotation(canvas: Canvas, ann: OverlayAnnotation, alpha: Float) {
        val r = 14f * density
        val rect = ann.rect
        val baseFillA = annotationFillPaint.alpha
        annotationFillPaint.alpha = (baseFillA * alpha).toInt()
        annotationDashPaint.alpha = (230 * alpha).toInt()
        annotationDashPaint.pathEffect = DashPathEffect(
            floatArrayOf(10f * density, 6f * density),
            -pulsePhase * 32f * density,
        )
        canvas.drawRoundRect(rect, r, r, annotationFillPaint)
        canvas.drawRoundRect(rect, r, r, annotationDashPaint)
        annotationFillPaint.alpha = baseFillA

        // Skydive-style crisp corner brackets
        val cornerLen = min(20f * density, min(rect.width(), rect.height()) * 0.35f)
        bracketPaint.alpha = (255 * alpha).toInt()
        // Top-left
        canvas.drawLine(rect.left, rect.top + cornerLen, rect.left, rect.top, bracketPaint)
        canvas.drawLine(rect.left, rect.top, rect.left + cornerLen, rect.top, bracketPaint)
        // Top-right
        canvas.drawLine(rect.right - cornerLen, rect.top, rect.right, rect.top, bracketPaint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + cornerLen, bracketPaint)
        // Bottom-left
        canvas.drawLine(rect.left, rect.bottom - cornerLen, rect.left, rect.bottom, bracketPaint)
        canvas.drawLine(rect.left, rect.bottom, rect.left + cornerLen, rect.bottom, bracketPaint)
        // Bottom-right
        canvas.drawLine(rect.right - cornerLen, rect.bottom, rect.right, rect.bottom, bracketPaint)
        canvas.drawLine(rect.right, rect.bottom - cornerLen, rect.right, rect.bottom, bracketPaint)

        if (ann.label.isNotBlank()) {
            drawPill(canvas, rect.left, (rect.top - 34f * density).coerceAtLeast(18f * density), ann.label, alpha)
        }
    }

    private fun drawCircleAnnotation(canvas: Canvas, ann: OverlayAnnotation, alpha: Float) {
        val cx = ann.rect.centerX()
        val cy = ann.rect.centerY()
        val baseRadius = max(22f * density, min(ann.rect.width(), ann.rect.height()) / 2f)
        val pulseR = baseRadius + 16f * density * pulsePhase
        val waveAlpha = ((1f - pulsePhase) * 190 * alpha).toInt()

        val baseFillA = annotationFillPaint.alpha
        annotationFillPaint.alpha = (baseFillA * alpha).toInt()
        canvas.drawCircle(cx, cy, baseRadius, annotationFillPaint)
        annotationFillPaint.alpha = baseFillA

        bracketPaint.alpha = (245 * alpha).toInt()
        canvas.drawCircle(cx, cy, baseRadius, bracketPaint)

        annotationDashPaint.alpha = waveAlpha
        annotationDashPaint.pathEffect = null
        canvas.drawCircle(cx, cy, pulseR, annotationDashPaint)

        if (ann.label.isNotBlank()) {
            drawPill(canvas, (cx - 60f * density).coerceAtLeast(12f), (cy - baseRadius - 36f * density).coerceAtLeast(18f * density), ann.label, alpha)
        }
    }

    private fun drawArrowAnnotation(canvas: Canvas, ann: OverlayAnnotation, alpha: Float) {
        // rect.left/top = arrow tail (start), rect.right/bottom = target tip
        val sx = ann.rect.left
        val sy = ann.rect.top
        val tx = ann.rect.right
        val ty = ann.rect.bottom

        val midX = (sx + tx) / 2f + (sy - ty) * 0.14f
        val midY = (sy + ty) / 2f + (tx - sx) * 0.14f

        curvePath.reset()
        curvePath.moveTo(sx, sy)
        curvePath.quadTo(midX, midY, tx, ty)

        arrowAnnotationPaint.alpha = (245 * alpha).toInt()
        canvas.drawPath(curvePath, arrowAnnotationPaint)

        val angle = atan2((ty - midY).toDouble(), (tx - midX).toDouble())
        val headLen = 14f * density
        val a1 = angle + Math.PI * 0.82
        val a2 = angle - Math.PI * 0.82
        headPath.reset()
        headPath.moveTo(tx, ty)
        headPath.lineTo((tx + headLen * cos(a1)).toFloat(), (ty + headLen * sin(a1)).toFloat())
        headPath.lineTo((tx + headLen * cos(a2)).toFloat(), (ty + headLen * sin(a2)).toFloat())
        headPath.close()
        arrowHeadPaint.alpha = (255 * alpha).toInt()
        canvas.drawPath(headPath, arrowHeadPaint)

        if (ann.label.isNotBlank()) {
            drawPill(canvas, sx - 20f * density, (sy - 32f * density).coerceAtLeast(18f * density), ann.label, alpha)
        }
    }

    private fun drawLabelAnnotation(canvas: Canvas, ann: OverlayAnnotation, alpha: Float) {
        if (ann.label.isNotBlank()) {
            drawPill(canvas, ann.rect.centerX() - 60f * density, ann.rect.centerY() - 16f * density, ann.label, alpha)
        }
    }

    private fun drawPill(canvas: Canvas, x: Float, y: Float, text: String, alpha: Float) {
        val clipped = if (text.length > 34) text.take(33) + "…" else text
        val padH = 12f * density
        val padV = 6f * density
        val textW = labelTextPaint.measureText(clipped)
        val fm = labelTextPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        val right = (x + textW + padH * 2).coerceAtMost((width - 8f * density).coerceAtLeast(x + 20f))
        val left = (right - (textW + padH * 2)).coerceAtLeast(8f * density)
        labelRect.set(left, y, right, y + textH + padV * 2)

        labelBgPaint.alpha = (238 * alpha).toInt()
        labelBorderPaint.alpha = (225 * alpha).toInt()
        labelTextPaint.alpha = (255 * alpha).toInt()
        val r = labelRect.height() / 2f
        canvas.drawRoundRect(labelRect, r, r, labelBgPaint)
        canvas.drawRoundRect(labelRect, r, r, labelBorderPaint)
        canvas.drawText(clipped, labelRect.left + padH, labelRect.top + padV - fm.ascent, labelTextPaint)
    }

    override fun onDetachedFromWindow() {
        moveAnimator?.cancel()
        rippleAnimator?.cancel()
        trailAnimator?.cancel()
        drawTrailAnimator?.cancel()
        pulseAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
