package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ProviderPresets
import com.example.data.network.UrlValidationResult
import com.example.data.network.UrlValidator
import com.example.service.ActiveAgentRole
import com.example.service.AgentRunStatus
import com.example.service.AgentRuntimeBridge
import com.example.service.AnnotationStyle
import com.example.service.CursorCommand
import com.example.service.CursorOverlayView
import com.example.service.FloatingBubbleView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentRuntimeAndOverlayRobolectricTest {

    @Test
    fun `arena preset uses official api url and gpt-6-3-astra model`() {
        val arena = ProviderPresets.byId("arena")
        assertEquals("https://api.arena.ai/v1", arena.defaultBaseUrl)
        assertEquals("gpt-6.3-astra", arena.suggestedModel)
        assertTrue(arena.supportsVisionByDefault)
        assertEquals("arena", ProviderPresets.all.first().id)
    }

    @Test
    fun `url validator enforces https remotely and allows loopback http`() {
        assertTrue(UrlValidator.validateBaseUrl("https://api.arena.ai/v1/") is UrlValidationResult.Valid)
        val local = UrlValidator.validateBaseUrl("http://10.0.2.2:11434/v1")
        assertTrue(local is UrlValidationResult.Valid && local.isLocalCleartext)
        assertTrue(UrlValidator.validateBaseUrl("http://evil.example.com/v1") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validateBaseUrl("ftp://api.arena.ai/v1") is UrlValidationResult.Invalid)
    }

    @Test
    fun `runtime bridge updates live thinking elapsed timer and hud dismissal`() {
        AgentRuntimeBridge.beginSession("Ouvre Paramètres", "gpt-6.3-astra", 15)
        var st = AgentRuntimeBridge.state.value
        assertEquals(AgentRunStatus.THINKING, st.status)
        assertFalse(st.hudDismissed)

        AgentRuntimeBridge.setThinkingElapsed(3, "gpt-6.3-astra")
        st = AgentRuntimeBridge.state.value
        assertEquals(3, st.thinkingElapsedSeconds)
        assertEquals("Réflexion gpt-6.3-astra · 3s", st.phaseLabel)

        AgentRuntimeBridge.updateStreamingThought("J'analyse l'écran", "gpt-6.3-astra")
        st = AgentRuntimeBridge.state.value
        assertEquals("J'analyse l'écran", st.lastThought)
        assertTrue(st.phaseLabel.contains("en direct"))

        AgentRuntimeBridge.setLastLatencyMs(420L)
        assertEquals(420L, AgentRuntimeBridge.state.value.lastLatencyMs)

        AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = "Clé API invalide (401).", phaseLabel = "Erreur modèle", error = "Clé API invalide (401).")
        st = AgentRuntimeBridge.state.value
        assertEquals(AgentRunStatus.ERROR, st.status)
        assertFalse(st.hudDismissed)
        assertEquals("Erreur modèle", st.phaseLabel)

        AgentRuntimeBridge.dismissHud()
        assertTrue(AgentRuntimeBridge.state.value.hudDismissed)
    }

    @Test
    fun `runtime bridge merges multiple continuous voice steering instructions`() {
        AgentRuntimeBridge.beginSession("Ouvre Chrome", "gpt-6.3-astra", 10)
        AgentRuntimeBridge.enqueueSteeringNote("Va sur météo")
        AgentRuntimeBridge.enqueueSteeringNote("à Lyon")
        val merged = AgentRuntimeBridge.consumeSteeringNote()
        assertEquals("Va sur météo | à Lyon", merged)
        assertEquals(null, AgentRuntimeBridge.consumeSteeringNote())
    }

    @Test
    fun `floating bubble view handles all lifecycle statuses, 3D roles, voice amplitude, and speaking state cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bubble = FloatingBubbleView(context)
        bubble.layout(0, 0, 160, 160)
        val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        ActiveAgentRole.entries.forEach { role ->
            bubble.updateState(
                newStatus = if (role == ActiveAgentRole.ACTING) AgentRunStatus.ACTING else AgentRunStatus.THINKING,
                accentHex = Color.parseColor("#38BDF8"),
                micActive = role == ActiveAgentRole.LISTENING,
                role = role,
                speaking = role == ActiveAgentRole.SPEAKING,
            )
            bubble.setVoiceAmplitude(if (role == ActiveAgentRole.LISTENING) 0.85f else 0.1f)
            bubble.draw(canvas)
            assertEquals(role, bubble.currentRole())
            assertEquals(role == ActiveAgentRole.SPEAKING, bubble.isSpeakingNow())
        }
        AgentRunStatus.entries.forEach { status ->
            bubble.updateState(status, Color.parseColor("#38BDF8"), micActive = true)
            bubble.draw(canvas)
            assertTrue(bubble.isMicBadgeVisible())
        }
        bubble.updateState(AgentRunStatus.IDLE, Color.parseColor("#38BDF8"), micActive = false, role = ActiveAgentRole.IDLE, speaking = false)
        assertFalse(bubble.isMicBadgeVisible())
        bmp.recycle()
    }

    @Test
    fun `runtime bridge tracks 3-role active state, sub_goal, amplitude, and speaking transitions`() {
        AgentRuntimeBridge.beginSession("Dessine une étoile", "gpt-6.3-astra", 20)
        assertEquals(ActiveAgentRole.PLANNING, AgentRuntimeBridge.state.value.activeRole)

        AgentRuntimeBridge.setActiveSubGoal("Tracer 5 branches")
        AgentRuntimeBridge.setActiveRole(ActiveAgentRole.DECIDING, modelName = "gpt-6-luna")
        assertEquals("Tracer 5 branches", AgentRuntimeBridge.state.value.activeSubGoal)
        assertEquals(ActiveAgentRole.DECIDING, AgentRuntimeBridge.state.value.activeRole)

        AgentRuntimeBridge.setVoiceAmplitude(1.4f)
        assertEquals(1.0f, AgentRuntimeBridge.voiceAmplitude.value, 0.001f)
        AgentRuntimeBridge.setVoiceAmplitude(-0.3f)
        assertEquals(0.0f, AgentRuntimeBridge.voiceAmplitude.value, 0.001f)

        AgentRuntimeBridge.setSpeaking(true)
        assertTrue(AgentRuntimeBridge.state.value.isSpeaking)
        assertEquals(ActiveAgentRole.SPEAKING, AgentRuntimeBridge.state.value.activeRole)
        AgentRuntimeBridge.setSpeaking(false)
        assertFalse(AgentRuntimeBridge.state.value.isSpeaking)
    }

    @Test
    fun `cursor overlay view supports simultaneous persistent skydive annotations`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = CursorOverlayView(context)
        overlay.layout(0, 0, 1080, 2400)

        overlay.handleCommand(CursorCommand.ShowAnnotation(100f, 100f, 500f, 300f, "Zone", AnnotationStyle.BOX, keepExisting = false))
        overlay.handleCommand(CursorCommand.ShowAnnotation(600f, 200f, 850f, 450f, "Focus", AnnotationStyle.CIRCLE, keepExisting = true))
        overlay.handleCommand(CursorCommand.ShowAnnotation(200f, 600f, 620f, 500f, "Flèche", AnnotationStyle.ARROW, keepExisting = true))
        overlay.handleCommand(CursorCommand.ShowAnnotation(120f, 700f, 520f, 780f, "Note", AnnotationStyle.LABEL, keepExisting = true))
        assertEquals(4, overlay.getAnnotationCount())

        // Replacing annotation clears prior ones
        overlay.handleCommand(CursorCommand.ShowAnnotation(100f, 100f, 300f, 200f, "Unique", AnnotationStyle.BOX, keepExisting = false))
        assertEquals(1, overlay.getAnnotationCount())

        overlay.handleCommand(CursorCommand.ClearAnnotation)
        assertEquals(0, overlay.getAnnotationCount())
    }

    @Test
    fun `cursor overlay view handles draw path and rapid tap commands cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = CursorOverlayView(context)
        overlay.layout(0, 0, 1080, 2400)

        overlay.handleCommand(
            CursorCommand.DrawPath(
                pointsPx = listOf(120f to 300f, 340f to 520f, 620f to 320f, 800f to 580f),
                label = "Sourire",
            )
        )
        overlay.handleCommand(
            CursorCommand.RapidTap(xPx = 540f, yPx = 1200f, count = 80, label = "Rafale x80")
        )
        overlay.handleCommand(CursorCommand.HideCursor)
    }
}
