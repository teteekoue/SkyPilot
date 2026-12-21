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
import com.example.data.model.ScreenElement
import com.example.data.model.ScreenSnapshot
import kotlinx.coroutines.Dispatchers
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        AgentRuntimeBridge.attachAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // State is pulled on demand by the agent loop to keep CPU/battery usage minimal.
    }

    override fun onInterrupt() {
        AgentRuntimeBridge.onStopTaskFromOverlay?.invoke()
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
    ): ScreenSnapshot {
        val (widthPx, heightPx) = getScreenDimensions()
        val root = rootInActiveWindow
        val packageName = root?.packageName?.toString().orEmpty().ifBlank { "inconnu" }
        val elements = mutableListOf<ScreenElement>()
        if (root != null) {
            collectNodes(root, widthPx, heightPx, elements, maxElements = 55)
        }
        val screenshot = if (includeScreenshot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            withTimeoutOrNull(2200L) { takeScreenshotBase64() }
        } else {
            null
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
            screenshotBase64Jpeg = screenshot,
            installedApps = apps,
        )
    }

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
            collectNodes(node.getChild(i), screenW, screenH, out, maxElements)
        }
    }

    private suspend fun takeScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val softBitmap = suspendCancellableCoroutine<Bitmap?> { cont ->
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
                            if (cont.isActive) cont.resume(copied)
                            else copied?.recycle()
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    },
                )
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        } ?: return null

        return withContext(Dispatchers.Default) {
            runCatching {
                val maxDim = 640f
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
                val stream = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 55, stream)
                scaled.recycle()
                Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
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
        durationMs: Long = 520L,
    ): Boolean {
        if (pointsPx.size < 2) return false
        val path = Path()
        val first = pointsPx.first()
        path.moveTo(first.first.coerceAtLeast(1f), first.second.coerceAtLeast(1f))
        if (pointsPx.size == 2) {
            val end = pointsPx[1]
            path.lineTo(end.first.coerceAtLeast(1f), end.second.coerceAtLeast(1f))
        } else {
            for (i in 1 until pointsPx.size - 1) {
                val curr = pointsPx[i]
                val next = pointsPx[i + 1]
                val mx = (curr.first + next.first) / 2f
                val my = (curr.second + next.second) / 2f
                path.quadTo(
                    curr.first.coerceAtLeast(1f),
                    curr.second.coerceAtLeast(1f),
                    mx.coerceAtLeast(1f),
                    my.coerceAtLeast(1f),
                )
            }
            val last = pointsPx.last()
            path.lineTo(last.first.coerceAtLeast(1f), last.second.coerceAtLeast(1f))
        }
        val clampedDuration = durationMs.coerceIn(140L, 4500L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDrawStrokes(
        strokesPx: List<List<Pair<Float, Float>>>,
        perStrokeDurationMs: Long = 460L,
        onStrokeStart: ((List<Pair<Float, Float>>) -> Unit)? = null,
    ): Int {
        var drawn = 0
        for ((idx, stroke) in strokesPx.take(12).withIndex()) {
            if (stroke.size < 2) continue
            onStrokeStart?.invoke(stroke)
            val ok = performDrawPath(stroke, perStrokeDurationMs)
            if (!ok) break
            drawn += 1
            if (idx < strokesPx.lastIndex) {
                kotlinx.coroutines.delay(55L)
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

    fun performTypeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (setOk) return true

        // Fallback via clipboard paste
        return runCatching {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("SkyPilot", text))
            focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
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

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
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
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    companion object {
        private const val APP_CACHE_TTL_MS = 30_000L
    }
}
