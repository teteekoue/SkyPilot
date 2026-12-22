package com.example.service

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.network.OpenAiCompatibleClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class FloatingAgentService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var cursorView: CursorOverlayView
    private var bubbleView: FloatingBubbleView? = null
    private var dockView: LinearLayout? = null
    private var dockMicBtn: ImageButton? = null
    private var dockKeyboardBtn: ImageButton? = null
    private var dockClearAnnBtn: ImageButton? = null
    private var dockCloseBtn: ImageButton? = null
    private var statusHudView: LinearLayout? = null
    private var panelView: View? = null
    private var confirmView: View? = null

    private var bubbleParams: WindowManager.LayoutParams? = null
    private var dockParams: WindowManager.LayoutParams? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var confirmParams: WindowManager.LayoutParams? = null

    private var hudDot: View? = null
    private var hudBg: GradientDrawable? = null
    private var hudTitleText: TextView? = null
    private var hudLatencyBadge: TextView? = null
    private var hudDetailText: TextView? = null
    private var hudActionBtn: TextView? = null

    private var panelStatusText: TextView? = null
    private var panelThoughtText: TextView? = null
    private var panelInput: EditText? = null
    private var panelMicBtn: ImageButton? = null
    private var panelStopBtn: TextView? = null
    private var panelSendBtn: TextView? = null
    private var confirmTitleText: TextView? = null
    private var confirmReasonText: TextView? = null
    private var isPanelExpanded = false
    private var bubbleOnRightEdge = true

    private var snapAnimator: ValueAnimator? = null
    private var autoHideHudJob: Job? = null
    private var voiceRestartJob: Job? = null
    private var voiceCaptureEngine: VoiceCaptureEngine? = null
    private val sttClient by lazy { OpenAiCompatibleClient() }
    private var activeCloudVoiceConfig: ResolvedVoiceConfig? = null
    private var isTranscribingCloudAudio = false
    private var overlayHiddenForCapture = false
    private var captureRestoreWatchdogJob: Job? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var continuousVoiceDesired = false
    private var taskActiveDuringVoiceSession = false
    private var consecutiveHardVoiceErrors = 0
    private var density = 1f
    private var bubbleSizePx = 0

    override fun onCreate() {
        super.onCreate()
        density = resources.displayMetrics.density
        bubbleSizePx = (78 * density).toInt()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        voiceCaptureEngine = VoiceCaptureEngine(cacheDir, scope)
        createNotificationChannel()
        startForegroundSafely(includeMicrophone = hasMicPermission())

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        initTextToSpeech()
        setupCursorOverlay()
        setupStatusHudOverlay()
        setupBubbleOverlay()
        setupActionDockOverlay()
        setupExpandedPanel()
        setupConfirmOverlay()

        setOverlayWanted(this, true)
        AgentRuntimeBridge.onSetOverlayHiddenForCapture = { hidden ->
            setOverlayHiddenForCapture(hidden)
        }
        AgentRuntimeBridge.setOverlayActive(true)
        observeRuntimeState()
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startForegroundSafely(includeMicrophone: Boolean) {
        val notification = buildNotification(AgentRuntimeBridge.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (includeMicrophone) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            runCatching {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            }.onFailure {
                // Fallback safely to specialUse if the OS restricts microphone FGS promotion right now
                runCatching {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    )
                }.onFailure {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setOverlayHiddenForCapture(hidden: Boolean) {
        captureRestoreWatchdogJob?.cancel()
        captureRestoreWatchdogJob = null
        overlayHiddenForCapture = hidden
        if (hidden) {
            bubbleView?.alpha = 0f
            dockView?.alpha = 0f
            statusHudView?.alpha = 0f
            panelView?.alpha = 0f
            if (::cursorView.isInitialized) {
                cursorView.alpha = 0f
            }
            // Hard safety watchdog: even if a ROM hangs takeScreenshot, never stay invisible > 4s.
            captureRestoreWatchdogJob = scope.launch {
                delay(4000L)
                if (overlayHiddenForCapture) {
                    ensureOverlaysAttachedAndVisible()
                }
            }
        } else {
            restoreOverlayAlphaAndVisibility()
        }
    }

    private fun restoreOverlayAlphaAndVisibility() {
        overlayHiddenForCapture = false
        bubbleView?.let {
            it.alpha = if (isPanelExpanded) 0.9f else 1f
            it.visibility = View.VISIBLE
        }
        dockView?.let {
            it.alpha = 1f
            it.visibility = if (isPanelExpanded) View.GONE else View.VISIBLE
        }
        statusHudView?.alpha = 1f
        panelView?.alpha = 1f
        if (::cursorView.isInitialized) {
            cursorView.alpha = 1f
        }
    }

    private fun ensureOverlaysAttachedAndVisible() {
        if (!Settings.canDrawOverlays(this)) return
        // Re-attach any overlay window that the OS may have detached.
        if (!::cursorView.isInitialized) {
            setupCursorOverlay()
        } else if (!cursorView.isAttachedToWindow) {
            runCatching { windowManager.addView(cursorView, cursorView.layoutParams) }
        }
        if (statusHudView == null || hudParams == null) {
            setupStatusHudOverlay()
        } else if (statusHudView?.isAttachedToWindow == false) {
            runCatching { windowManager.addView(statusHudView, hudParams) }
        }
        if (bubbleView == null || bubbleParams == null) {
            setupBubbleOverlay()
        } else if (bubbleView?.isAttachedToWindow == false) {
            runCatching { windowManager.addView(bubbleView, bubbleParams) }
        }
        if (dockView == null || dockParams == null) {
            setupActionDockOverlay()
        } else if (dockView?.isAttachedToWindow == false) {
            runCatching { windowManager.addView(dockView, dockParams) }
        }
        if (panelView == null || panelParams == null) {
            setupExpandedPanel()
        } else if (panelView?.isAttachedToWindow == false) {
            runCatching { windowManager.addView(panelView, panelParams) }
        }
        if (confirmView == null || confirmParams == null) {
            setupConfirmOverlay()
        } else if (confirmView?.isAttachedToWindow == false) {
            runCatching { windowManager.addView(confirmView, confirmParams) }
        }
        restoreOverlayAlphaAndVisibility()
        clampBubbleInsideScreen()
        positionHudRelativeToBubble()
        AgentRuntimeBridge.setOverlayActive(true)
    }

    private fun clampBubbleInsideScreen() {
        val bp = bubbleParams ?: return
        val bv = bubbleView ?: return
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val maxX = (screenW - bubbleSizePx).coerceAtLeast(0)
        val minY = (32f * density).toInt()
        val maxY = (screenH - bubbleSizePx - (48f * density).toInt()).coerceAtLeast(minY)
        bp.x = bp.x.coerceIn(0, maxX)
        bp.y = bp.y.coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(bv, bp) }
    }

    private fun initTextToSpeech() {
        runCatching {
            textToSpeech = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = textToSpeech?.setLanguage(Locale.FRENCH)
                    ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                    textToSpeech?.setSpeechRate(1.06f)
                    textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            AgentRuntimeBridge.setSpeaking(true)
                        }

                        override fun onDone(utteranceId: String?) {
                            AgentRuntimeBridge.setSpeaking(false)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            AgentRuntimeBridge.setSpeaking(false)
                        }
                    })
                }
            }
        }
        AgentRuntimeBridge.onSpeakFeedback = { text ->
            val cleaned = text.trim()
            if (cleaned.isNotEmpty() && ttsReady) {
                textToSpeech?.speak(
                    cleaned,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "skypilot_tts_${System.currentTimeMillis()}",
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                setOverlayWanted(this, false)
                AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_TASK_ONLY -> {
                AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
                ensureOverlaysAttachedAndVisible()
            }
            ACTION_EXPAND -> {
                ensureOverlaysAttachedAndVisible()
                setPanelExpanded(true)
            }
            else -> {
                setOverlayWanted(this, true)
                startForegroundSafely(includeMicrophone = continuousVoiceDesired && hasMicPermission())
                ensureOverlaysAttachedAndVisible()
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        ensureOverlaysAttachedAndVisible()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the floating bubble alive when the user swipes SkyPilot away from Recents.
        if (isOverlayWanted(this) && Settings.canDrawOverlays(this)) {
            ensureOverlaysAttachedAndVisible()
            startForegroundSafely(includeMicrophone = false)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun setupCursorOverlay() {
        cursorView = CursorOverlayView(this)
        cursorView.applyConfig(AgentRuntimeBridge.state.value.cursorConfig)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        runCatching { windowManager.addView(cursorView, params) }
    }

    /**
     * Sleek floating status HUD pill docked beside the animated orb.
     * Automatically surfaces live thinking elapsed seconds, active action labels, and exact errors.
     */
    private fun setupStatusHudOverlay() {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pH = (12 * density).toInt()
            val pV = (8 * density).toInt()
            setPadding(pH, pV, (8 * density).toInt(), pV)
            val bg = GradientDrawable().apply {
                cornerRadius = 18 * density
                setColor(Color.parseColor("#EE0B1324"))
                setStroke((1.4f * density).toInt(), Color.parseColor("#38BDF8"))
            }
            hudBg = bg
            background = bg
            elevation = 10 * density
            visibility = View.GONE
            setOnClickListener { setPanelExpanded(!isPanelExpanded) }
        }

        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38BDF8"))
            }
        }
        hudDot = dot
        val dotSize = (8 * density).toInt()
        pill.addView(
            dot,
            LinearLayout.LayoutParams(dotSize, dotSize).apply { marginEnd = (8 * density).toInt() },
        )

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Prêt"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hudTitleText = title
        val latencyBadge = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#34D399"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding((6 * density).toInt(), (1 * density).toInt(), (6 * density).toInt(), (1 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 8 * density
                setColor(Color.parseColor("#113026"))
            }
            visibility = View.GONE
        }
        hudLatencyBadge = latencyBadge
        titleRow.addView(title)
        titleRow.addView(latencyBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = (6 * density).toInt()
        })

        val detail = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        hudDetailText = detail
        textCol.addView(titleRow)
        textCol.addView(detail)
        pill.addView(textCol)

        val actionBtn = TextView(this).apply {
            text = "■"
            setTextColor(Color.parseColor("#FB7185"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3B1320"))
            }
            contentDescription = getString(R.string.notification_action_stop)
            setOnClickListener {
                val st = AgentRuntimeBridge.state.value
                val active = isRunActive(st.status)
                when {
                    active -> {
                        AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
                        if (continuousVoiceDesired) stopContinuousVoice()
                    }
                    continuousVoiceDesired -> stopContinuousVoice()
                    else -> AgentRuntimeBridge.dismissHud()
                }
            }
        }
        hudActionBtn = actionBtn
        val btnSize = (34 * density).toInt()
        pill.addView(
            actionBtn,
            LinearLayout.LayoutParams(btnSize, btnSize).apply { marginStart = (8 * density).toInt() },
        )

        val hudWidth = (resources.displayMetrics.widthPixels - bubbleSizePx - (32f * density).toInt())
            .coerceIn((180f * density).toInt(), (268f * density).toInt())
        val params = WindowManager.LayoutParams(
            hudWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (12 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.36f).toInt()
        }

        statusHudView = pill
        hudParams = params
        runCatching { windowManager.addView(pill, params) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupBubbleOverlay() {
        val orb = FloatingBubbleView(this).apply {
            contentDescription = getString(R.string.app_name)
        }
        val params = WindowManager.LayoutParams(
            bubbleSizePx,
            bubbleSizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - bubbleSizePx - (6f * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.36f).toInt()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > 6 * density || abs(dy) > 6 * density) {
                        moved = true
                    }
                    params.x = (initialX + dx).toInt()
                        .coerceIn(0, (resources.displayMetrics.widthPixels - bubbleSizePx).coerceAtLeast(0))
                    val minY = (32f * density).toInt()
                    val maxY = (resources.displayMetrics.heightPixels - bubbleSizePx - (48f * density).toInt()).coerceAtLeast(minY)
                    params.y = (initialY + dy).toInt().coerceIn(minY, maxY)
                    runCatching { windowManager.updateViewLayout(orb, params) }
                    positionHudRelativeToBubble()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleContinuousVoice()
                    } else {
                        val screenW = resources.displayMetrics.widthPixels
                        bubbleOnRightEdge = params.x + bubbleSizePx / 2 >= screenW / 2
                        val targetX = if (bubbleOnRightEdge) {
                            (screenW - bubbleSizePx - (6f * density).toInt()).coerceAtLeast(0)
                        } else {
                            (6f * density).toInt()
                        }
                        animateBubbleSnap(orb, params, params.x, targetX)
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = orb
        bubbleParams = params
        runCatching { windowManager.addView(orb, params) }
        positionHudRelativeToBubble()
    }

    /**
     * Compact 48dp touch-target dock anchored vertically underneath the floating bubble:
     * - Mic toggle (continuous hands-free voice steering until task completion)
     * - Keyboard button (opens expanded typed prompt panel directly)
     * - Clear annotations button (shown when Skydive annotations are visible on screen)
     */
    private fun setupActionDockOverlay() {
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (4 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 26 * density
                setColor(Color.parseColor("#DC0B1324"))
                setStroke((1.2f * density).toInt(), Color.parseColor("#334155"))
            }
            elevation = 9 * density
        }

        val btnSize = (48 * density).toInt()

        val micBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_dock_mic)
            setColorFilter(Color.parseColor("#38BDF8"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0F243D"))
            }
            contentDescription = getString(R.string.cd_voice_input)
            setOnClickListener { toggleContinuousVoice() }
        }
        dockMicBtn = micBtn

        val keyboardBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_dock_keyboard)
            setColorFilter(Color.parseColor("#E2E8F0"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#162238"))
            }
            contentDescription = "Ouvrir le clavier pour écrire une instruction"
            setOnClickListener { setPanelExpanded(true, focusKeyboard = true) }
        }
        dockKeyboardBtn = keyboardBtn

        val clearAnnBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_dock_clear_ann)
            setColorFilter(Color.parseColor("#FBBF24"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2B210B"))
            }
            contentDescription = "Effacer les annotations à l'écran"
            visibility = View.GONE
            setOnClickListener { AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation) }
        }
        dockClearAnnBtn = clearAnnBtn

        val divider = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = 1 * density
                setColor(Color.parseColor("#334155"))
            }
        }

        val closeBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_dock_close)
            setColorFilter(Color.parseColor("#FB7185"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2D121D"))
            }
            contentDescription = "Fermer le menu flottant"
            setOnClickListener {
                setOverlayWanted(this@FloatingAgentService, false)
                stopContinuousVoice()
                AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
                stopSelf()
            }
        }
        dockCloseBtn = closeBtn

        dock.addView(micBtn, LinearLayout.LayoutParams(btnSize, btnSize))
        dock.addView(
            keyboardBtn,
            LinearLayout.LayoutParams(btnSize, btnSize).apply { topMargin = (6 * density).toInt() },
        )
        dock.addView(
            clearAnnBtn,
            LinearLayout.LayoutParams(btnSize, btnSize).apply { topMargin = (6 * density).toInt() },
        )
        dock.addView(
            divider,
            LinearLayout.LayoutParams((26 * density).toInt(), (1 * density).toInt().coerceAtLeast(1)).apply {
                topMargin = (7 * density).toInt()
                bottomMargin = (7 * density).toInt()
            },
        )
        dock.addView(closeBtn, LinearLayout.LayoutParams(btnSize, btnSize))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        dockView = dock
        dockParams = params
        runCatching { windowManager.addView(dock, params) }
        positionHudRelativeToBubble()
    }

    private fun animateBubbleSnap(view: View, params: WindowManager.LayoutParams, fromX: Int, toX: Int) {
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(fromX, toX).apply {
            duration = 210L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(view, params) }
                positionHudRelativeToBubble()
            }
            start()
        }
    }

    private fun positionHudRelativeToBubble() {
        val bp = bubbleParams ?: return
        val hp = hudParams
        val hv = statusHudView
        val screenW = resources.displayMetrics.widthPixels
        val gap = (6f * density).toInt()
        if (hp != null && hv != null) {
            hp.x = if (bp.x + bubbleSizePx / 2 >= screenW / 2) {
                (bp.x - hp.width - gap).coerceAtLeast((8f * density).toInt())
            } else {
                (bp.x + bubbleSizePx + gap).coerceAtMost((screenW - hp.width - (8f * density).toInt()).coerceAtLeast(0))
            }
            hp.y = (bp.y + (bubbleSizePx - (52f * density).toInt()) / 2).coerceAtLeast((36f * density).toInt())
            runCatching { windowManager.updateViewLayout(hv, hp) }
        }
        val dp = dockParams
        val dv = dockView
        if (dp != null && dv != null) {
            val dockWidthEstimate = (56 * density).toInt()
            val showClear = dockClearAnnBtn?.visibility == View.VISIBLE
            val dockHeightEstimate = ((if (showClear) 244f else 190f) * density).toInt()
            val screenH = resources.displayMetrics.heightPixels
            val bottomMargin = (28f * density).toInt()
            dp.x = (bp.x + (bubbleSizePx - dockWidthEstimate) / 2)
                .coerceIn((4f * density).toInt(), (screenW - dockWidthEstimate - (4f * density).toInt()).coerceAtLeast(0))
            val preferredBelow = bp.y + bubbleSizePx + (6f * density).toInt()
            dp.y = if (preferredBelow + dockHeightEstimate + bottomMargin <= screenH) {
                preferredBelow
            } else {
                // Flip gracefully above the orb when dragged near the bottom edge so Close stays reachable.
                (bp.y - dockHeightEstimate - (6f * density).toInt()).coerceAtLeast((36f * density).toInt())
            }
            runCatching { windowManager.updateViewLayout(dv, dp) }
        }
    }

    private fun setupExpandedPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(Color.parseColor("#F20B1324"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#38BDF8"))
            }
            elevation = 14 * density
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "SkyPilot"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val status = TextView(this).apply {
            text = "Prêt"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding((10 * density).toInt(), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        panelStatusText = status

        val openAppBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(Color.parseColor("#CBD5E1"))
            background = null
            contentDescription = getString(R.string.notification_action_open)
            setOnClickListener {
                startActivity(
                    Intent(this@FloatingAgentService, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                )
                setPanelExpanded(false)
            }
        }
        val closeBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.parseColor("#94A3B8"))
            background = null
            contentDescription = "Fermer le panneau"
            setOnClickListener { setPanelExpanded(false) }
        }
        header.addView(title)
        header.addView(status)
        header.addView(openAppBtn, LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt()))
        header.addView(closeBtn, LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt()))
        card.addView(header)

        val thought = TextView(this).apply {
            text = "Saisissez ou dictez une action à effectuer sur l'écran."
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 3
            setPadding(0, (4 * density).toInt(), 0, (10 * density).toInt())
        }
        panelThoughtText = thought
        card.addView(thought)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(this).apply {
            hint = "Nouvelle tâche ou correction…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 2
            val pH = (12 * density).toInt()
            val pV = (10 * density).toInt()
            setPadding(pH, pV, pH, pV)
            background = GradientDrawable().apply {
                cornerRadius = 14 * density
                setColor(Color.parseColor("#162238"))
                setStroke((1 * density).toInt(), Color.parseColor("#2A3B59"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        panelInput = input

        val micBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_dock_mic)
            setColorFilter(Color.parseColor("#38BDF8"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0C2B42"))
            }
            contentDescription = getString(R.string.cd_voice_input)
            setOnClickListener { toggleContinuousVoice() }
        }
        panelMicBtn = micBtn
        inputRow.addView(input)
        val micParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt()).apply {
            marginStart = (8 * density).toInt()
        }
        inputRow.addView(micBtn, micParams)
        card.addView(inputRow)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (10 * density).toInt(), 0, 0)
        }
        val stopBtn = makePillButton("Arrêter tâche", "#3B1320", "#FB7185").apply {
            setOnClickListener {
                AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
            }
        }
        panelStopBtn = stopBtn
        val sendBtn = makePillButton("Lancer", "#0284C7", "#FFFFFF").apply {
            setOnClickListener {
                val text = panelInput?.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) return@setOnClickListener
                val st = AgentRuntimeBridge.state.value.status
                if (isRunActive(st)) {
                    AgentRuntimeBridge.enqueueSteeringNote(text)
                } else {
                    AgentRuntimeBridge.setStatus(
                        AgentRunStatus.THINKING,
                        thought = "Préparation de : \"$text\"",
                        phaseLabel = "Démarrage…",
                    )
                    AgentRuntimeBridge.onStartTaskFromOverlay?.invoke(text)
                }
                panelInput?.setText("")
                setPanelExpanded(false)
            }
        }
        panelSendBtn = sendBtn

        actionsRow.addView(stopBtn)
        actionsRow.addView(
            sendBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (8 * density).toInt()
            },
        )
        card.addView(actionsRow)

        val panelWidth = (resources.displayMetrics.widthPixels - 28 * density).toInt()
            .coerceAtMost((420 * density).toInt())
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (86 * density).toInt()
        }

        panelView = card
        panelParams = params
        runCatching { windowManager.addView(card, params) }
    }

    private fun setupConfirmOverlay() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(Color.parseColor("#F51E1608"))
                setStroke((2 * density).toInt(), Color.parseColor("#FBBF24"))
            }
            elevation = 18 * density
            visibility = View.GONE
        }

        val title = TextView(this).apply {
            text = "Confirmation requise"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        confirmTitleText = title
        val reason = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, (6 * density).toInt(), 0, (12 * density).toInt())
        }
        confirmReasonText = reason

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val deny = makePillButton("Refuser", "#3B1320", "#FB7185").apply {
            setOnClickListener { AgentRuntimeBridge.resolveConfirmation(false) }
        }
        val approve = makePillButton("Autoriser", "#0A2E25", "#34D399").apply {
            setOnClickListener { AgentRuntimeBridge.resolveConfirmation(true) }
        }
        row.addView(deny)
        row.addView(
            approve,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (10 * density).toInt()
            },
        )
        box.addView(title)
        box.addView(reason)
        box.addView(row)

        val widthPx = (resources.displayMetrics.widthPixels - 36 * density).toInt()
            .coerceAtMost((390 * density).toInt())
        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (76 * density).toInt()
        }

        confirmView = box
        confirmParams = params
        runCatching { windowManager.addView(box, params) }
    }

    private fun makePillButton(label: String, bgHex: String, textHex: String): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val pH = (16 * density).toInt()
            val pV = (10 * density).toInt()
            setPadding(pH, pV, pH, pV)
            minHeight = (48 * density).toInt()
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(Color.parseColor(bgHex))
            }
            isClickable = true
            isFocusable = true
        }

    private fun setPanelExpanded(expanded: Boolean, focusKeyboard: Boolean = false) {
        isPanelExpanded = expanded
        panelView?.visibility = if (expanded) View.VISIBLE else View.GONE
        bubbleView?.alpha = if (expanded) 0.9f else 1f
        dockView?.visibility = if (expanded) View.GONE else View.VISIBLE
        if (expanded) {
            statusHudView?.visibility = View.GONE
            if (focusKeyboard) {
                panelInput?.post {
                    panelInput?.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(panelInput, 0)
                }
            }
        } else {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            panelInput?.windowToken?.let { imm?.hideSoftInputFromWindow(it, 0) }
            updateHudVisibility(AgentRuntimeBridge.state.value)
        }
    }

    private fun toggleContinuousVoice() {
        if (continuousVoiceDesired) {
            stopContinuousVoice()
        } else {
            startContinuousVoice()
        }
    }

    private fun startContinuousVoice() {
        if (!hasMicPermission()) {
            val msg = "Micro non autorisé — ouvrez SkyPilot → Réglages pour autoriser le micro, ou utilisez le clavier."
            AgentRuntimeBridge.setStatus(
                AgentRuntimeBridge.state.value.status,
                thought = msg,
                phaseLabel = "Permission micro requise",
            )
            panelThoughtText?.text = msg
            setPanelExpanded(true, focusKeyboard = true)
            return
        }

        // Promote foreground service with microphone type on Android 14+ when granted
        startForegroundSafely(includeMicrophone = true)

        continuousVoiceDesired = true
        consecutiveHardVoiceErrors = 0
        val currentStatus = AgentRuntimeBridge.state.value.status
        taskActiveDuringVoiceSession = isRunActive(currentStatus)
        AgentRuntimeBridge.setContinuousVoiceActive(true)
        AgentRuntimeBridge.setLiveVoiceTranscript("")

        scope.launch {
            val voiceCfg = runCatching {
                AgentRuntimeBridge.onResolveVoiceConfig?.invoke()
            }.getOrNull() ?: ResolvedVoiceConfig(useCloudStt = false)
            if (!continuousVoiceDesired) return@launch

            if (voiceCfg.useCloudStt && voiceCfg.baseUrl.isNotBlank() && voiceCfg.model.isNotBlank()) {
                activeCloudVoiceConfig = voiceCfg
                startCloudWhisperCapture(voiceCfg)
            } else {
                activeCloudVoiceConfig = null
                startLocalSpeechFallback()
            }
        }
    }

    private fun startCloudWhisperCapture(cfg: ResolvedVoiceConfig) {
        val engine = voiceCaptureEngine ?: run {
            startLocalSpeechFallback()
            return
        }
        panelThoughtText?.text = "Micro ${cfg.model.substringAfterLast('/')} actif — parlez à tout moment."
        engine.startContinuousCapture(
            isTtsSpeaking = { AgentRuntimeBridge.state.value.isSpeaking },
            onAmplitude = { amp ->
                AgentRuntimeBridge.setVoiceAmplitude(amp)
                bubbleView?.post { bubbleView?.setVoiceAmplitude(amp) }
            },
            onUtteranceReady = { wavFile ->
                scope.launch {
                    transcribeAndDeliverWav(wavFile, cfg)
                }
            },
            onStatusChanged = { statusMsg ->
                scope.launch(Dispatchers.Main.immediate) {
                    if (continuousVoiceDesired && !isTranscribingCloudAudio) {
                        panelThoughtText?.text = statusMsg
                    }
                }
            },
            onFatalError = { errMsg ->
                scope.launch(Dispatchers.Main.immediate) {
                    if (!continuousVoiceDesired) return@launch
                    // Fallback gracefully to local SpeechRecognizer if AudioRecord failed
                    panelThoughtText?.text = "$errMsg — bascule sur reconnaissance locale…"
                    startLocalSpeechFallback()
                }
            },
        )
    }

    private suspend fun transcribeAndDeliverWav(wavFile: java.io.File, cfg: ResolvedVoiceConfig) {
        isTranscribingCloudAudio = true
        try {
            AgentRuntimeBridge.setLiveVoiceTranscript("Transcription…")
            val result = sttClient.transcribeAudio(
                baseUrl = cfg.baseUrl,
                apiKey = cfg.apiKey,
                model = cfg.model,
                audioFile = wavFile,
                language = "fr",
            )
            result.fold(
                onSuccess = { text ->
                    consecutiveHardVoiceErrors = 0
                    AgentRuntimeBridge.setLiveVoiceTranscript("")
                    if (text.isNotBlank()) {
                        handleContinuousSpokenUtterance(text)
                    }
                },
                onFailure = { err ->
                    AgentRuntimeBridge.setLiveVoiceTranscript("")
                    consecutiveHardVoiceErrors += 1
                    val reason = err.message ?: "Erreur STT"
                    panelThoughtText?.text = "Whisper : $reason"
                    if (consecutiveHardVoiceErrors >= 3 && continuousVoiceDesired) {
                        voiceCaptureEngine?.stop()
                        panelThoughtText?.text = "Whisper indisponible ($reason) — bascule micro local…"
                        startLocalSpeechFallback()
                    }
                },
            )
        } finally {
            isTranscribingCloudAudio = false
            runCatching { wavFile.delete() }
        }
    }

    private fun startLocalSpeechFallback() {
        if (!continuousVoiceDesired) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            val msg = "Reconnaissance locale indisponible — configurez Groq Whisper (3 · Voix) ou utilisez le clavier."
            stopContinuousVoice()
            panelThoughtText?.text = msg
            AgentRuntimeBridge.setStatus(
                AgentRuntimeBridge.state.value.status,
                thought = msg,
                phaseLabel = "Voix indisponible",
            )
            setPanelExpanded(true, focusKeyboard = true)
            return
        }
        startSingleListeningTurn()
    }

    private fun stopContinuousVoice() {
        continuousVoiceDesired = false
        taskActiveDuringVoiceSession = false
        consecutiveHardVoiceErrors = 0
        activeCloudVoiceConfig = null
        voiceRestartJob?.cancel()
        voiceRestartJob = null
        voiceCaptureEngine?.stop()
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
        AgentRuntimeBridge.setVoiceAmplitude(0f)
        bubbleView?.setVoiceAmplitude(0f)
        AgentRuntimeBridge.setContinuousVoiceActive(false)
        // Demote cleanly back to specialUse FGS on Android 14+ when microphone is no longer recording
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForegroundSafely(includeMicrophone = false)
        }
    }

    private fun scheduleVoiceRestart(delayMs: Long) {
        if (!continuousVoiceDesired) return
        voiceRestartJob?.cancel()
        voiceRestartJob = scope.launch {
            delay(delayMs)
            if (continuousVoiceDesired && activeCloudVoiceConfig == null) {
                startSingleListeningTurn()
            }
        }
    }

    private fun speechErrorToFrench(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Erreur d'enregistrement audio"
        SpeechRecognizer.ERROR_CLIENT -> "Erreur client vocal"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permission micro manquante"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Réseau requis pour la dictée locale"
        SpeechRecognizer.ERROR_NO_MATCH -> "Aucune parole détectée"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Micro occupé"
        SpeechRecognizer.ERROR_SERVER -> "Service vocal indisponible"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Silence détecté"
        else -> "Erreur micro (code $error)"
    }

    private fun startSingleListeningTurn() {
        if (!continuousVoiceDesired) return
        runCatching {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        panelThoughtText?.text = "Micro local actif — parlez à tout moment."
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        val norm = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                        AgentRuntimeBridge.setVoiceAmplitude(norm)
                        bubbleView?.setVoiceAmplitude(norm)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        AgentRuntimeBridge.setVoiceAmplitude(0f)
                        bubbleView?.setVoiceAmplitude(0f)
                    }

                    override fun onError(error: Int) {
                        AgentRuntimeBridge.setLiveVoiceTranscript("")
                        when (error) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                stopContinuousVoice()
                                panelThoughtText?.text = "Permission micro manquante — utilisez le clavier."
                                setPanelExpanded(true, focusKeyboard = true)
                            }
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                                scheduleVoiceRestart(260L)
                            }
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                                scheduleVoiceRestart(550L)
                            }
                            else -> {
                                consecutiveHardVoiceErrors += 1
                                val errLabel = speechErrorToFrench(error)
                                if (consecutiveHardVoiceErrors >= 5) {
                                    stopContinuousVoice()
                                    val msg = "$errLabel — utilisez le clavier ou configurez Groq Whisper."
                                    panelThoughtText?.text = msg
                                    AgentRuntimeBridge.setStatus(
                                        AgentRuntimeBridge.state.value.status,
                                        thought = msg,
                                        phaseLabel = "Micro arrêté",
                                    )
                                } else {
                                    panelThoughtText?.text = "$errLabel — nouvel essai…"
                                    scheduleVoiceRestart(650L)
                                }
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        consecutiveHardVoiceErrors = 0
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        AgentRuntimeBridge.setLiveVoiceTranscript("")
                        if (spoken.isNotEmpty()) {
                            handleContinuousSpokenUtterance(spoken)
                        }
                        if (continuousVoiceDesired && activeCloudVoiceConfig == null) {
                            scheduleVoiceRestart(240L)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            AgentRuntimeBridge.setLiveVoiceTranscript(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.FRENCH.toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                startListening(intent)
            }
        }.onFailure {
            stopContinuousVoice()
            panelThoughtText?.text = "Impossible de démarrer le micro — utilisez le clavier."
        }
    }

    private fun handleContinuousSpokenUtterance(spoken: String) {
        val st = AgentRuntimeBridge.state.value.status
        if (isRunActive(st)) {
            taskActiveDuringVoiceSession = true
            AgentRuntimeBridge.enqueueSteeringNote(spoken)
            panelThoughtText?.text = "Transmis en direct : \"$spoken\""
        } else {
            taskActiveDuringVoiceSession = true
            AgentRuntimeBridge.setStatus(
                AgentRunStatus.THINKING,
                thought = "Consigne vocale : \"$spoken\"",
                phaseLabel = "Démarrage…",
            )
            panelThoughtText?.text = "Lancement : \"$spoken\""
            AgentRuntimeBridge.onStartTaskFromOverlay?.invoke(spoken)
        }
    }

    private fun isRunActive(status: AgentRunStatus): Boolean =
        status == AgentRunStatus.THINKING ||
            status == AgentRunStatus.ACTING ||
            status == AgentRunStatus.PAUSED ||
            status == AgentRunStatus.WAITING_CONFIRM

    private fun observeRuntimeState() {
        scope.launch {
            AgentRuntimeBridge.cursorCommands.collect { command ->
                if (::cursorView.isInitialized) {
                    cursorView.handleCommand(command)
                }
            }
        }
        scope.launch {
            AgentRuntimeBridge.state.collectLatest { st ->
                if (::cursorView.isInitialized) {
                    cursorView.applyConfig(st.cursorConfig)
                }

                // Auto-stop continuous listening when a task that was started finishes,
                // and ALWAYS guarantee the floating bubble remains attached & visible!
                val isActive = isRunActive(st.status)
                if (isActive && continuousVoiceDesired) {
                    taskActiveDuringVoiceSession = true
                } else if (!isActive &&
                    (st.status == AgentRunStatus.DONE || st.status == AgentRunStatus.STOPPED || st.status == AgentRunStatus.ERROR)
                ) {
                    if (taskActiveDuringVoiceSession && continuousVoiceDesired) {
                        stopContinuousVoice()
                    }
                    ensureOverlaysAttachedAndVisible()
                }

                val accent = st.cursorConfig.colorPreset.hex.toInt()
                val micActive = st.isContinuousVoiceActive
                bubbleView?.updateState(
                    newStatus = st.status,
                    accentHex = accent,
                    micActive = micActive,
                    role = st.activeRole,
                    speaking = st.isSpeaking,
                )

                // Style dock buttons
                (dockMicBtn?.background as? GradientDrawable)?.setColor(
                    if (micActive) Color.parseColor("#0D3B2D") else Color.parseColor("#0F243D")
                )
                dockMicBtn?.setColorFilter(
                    if (micActive) Color.parseColor("#34D399") else Color.parseColor("#38BDF8")
                )
                (panelMicBtn?.background as? GradientDrawable)?.setColor(
                    if (micActive) Color.parseColor("#0D3B2D") else Color.parseColor("#0C2B42")
                )
                panelMicBtn?.setColorFilter(
                    if (micActive) Color.parseColor("#34D399") else Color.parseColor("#38BDF8")
                )
                dockClearAnnBtn?.visibility = if (st.hasVisibleAnnotations) View.VISIBLE else View.GONE

                val stateColor = when {
                    micActive && !isActive -> Color.parseColor("#34D399")
                    st.status == AgentRunStatus.WAITING_CONFIRM -> Color.parseColor("#FBBF24")
                    st.status == AgentRunStatus.DONE -> Color.parseColor("#34D399")
                    st.status == AgentRunStatus.ERROR -> Color.parseColor("#FB7185")
                    st.status == AgentRunStatus.PAUSED -> Color.parseColor("#94A3B8")
                    st.isSpeaking || st.activeRole == ActiveAgentRole.SPEAKING -> Color.parseColor("#60A5FA")
                    st.activeRole == ActiveAgentRole.PLANNING -> Color.parseColor("#A78BFA")
                    else -> accent
                }

                // Update HUD capsule content
                hudBg?.setStroke((1.4f * density).toInt(), stateColor)
                (hudDot?.background as? GradientDrawable)?.setColor(stateColor)
                hudTitleText?.text = when {
                    st.isSpeaking -> "Parole · SkyPilot"
                    micActive && !isActive -> "Micro actif · parlez…"
                    micActive && isActive -> "${st.phaseLabel.ifBlank { st.activeRole.badge }} · 🎙"
                    else -> st.phaseLabel.ifBlank { st.status.label }
                }
                hudTitleText?.setTextColor(stateColor)

                val latency = st.lastLatencyMs
                if (latency != null && latency > 0L) {
                    hudLatencyBadge?.text = "${latency} ms"
                    hudLatencyBadge?.visibility = View.VISIBLE
                } else {
                    hudLatencyBadge?.visibility = View.GONE
                }

                val detail = when {
                    st.liveVoiceTranscript.isNotBlank() -> "Vous : « ${st.liveVoiceTranscript} »"
                    st.errorMessage != null -> st.errorMessage
                    st.lastThought.isNotBlank() -> st.lastThought
                    st.lastActionLabel.isNotBlank() -> st.lastActionLabel
                    micActive -> "Toutes vos phrases sont transmises en direct."
                    else -> ""
                }
                hudDetailText?.text = detail
                hudDetailText?.setTextColor(
                    if (st.liveVoiceTranscript.isNotBlank()) Color.parseColor("#6EE7B7")
                    else Color.parseColor("#CBD5E1")
                )
                hudDetailText?.visibility = if (detail.isNotBlank()) View.VISIBLE else View.GONE

                hudActionBtn?.text = if (isActive || micActive) "■" else "×"
                hudActionBtn?.setTextColor(if (isActive || micActive) Color.parseColor("#FB7185") else Color.parseColor("#CBD5E1"))
                val rawBg = hudActionBtn?.background
                val circleDrawable = (rawBg as? android.graphics.drawable.InsetDrawable)?.drawable as? GradientDrawable
                    ?: rawBg as? GradientDrawable
                circleDrawable?.setColor(
                    if (isActive || micActive) Color.parseColor("#3B1320") else Color.parseColor("#1E293B")
                )

                positionHudRelativeToBubble()
                updateHudVisibility(st)

                // Update expanded panel
                panelStatusText?.text = st.phaseLabel.ifBlank { st.status.label }
                panelStatusText?.setTextColor(stateColor)
                if (detail.isNotBlank()) {
                    panelThoughtText?.text = detail
                }
                panelStopBtn?.visibility = if (isActive) View.VISIBLE else View.GONE
                panelSendBtn?.text = if (isActive) "Guider" else "Lancer"
                panelInput?.hint = if (isActive) {
                    "Écrire une instruction en direct…"
                } else {
                    "Que doit faire l'agent ?"
                }
                if (!overlayHiddenForCapture) {
                    bubbleView?.visibility = View.VISIBLE
                    dockView?.visibility = if (isPanelExpanded) View.GONE else View.VISIBLE
                }

                // Guardrail confirmation dialog
                val pending = st.pendingConfirmation
                if (pending != null) {
                    confirmTitleText?.text = "Autoriser « ${pending.label} » ?"
                    confirmReasonText?.text = pending.reason
                    confirmView?.visibility = View.VISIBLE
                } else {
                    confirmView?.visibility = View.GONE
                }

                runCatching {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(st))
                }
            }
        }
    }

    private fun updateHudVisibility(st: AgentRuntimeState) {
        autoHideHudJob?.cancel()
        val hud = statusHudView ?: return
        if (isPanelExpanded) {
            hud.visibility = View.GONE
            return
        }
        if (st.isContinuousVoiceActive) {
            hud.visibility = View.VISIBLE
            return
        }
        if (st.hudDismissed || st.status == AgentRunStatus.IDLE) {
            hud.visibility = View.GONE
            return
        }
        hud.visibility = View.VISIBLE
        if (st.status == AgentRunStatus.DONE || st.status == AgentRunStatus.STOPPED) {
            autoHideHudJob = scope.launch {
                delay(4500L)
                if (!AgentRuntimeBridge.state.value.isContinuousVoiceActive) {
                    hud.visibility = View.GONE
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(st: AgentRuntimeState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingAgentService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val running = st.status == AgentRunStatus.THINKING || st.status == AgentRunStatus.ACTING
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skypilot)
            .setContentTitle(
                if (running) getString(R.string.notification_title_running)
                else getString(R.string.notification_title_idle),
            )
            .setContentText(
                st.phaseLabel.ifBlank {
                    if (running && st.lastActionLabel.isNotBlank()) st.lastActionLabel
                    else st.status.label
                },
            )
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notification_action_stop),
                stopIntent,
            )
            .build()
    }

    override fun onDestroy() {
        stopContinuousVoice()
        AgentRuntimeBridge.onSetOverlayHiddenForCapture = null
        AgentRuntimeBridge.onSpeakFeedback = null
        AgentRuntimeBridge.setSpeaking(false)
        runCatching {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        }
        textToSpeech = null
        AgentRuntimeBridge.setOverlayActive(false)
        snapAnimator?.cancel()
        autoHideHudJob?.cancel()
        scope.cancel()
        if (::cursorView.isInitialized) runCatching { windowManager.removeView(cursorView) }
        statusHudView?.let { runCatching { windowManager.removeView(it) } }
        dockView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        panelView?.let { runCatching { windowManager.removeView(it) } }
        confirmView?.let { runCatching { windowManager.removeView(it) } }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "skypilot_overlay_channel"
        const val NOTIFICATION_ID = 4102
        const val ACTION_STOP = "com.example.action.STOP_OVERLAY"
        const val ACTION_STOP_TASK_ONLY = "com.example.action.STOP_TASK"
        const val ACTION_EXPAND = "com.example.action.EXPAND_PANEL"

        fun setOverlayWanted(context: Context, wanted: Boolean) {
            context.applicationContext
                .getSharedPreferences(PREFS_SERVICE_STATE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OVERLAY_WANTED, wanted)
                .apply()
        }

        fun isOverlayWanted(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_SERVICE_STATE, Context.MODE_PRIVATE)
                .getBoolean(KEY_OVERLAY_WANTED, false)

        private const val PREFS_SERVICE_STATE = "skypilot_service_state"
        private const val KEY_OVERLAY_WANTED = "overlay_wanted"

        fun start(context: Context) {
            setOverlayWanted(context, true)
            val intent = Intent(context, FloatingAgentService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            setOverlayWanted(context, false)
            runCatching {
                context.stopService(Intent(context, FloatingAgentService::class.java))
            }
        }
    }
}
