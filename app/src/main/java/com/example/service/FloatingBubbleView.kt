package com.example.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 3D Jarvis-inspired Skydive holographic orb representing SkyPilot's live 3-role AI state:
 * - IDLE: calm breathing obsidian-glass sphere with subtle meridian mesh
 * - LISTENING: emerald audio-reactive radial equalizer driven by real microphone RMS dB
 * - PLANNING: violet/gold multi-axis 3D gyroscope expansion + luminous neural core
 * - DECIDING / ACTING: high-speed electric cyan tilted orbital rings + telemetry pulses
 * - SPEAKING: sky-blue flowing vocal waveform + concentric acoustic ripples
 * - WAITING_CONFIRM: warm amber alert shell
 * - DONE / ERROR: emerald / coral flash with crisp corner badge
 */
class FloatingBubbleView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var status: AgentRunStatus = AgentRunStatus.IDLE
    private var activeRole: ActiveAgentRole = ActiveAgentRole.IDLE
    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var isMicActive: Boolean = false
    private var isSpeaking: Boolean = false

    private var targetAmplitude: Float = 0f
    private var smoothedAmplitude: Float = 0f

    private var spinAngle: Float = 0f
    private var pulsePhase: Float = 0f
    private var frameAnimator: ValueAnimator? = null

    private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
    }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * density
        color = Color.WHITE
    }

    private val ringRect = RectF()
    private val wavePath = Path()
    private val glyphPath = Path()
    private val cursorPath = Path()
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        startAnimators()
    }

    fun updateState(
        newStatus: AgentRunStatus,
        accentHex: Int,
        micActive: Boolean = isMicActive,
        role: ActiveAgentRole = activeRole,
        speaking: Boolean = isSpeaking,
    ) {
        val changed = status != newStatus ||
            accentColor != accentHex ||
            isMicActive != micActive ||
            activeRole != role ||
            isSpeaking != speaking
        status = newStatus
        accentColor = accentHex
        isMicActive = micActive
        activeRole = role
        isSpeaking = speaking
        if (changed) {
            invalidate()
        }
    }

    fun setVoiceAmplitude(amplitude: Float) {
        targetAmplitude = amplitude.coerceIn(0f, 1f)
    }

    fun isMicBadgeVisible(): Boolean = isMicActive
    fun currentRole(): ActiveAgentRole = activeRole
    fun currentVoiceAmplitude(): Float = targetAmplitude
    fun isSpeakingNow(): Boolean = isSpeaking

    private fun startAnimators() {
        frameAnimator?.cancel()
        frameAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val speedFactor = when {
                    activeRole == ActiveAgentRole.PLANNING -> 2.1f
                    activeRole == ActiveAgentRole.ACTING -> 3.4f
                    activeRole == ActiveAgentRole.DECIDING -> 2.8f
                    activeRole == ActiveAgentRole.SPEAKING || isSpeaking -> 2.2f
                    activeRole == ActiveAgentRole.LISTENING || isMicActive -> 1.6f
                    status == AgentRunStatus.WAITING_CONFIRM -> 1.8f
                    else -> 0.55f
                }
                spinAngle = (spinAngle + 1.9f * speedFactor) % 360f
                pulsePhase = (pulsePhase + 0.012f * speedFactor.coerceAtLeast(0.65f)) % 1f

                // Smooth exponential smoothing on voice RMS amplitude for liquid motion
                val target = if (isMicActive || isSpeaking) targetAmplitude else 0f
                smoothedAmplitude += (target - smoothedAmplitude) * 0.28f
                invalidate()
            }
            start()
        }
    }

    private fun effectivePrimaryColor(): Int = when {
        status == AgentRunStatus.WAITING_CONFIRM -> Color.parseColor("#FBBF24")
        status == AgentRunStatus.ERROR -> Color.parseColor("#FB7185")
        status == AgentRunStatus.DONE -> Color.parseColor("#34D399")
        status == AgentRunStatus.PAUSED -> Color.parseColor("#94A3B8")
        isSpeaking || activeRole == ActiveAgentRole.SPEAKING -> Color.parseColor("#60A5FA")
        activeRole == ActiveAgentRole.PLANNING -> Color.parseColor("#A78BFA")
        activeRole == ActiveAgentRole.LISTENING || (isMicActive && status == AgentRunStatus.IDLE) -> Color.parseColor("#34D399")
        activeRole == ActiveAgentRole.DECIDING || activeRole == ActiveAgentRole.ACTING -> accentColor
        else -> accentColor
    }

    private fun effectiveSecondaryColor(): Int = when {
        activeRole == ActiveAgentRole.PLANNING -> Color.parseColor("#FBBF24") // gold neural highlight
        isSpeaking || activeRole == ActiveAgentRole.SPEAKING -> Color.parseColor("#34D399")
        activeRole == ActiveAgentRole.LISTENING || (isMicActive && status == AgentRunStatus.IDLE) -> Color.parseColor("#38BDF8")
        else -> Color.parseColor("#7DD3FC")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val minDim = min(width, height).toFloat()
        val orbR = minDim * 0.34f
        val primary = effectivePrimaryColor()
        val secondary = effectiveSecondaryColor()
        val pr = Color.red(primary)
        val pg = Color.green(primary)
        val pb = Color.blue(primary)
        val sr = Color.red(secondary)
        val sg = Color.green(secondary)
        val sb = Color.blue(secondary)

        val breath = 0.5f + 0.5f * sin(pulsePhase * 2.0 * PI).toFloat()
        val reactiveBoost = when {
            isSpeaking || activeRole == ActiveAgentRole.SPEAKING -> 0.35f + 0.45f * breath
            isMicActive || activeRole == ActiveAgentRole.LISTENING -> 0.12f + 0.88f * smoothedAmplitude
            activeRole == ActiveAgentRole.PLANNING -> 0.25f + 0.3f * breath
            activeRole == ActiveAgentRole.DECIDING || activeRole == ActiveAgentRole.ACTING -> 0.28f + 0.25f * breath
            else -> 0.08f * breath
        }

        // 1. Volumetric outer atmospheric bloom
        val bloomR = orbR * (1.36f + 0.18f * reactiveBoost)
        bloomPaint.shader = RadialGradient(
            cx, cy, bloomR,
            intArrayOf(
                Color.argb((85 + 80 * reactiveBoost).toInt().coerceIn(0, 200), pr, pg, pb),
                Color.argb((38 + 30 * reactiveBoost).toInt().coerceIn(0, 120), sr, sg, sb),
                Color.argb(0, pr, pg, pb),
            ),
            floatArrayOf(0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, bloomR, bloomPaint)
        bloomPaint.shader = null

        // 2. Back halves of 3D tilted orbital gyroscope rings
        drawOrbitRing(canvas, cx, cy, orbR * 1.18f, spinAngle, tiltDeg = 28f, rxRatio = 0.36f, drawFront = false, primary, secondary)
        drawOrbitRing(canvas, cx, cy, orbR * 1.12f, -spinAngle * 1.25f + 62f, tiltDeg = -52f, rxRatio = 0.42f, drawFront = false, secondary, primary)
        if (activeRole == ActiveAgentRole.PLANNING || activeRole == ActiveAgentRole.ACTING || isSpeaking) {
            drawOrbitRing(canvas, cx, cy, orbR * 1.24f, spinAngle * 0.8f + 125f, tiltDeg = 82f, rxRatio = 0.26f, drawFront = false, secondary, primary)
        }

        // 3. Expanding acoustic wave rings when speaking or busy
        if (isSpeaking || activeRole == ActiveAgentRole.SPEAKING || activeRole == ActiveAgentRole.ACTING || status == AgentRunStatus.WAITING_CONFIRM) {
            val waveR = orbR * (1.02f + 0.44f * pulsePhase)
            val waveAlpha = ((1f - pulsePhase) * 165).toInt().coerceIn(0, 220)
            wavePaint.color = Color.argb(waveAlpha, pr, pg, pb)
            wavePaint.strokeWidth = (2.1f * density) * (1f - 0.5f * pulsePhase)
            canvas.drawCircle(cx, cy, waveR, wavePaint)
        }

        // 4. Deep 3D translucent glass sphere body (off-center light source)
        spherePaint.shader = RadialGradient(
            cx - orbR * 0.32f,
            cy - orbR * 0.34f,
            orbR * 1.38f,
            intArrayOf(
                Color.argb(242, (pr * 0.28f + 30).toInt(), (pg * 0.28f + 42).toInt(), (pb * 0.34f + 64).toInt()),
                Color.parseColor("#F40A1328"),
                Color.parseColor("#FA040812"),
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, orbR, spherePaint)
        spherePaint.shader = null

        // 5. Internal pseudo-3D latitude/longitude wireframe globe
        canvas.save()
        canvas.rotate(spinAngle * 0.22f, cx, cy)
        meshPaint.color = Color.argb(65, pr, pg, pb)
        val meridianSquash = 0.35f + 0.32f * absCos(spinAngle * 0.017f)
        ringRect.set(cx - orbR * 0.88f, cy - orbR * 0.88f * meridianSquash, cx + orbR * 0.88f, cy + orbR * 0.88f * meridianSquash)
        canvas.drawOval(ringRect, meshPaint)
        ringRect.set(cx - orbR * 0.88f * meridianSquash, cy - orbR * 0.88f, cx + orbR * 0.88f * meridianSquash, cy + orbR * 0.88f)
        canvas.drawOval(ringRect, meshPaint)
        canvas.restore()

        // 6. Central pulsing Jarvis energy core
        val coreR = orbR * (0.42f + 0.16f * reactiveBoost)
        corePaint.shader = RadialGradient(
            cx, cy, coreR * 1.3f,
            intArrayOf(
                Color.argb(240, 255, 255, 255),
                Color.argb(200, pr, pg, pb),
                Color.argb(90, sr, sg, sb),
                Color.argb(0, pr, pg, pb),
            ),
            floatArrayOf(0f, 0.30f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, coreR * 1.3f, corePaint)
        corePaint.shader = null

        // 7. Audio-reactive harmonic ring inside sphere when LISTENING or SPEAKING
        if (isMicActive || activeRole == ActiveAgentRole.LISTENING || isSpeaking || activeRole == ActiveAgentRole.SPEAKING) {
            drawReactiveWaveform(canvas, cx, cy, orbR * 0.72f, primary, secondary, breath)
        } else {
            // Subtle crisp pointer silhouette fused inside the energy core
            val s = orbR * 0.68f
            val sx = cx - s * 0.34f
            val sy = cy - s * 0.44f
            cursorPath.reset()
            cursorPath.moveTo(sx, sy)
            cursorPath.lineTo(sx + s * 0.08f, sy + s * 0.88f)
            cursorPath.lineTo(sx + s * 0.31f, sy + s * 0.64f)
            cursorPath.lineTo(sx + s * 0.50f, sy + s * 0.94f)
            cursorPath.lineTo(sx + s * 0.64f, sy + s * 0.86f)
            cursorPath.lineTo(sx + s * 0.45f, sy + s * 0.56f)
            cursorPath.lineTo(sx + s * 0.76f, sy + s * 0.53f)
            cursorPath.close()
            cursorPaint.color = Color.argb(235, 255, 255, 255)
            cursorPaint.setShadowLayer(4f * density, 0f, 1f * density, Color.argb(160, pr, pg, pb))
            canvas.drawPath(cursorPath, cursorPaint)
        }

        // 8. Fresnel glass rim + top-left specular crescent highlight
        rimPaint.color = Color.argb((145 + 75 * reactiveBoost).toInt().coerceIn(0, 240), pr, pg, pb)
        canvas.drawCircle(cx, cy, orbR, rimPaint)

        glossPaint.shader = LinearGradient(
            cx - orbR * 0.58f,
            cy - orbR * 0.76f,
            cx + orbR * 0.25f,
            cy + orbR * 0.05f,
            Color.argb(115, 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        ringRect.set(cx - orbR * 0.70f, cy - orbR * 0.82f, cx + orbR * 0.50f, cy - orbR * 0.14f)
        canvas.drawOval(ringRect, glossPaint)
        glossPaint.shader = null

        // 9. Front halves of 3D tilted orbital gyroscope rings (passing in front of sphere!)
        drawOrbitRing(canvas, cx, cy, orbR * 1.18f, spinAngle, tiltDeg = 28f, rxRatio = 0.36f, drawFront = true, primary, secondary)
        drawOrbitRing(canvas, cx, cy, orbR * 1.12f, -spinAngle * 1.25f + 62f, tiltDeg = -52f, rxRatio = 0.42f, drawFront = true, secondary, primary)
        if (activeRole == ActiveAgentRole.PLANNING || activeRole == ActiveAgentRole.ACTING || isSpeaking) {
            drawOrbitRing(canvas, cx, cy, orbR * 1.24f, spinAngle * 0.8f + 125f, tiltDeg = 82f, rxRatio = 0.26f, drawFront = true, secondary, primary)
        }

        // 10. Top-right status badge (DONE / ERROR / PAUSED)
        if (status == AgentRunStatus.DONE || status == AgentRunStatus.ERROR || status == AgentRunStatus.PAUSED) {
            val br = 8.5f * density
            val bx = cx + orbR * 0.74f
            val by = cy - orbR * 0.70f
            badgeBgPaint.color = primary
            canvas.drawCircle(bx, by, br, badgeBgPaint)
            glyphPath.reset()
            when (status) {
                AgentRunStatus.DONE -> {
                    glyphPath.moveTo(bx - 3.5f * density, by + 0.3f * density)
                    glyphPath.lineTo(bx - 1f * density, by + 3f * density)
                    glyphPath.lineTo(bx + 4f * density, by - 2.6f * density)
                    canvas.drawPath(glyphPath, badgeGlyphPaint)
                }
                AgentRunStatus.ERROR -> {
                    canvas.drawLine(bx, by - 3.6f * density, bx, by + 1f * density, badgeGlyphPaint)
                    canvas.drawPoint(bx, by + 3.6f * density, badgeGlyphPaint)
                }
                AgentRunStatus.PAUSED -> {
                    canvas.drawLine(bx - 2.2f * density, by - 3f * density, bx - 2.2f * density, by + 3f * density, badgeGlyphPaint)
                    canvas.drawLine(bx + 2.2f * density, by - 3f * density, bx + 2.2f * density, by + 3f * density, badgeGlyphPaint)
                }
                else -> {}
            }
        }

        // 11. Bottom-left pulsing microphone badge when continuous voice listening is active
        if (isMicActive) {
            val br = 9.0f * density
            val bx = cx - orbR * 0.74f
            val by = cy + orbR * 0.68f
            val micColor = Color.parseColor("#34D399")
            wavePaint.color = Color.argb((110 + 120 * smoothedAmplitude.coerceAtLeast(breath * 0.5f)).toInt(), 52, 211, 153)
            wavePaint.strokeWidth = 2.0f * density
            canvas.drawCircle(bx, by, br + (2.0f + 5.0f * smoothedAmplitude.coerceAtLeast(breath * 0.4f)) * density, wavePaint)

            badgeBgPaint.color = micColor
            canvas.drawCircle(bx, by, br, badgeBgPaint)

            badgeGlyphPaint.strokeWidth = 1.6f * density
            val capW = 2.1f * density
            ringRect.set(bx - capW, by - 4.0f * density, bx + capW, by + 0.4f * density)
            canvas.drawRoundRect(ringRect, capW, capW, badgeGlyphPaint)
            ringRect.set(bx - 3.6f * density, by - 1.6f * density, bx + 3.6f * density, by + 2.4f * density)
            canvas.drawArc(ringRect, 0f, 180f, false, badgeGlyphPaint)
            canvas.drawLine(bx, by + 2.4f * density, bx, by + 4.4f * density, badgeGlyphPaint)
            badgeGlyphPaint.strokeWidth = 2f * density
        }
    }

    private fun drawOrbitRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        angleDeg: Float,
        tiltDeg: Float,
        rxRatio: Float,
        drawFront: Boolean,
        colorA: Int,
        colorB: Int,
    ) {
        val ry = radius * rxRatio
        ringRect.set(cx - radius, cy - ry, cx + radius, cy + ry)
        canvas.save()
        canvas.rotate(tiltDeg, cx, cy)

        val alpha = if (drawFront) 225 else 75
        val widthPx = (if (drawFront) 2.2f else 1.2f) * density
        orbitPaint.strokeWidth = widthPx
        orbitPaint.color = Color.argb(alpha, Color.red(colorA), Color.green(colorA), Color.blue(colorA))
        val startAngle = if (drawFront) 0f else 180f
        canvas.drawArc(ringRect, startAngle, 180f, false, orbitPaint)

        // Orbiting glowing energy node along the tilted ellipse
        val nodeRad = (angleDeg * PI / 180.0)
        val isNodeFront = sin(nodeRad) >= 0.0
        if (isNodeFront == drawFront) {
            val nx = cx + (radius * cos(nodeRad)).toFloat()
            val ny = cy + (ry * sin(nodeRad)).toFloat()
            sparkPaint.color = Color.argb(if (drawFront) 250 else 120, Color.red(colorB), Color.green(colorB), Color.blue(colorB))
            canvas.drawCircle(nx, ny, (if (drawFront) 2.8f else 1.6f) * density, sparkPaint)
            if (drawFront) {
                sparkPaint.color = Color.WHITE
                canvas.drawCircle(nx, ny, 1.4f * density, sparkPaint)
            }
        }
        canvas.restore()
    }

    private fun drawReactiveWaveform(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        primary: Int,
        secondary: Int,
        breath: Float,
    ) {
        val bars = 24
        val phaseShift = spinAngle * 0.045f
        val energy = if (isSpeaking || activeRole == ActiveAgentRole.SPEAKING) {
            (0.45f + 0.4f * breath).coerceIn(0f, 1f)
        } else {
            smoothedAmplitude.coerceAtLeast(0.14f + 0.08f * breath)
        }

        wavePaint.strokeWidth = 2.0f * density
        wavePath.reset()
        for (i in 0 until bars) {
            val theta = (i.toDouble() / bars.toDouble()) * 2.0 * PI
            val harmonic = sin(theta * 3.0 + phaseShift).toFloat() * 0.5f +
                cos(theta * 5.0 - phaseShift * 1.4f).toFloat() * 0.5f
            val ampLen = (baseRadius * (0.08f + 0.30f * energy * (0.45f + 0.55f * kotlin.math.abs(harmonic))))
            val rInner = baseRadius - ampLen * 0.45f
            val rOuter = baseRadius + ampLen * 0.65f
            val x1 = cx + (rInner * cos(theta)).toFloat()
            val y1 = cy + (rInner * sin(theta)).toFloat()
            val x2 = cx + (rOuter * cos(theta)).toFloat()
            val y2 = cy + (rOuter * sin(theta)).toFloat()
            val mix = if (i % 2 == 0) primary else secondary
            wavePaint.color = Color.argb((150 + 95 * energy).toInt().coerceIn(0, 255), Color.red(mix), Color.green(mix), Color.blue(mix))
            canvas.drawLine(x1, y1, x2, y2, wavePaint)
        }
    }

    private fun absCos(rad: Float): Float = kotlin.math.abs(cos(rad))

    override fun onDetachedFromWindow() {
        frameAnimator?.cancel()
        frameAnimator = null
        super.onDetachedFromWindow()
    }
}
