package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.agent.ShapeGeometry
import com.example.data.model.ScreenElement
import com.example.data.model.ScreenSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class SkyPilotAccessibilityService : AccessibilityService() {

    private var cachedAppNames: List<String> = emptyList()
    private var cachedAppNamesTimestampMs: Long = 0L
    @Volatile
    private var lastEventPackage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        AgentRuntimeBridge.attachAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg.isNotBlank() && pkg != packageName && !pkg.startsWith("com.android.systemui")) {
                lastEventPackage = pkg
            }
        }
    }

    override fun onInterrupt() {
        // Do NOT detach or kill the service on transient system interrupts.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AgentRuntimeBridge.detachAccessibilityService()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AgentRuntimeBridge.detachAccessibilityService()
        super.onDestroy()
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
        }
    }

    suspend fun captureSnapshot(
        includeScreenshot: Boolean,
        includeInstalledApps: Boolean = true,
        drawCalibrationGrid: Boolean = true,
    ): ScreenSnapshot {
        val (widthPx, heightPx) = getScreenDimensions()
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val packageName = root?.packageName?.toString().orEmpty()
            .ifBlank { lastEventPackage }
            .ifBlank { "inconnu" }
        val elements = mutableListOf<ScreenElement>()
        if (root != null) {
            collectNodes(root, widthPx, heightPx, elements, maxElements = 120)
            recycleNodeCompat(root)
        }
        val screenshotResult = if (includeScreenshot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            withTimeoutOrNull(3500L) { takeScreenshotBase64WithRetry(drawCalibrationGrid) }
                ?: ScreenshotOutcome(null, "Délai de capture dépassé.")
        } else {
            ScreenshotOutcome(null, null)
        }
        val apps = if (includeInstalledApps) {
            runCatching { listLaunchableAppNames() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return ScreenSnapshot(
            widthPx = widthPx,
            heightPx = heightPx,
            packageName = packageName,
            elements = elements,
            screenshotBase64Jpeg = screenshotResult.base64,
            installedApps = apps,
            screenshotError = screenshotResult.errorMessage,
            hasCalibrationGrid = screenshotResult.base64 != null && drawCalibrationGrid,
        )
    }

    private data class ScreenshotOutcome(
        val base64: String?,
        val errorMessage: String?,
    )

    fun listLaunchableAppNames(forceRefresh: Boolean = false): List<String> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedAppNames.isNotEmpty() && (now - cachedAppNamesTimestampMs) < APP_CACHE_TTL_MS) {
            return cachedAppNames
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = packageManager.queryIntentActivities(intent, 0)
        val names = resolved.mapNotNull { info ->
            info.loadLabel(packageManager).toString().trim().takeIf { it.isNotEmpty() }
        }.distinct().sorted()
        cachedAppNames = names
        cachedAppNamesTimestampMs = now
        return names
    }

    fun launchAppByName(rawQuery: String): Boolean {
        val query = normalizeText(rawQuery)
        if (query.isEmpty()) return false

        // Common system shortcuts for instant French/English reliability
        if (query in setOf("parametres", "settings", "reglages", "configuration")) {
            val ok = runCatching {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = packageManager.queryIntentActivities(launcherIntent, 0)
        val matched = candidates.firstOrNull {
            normalizeText(it.loadLabel(packageManager).toString()) == query
        } ?: candidates.firstOrNull {
            val pkg = normalizeText(it.activityInfo.packageName)
            val label = normalizeText(it.loadLabel(packageManager).toString())
            label.startsWith(query) || label.contains(query) || pkg.contains(query)
        } ?: candidates.firstOrNull {
            val label = normalizeText(it.loadLabel(packageManager).toString())
            label.length >= 3 && query.contains(label)
        }

        val targetPackage = matched?.activityInfo?.packageName
        if (targetPackage != null) {
            val launch = packageManager.getLaunchIntentForPackage(targetPackage)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            if (launch != null) {
                return runCatching { startActivity(launch) }.isSuccess
            }
        }
        return false
    }

    private fun normalizeText(value: String): String {
        val normalized = Normalizer.normalize(value.trim().lowercase(), Normalizer.Form.NFD)
        return normalized.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        screenW: Int,
        screenH: Int,
        out: MutableList<ScreenElement>,
        maxElements: Int,
    ) {
        if (node == null || out.size >= maxElements) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString()?.trim().orEmpty().take(70)
        val desc = node.contentDescription?.toString()?.trim().orEmpty().take(70)
        val interactive = node.isClickable || node.isEditable || node.isScrollable ||
            node.isLongClickable || text.isNotEmpty() || desc.isNotEmpty()
        val visible = rect.width() > 8 && rect.height() > 8 &&
            rect.right > 0 && rect.bottom > 0 && rect.left < screenW && rect.top < screenH

        if (interactive && visible && node.isVisibleToUser) {
            val cx = ((rect.exactCenterX() / screenW) * 1000f).roundToInt().coerceIn(0, 1000)
            val cy = ((rect.exactCenterY() / screenH) * 1000f).roundToInt().coerceIn(0, 1000)
            val x1 = ((rect.left.toFloat() / screenW) * 1000f).roundToInt().coerceIn(0, 1000)
            val y1 = ((rect.top.toFloat() / screenH) * 1000f).roundToInt().coerceIn(0, 1000)
            val x2 = ((rect.right.toFloat() / screenW) * 1000f).roundToInt().coerceIn(0, 1000)
            val y2 = ((rect.bottom.toFloat() / screenH) * 1000f).roundToInt().coerceIn(0, 1000)
            val simpleRole = node.className?.toString()?.substringAfterLast('.').orEmpty()
                .ifBlank { "View" }
            out.add(
                ScreenElement(
                    id = out.size + 1,
                    role = simpleRole,
                    text = text,
                    contentDesc = desc,
                    centerXNorm = cx,
                    centerYNorm = cy,
                    boundsNorm = listOf(x1, y1, x2, y2),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                )
            )
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= maxElements) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectNodes(child, screenW, screenH, out, maxElements)
            recycleNodeCompat(child)
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleNodeCompat(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            runCatching { node.recycle() }
        }
    }

    private suspend fun takeScreenshotBase64WithRetry(drawCalibrationGrid: Boolean): ScreenshotOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ScreenshotOutcome(null, "Capture d'écran non supportée sur cette version Android.")
        }
        var lastErrorCode: Int? = null
        // Temporarily hide SkyPilot's own overlay/orb so the model never clicks its own controls.
        withContext(Dispatchers.Main.immediate) {
            AgentRuntimeBridge.onSetOverlayHiddenForCapture?.invoke(true)
        }
        val softBitmap = try {
            delay(38L)
            var captured: Bitmap? = null
            for (attempt in 0 until 2) {
                val pair = captureRawBitmapOnce()
                if (pair.first != null) {
                    captured = pair.first
                    lastErrorCode = null
                    break
                }
                lastErrorCode = pair.second
                if (pair.second == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt == 0) {
                    delay(300L)
                    continue
                }
                break
            }
            captured
        } finally {
            // CRITICAL: NonCancellable ensures the overlay is ALWAYS restored even if
            // withTimeoutOrNull cancels takeScreenshotBase64WithRetry mid-flight!
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                AgentRuntimeBridge.onSetOverlayHiddenForCapture?.invoke(false)
            }
        } ?: return ScreenshotOutcome(
            base64 = null,
            errorMessage = when (lastErrorCode) {
                ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                    "Écran protégé (FLAG_SECURE : banque, mot de passe ou navigation privée). Utilisez uniquement la structure UI."
                ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                    "Capture temporairement limitée par Android (réessaie juste après)."
                null -> "Capture indisponible."
                else -> "Échec capture d'écran (code Android $lastErrorCode)."
            },
        )

        return withContext(Dispatchers.Default) {
            val encoded = runCatching {
                val maxDim = 1024f
                val ratio = (maxDim / maxOf(softBitmap.width, softBitmap.height)).coerceAtMost(1f)
                val scaled = if (ratio < 1f) {
                    Bitmap.createScaledBitmap(
                        softBitmap,
                        (softBitmap.width * ratio).roundToInt().coerceAtLeast(1),
                        (softBitmap.height * ratio).roundToInt().coerceAtLeast(1),
                        true,
                    ).also { softBitmap.recycle() }
                } else {
                    softBitmap
                }
                val annotated = if (drawCalibrationGrid) {
                    ShapeGeometry.drawCalibrationGrid(scaled).also {
                        if (it !== scaled) scaled.recycle()
                    }
                } else {
                    scaled
                }
                val stream = ByteArrayOutputStream()
                annotated.compress(Bitmap.CompressFormat.JPEG, 72, stream)
                annotated.recycle()
                Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
            ScreenshotOutcome(
                base64 = encoded,
                errorMessage = if (encoded == null) "Impossible d'encoder la capture d'écran." else null,
            )
        }
    }

    private suspend fun captureRawBitmapOnce(): Pair<Bitmap?, Int?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null to null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshotResult: ScreenshotResult) {
                            val copied = runCatching {
                                val buffer = screenshotResult.hardwareBuffer
                                val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshotResult.colorSpace)
                                val soft = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                buffer.close()
                                wrapped?.recycle()
                                soft
                            }.getOrNull()
                            if (cont.isActive) cont.resume(copied to null)
                            else copied?.recycle()
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null to errorCode)
                        }
                    },
                )
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null to -1)
            }
        }
    }

    suspend fun performTap(xPx: Float, yPx: Float, durationMs: Long = 38L): Boolean {
        val path = Path().apply { moveTo(xPx.coerceAtLeast(1f), yPx.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(12L, 1200L))
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDoubleTap(xPx: Float, yPx: Float): Boolean {
        val first = performTap(xPx, yPx, 36L)
        kotlinx.coroutines.delay(55L)
        val second = performTap(xPx, yPx, 36L)
        return first && second
    }

    suspend fun performLongPress(xPx: Float, yPx: Float): Boolean =
        performTap(xPx, yPx, durationMs = 600L)

    /**
     * Executes high-frequency real touch taps directly on screen without LLM round-trips.
     * Batches staggered strokes inside GestureDescription (up to device maxStrokeCount) to hit 15-25+ CPS.
     * Falls back seamlessly to sequential fast taps if a device rejects staggered strokes.
     */
    suspend fun performRapidTap(
        xPx: Float,
        yPx: Float,
        targetCount: Int? = null,
        durationMs: Long? = null,
        intervalMs: Long? = null,
        onBatchProgress: ((Int) -> Unit)? = null,
    ): Int {
        val safeX = xPx.coerceAtLeast(1f)
        val safeY = yPx.coerceAtLeast(1f)
        val maxDuration = (durationMs ?: if (targetCount == null) 5000L else 15_000L).coerceIn(200L, 15_000L)
        val maxTaps = (targetCount ?: 400).coerceIn(1, 500)
        val tapPeriodMs = (intervalMs ?: 42L).coerceIn(28L, 1000L)
        val holdMs = (tapPeriodMs / 2L).coerceIn(14L, 28L)
        val maxBatch = runCatching { GestureDescription.getMaxStrokeCount().coerceIn(1, 10) }.getOrDefault(8)

        val startAt = System.currentTimeMillis()
        var completed = 0
        var useStaggeredBatch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && maxBatch >= 2

        while (completed < maxTaps && (System.currentTimeMillis() - startAt) < maxDuration) {
            if (!kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                    ctx[kotlinx.coroutines.Job]?.isActive != false
                }
            ) break

            val remainingCount = maxTaps - completed
            val remainingTimeMs = (maxDuration - (System.currentTimeMillis() - startAt)).coerceAtLeast(tapPeriodMs)
            val timeBoundBatch = (remainingTimeMs / tapPeriodMs).toInt().coerceAtLeast(1)
            val batchSize = if (useStaggeredBatch) minOf(maxBatch, remainingCount, timeBoundBatch) else 1

            val ok = if (batchSize > 1) {
                val builder = GestureDescription.Builder()
                for (i in 0 until batchSize) {
                    val path = Path().apply { moveTo(safeX, safeY) }
                    val strokeStart = i * tapPeriodMs
                    builder.addStroke(GestureDescription.StrokeDescription(path, strokeStart, holdMs))
                }
                dispatchGestureAwait(builder.build())
            } else {
                performTap(safeX, safeY, holdMs)
            }

            if (ok) {
                completed += batchSize
                onBatchProgress?.invoke(completed)
                if (batchSize == 1 && tapPeriodMs > holdMs) {
                    kotlinx.coroutines.delay((tapPeriodMs - holdMs).coerceAtLeast(6L))
                }
            } else if (batchSize > 1) {
                // Device rejected staggered strokes — drop smoothly to sequential ultra-fast taps
                useStaggeredBatch = false
            } else {
                break
            }
        }
        return completed
    }

    suspend fun performDrawPath(
        pointsPx: List<Pair<Float, Float>>,
        durationMs: Long? = null,
    ): Boolean {
        val (w, h) = getScreenDimensions()
        val maxX = (w - 2f).coerceAtLeast(2f)
        val maxY = (h - 2f).coerceAtLeast(2f)
        val clamped = pointsPx.map { (x, y) ->
            x.coerceIn(2f, maxX) to y.coerceIn(2f, maxY)
        }
        val cleaned = ShapeGeometry.filterDuplicatePoints(clamped)
        if (cleaned.size < 2) return false
        val path = Path()
        val exactPolyline = cleaned.size == 2 || ShapeGeometry.shouldUseExactPolyline(cleaned)
        if (exactPolyline) {
            val densified = ShapeGeometry.densifyPolyline(cleaned, maxSegmentPx = 26f)
            val first = densified.first()
            path.moveTo(first.first, first.second)
            for (i in 1 until densified.size) {
                val pt = densified[i]
                path.lineTo(pt.first, pt.second)
            }
        } else {
            val first = cleaned.first()
            path.moveTo(first.first, first.second)
            for (i in 1 until cleaned.size - 1) {
                val curr = cleaned[i]
                val next = cleaned[i + 1]
                val mx = (curr.first + next.first) / 2f
                val my = (curr.second + next.second) / 2f
                path.quadTo(curr.first, curr.second, mx, my)
            }
            val last = cleaned.last()
            path.lineTo(last.first, last.second)
        }
        val optimalDuration = ShapeGeometry.computeOptimalStrokeDurationMs(cleaned, durationMs)
        val stroke = GestureDescription.StrokeDescription(path, 0L, optimalDuration)
        return dispatchGestureAwait(
            GestureDescription.Builder().addStroke(stroke).build(),
            timeoutMs = optimalDuration + 2000L,
        )
    }

    suspend fun performDrawStrokes(
        strokesPx: List<List<Pair<Float, Float>>>,
        perStrokeDurationMs: Long? = null,
        onStrokeStart: ((List<Pair<Float, Float>>) -> Unit)? = null,
    ): Int {
        var drawn = 0
        for ((idx, rawStroke) in strokesPx.withIndex()) {
            val stroke = ShapeGeometry.filterDuplicatePoints(rawStroke)
            if (stroke.size < 2) continue
            onStrokeStart?.invoke(stroke)
            val ok = performDrawPath(stroke, perStrokeDurationMs)
            if (!ok) break
            drawn += 1
            if (idx < strokesPx.lastIndex) {
                delay(45L)
            }
        }
        return drawn
    }

    suspend fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L,
    ): Boolean {
        val path = Path().apply {
            moveTo(startX.coerceAtLeast(1f), startY.coerceAtLeast(1f))
            lineTo(endX.coerceAtLeast(1f), endY.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 1200L))
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performTypeText(text: String, submit: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var typed = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        if (!typed) {
            // Fallback via clipboard paste while preserving the user's previous clipboard
            typed = runCatching {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val previousClip = runCatching { clipboard.primaryClip }.getOrNull()
                clipboard.setPrimaryClip(ClipData.newPlainText("SkyPilot", text))
                val pasted = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (previousClip != null) {
                    runCatching { clipboard.setPrimaryClip(previousClip) }
                }
                pasted
            }.getOrDefault(false)
        }

        if (typed && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
        return typed
    }

    fun performNavBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performNavHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performNavRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val hit = findFirstEditable(node.getChild(i))
            if (hit != null) return hit
        }
        return null
    }

    private suspend fun dispatchGestureAwait(
        gesture: GestureDescription,
        timeoutMs: Long = 3500L,
    ): Boolean = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val dispatched = runCatching {
                dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
            }.getOrDefault(false)
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
    } ?: false

    companion object {
        private const val APP_CACHE_TTL_MS = 30_000L

        /**
         * Returns true when SkyPilotAccessibilityService is enabled in Android System Settings,
         * even if the OS momentarily unbound/killed its process.
         */
        fun isEnabledInSettings(context: Context): Boolean {
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            }.getOrNull().orEmpty()
            if (enabledServices.isBlank()) return false
            val target = "${context.packageName}/${SkyPilotAccessibilityService::class.java.name}"
            val shortTarget = "${context.packageName}/.service.SkyPilotAccessibilityService"
            return enabledServices.split(':').any {
                it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true)
            }
        }
    }
}
