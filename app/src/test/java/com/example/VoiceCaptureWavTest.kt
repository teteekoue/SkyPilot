package com.example

import com.example.service.VoiceCaptureEngine
import com.example.service.VoiceCaptureEngine.VadEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class VoiceCaptureWavTest {

    @Test
    fun `computeRmsNormalized returns 0 for silence, scales speech, and clamps at 1`() {
        val silence = ShortArray(1600) { 0 }
        assertEquals(0f, VoiceCaptureEngine.computeRmsNormalized(silence, silence.size), 0.0001f)

        val speechTone = ShortArray(1600) { i ->
            (sin(2.0 * PI * 440.0 * i / 16000.0) * 6000).toInt().toShort()
        }
        val speechRms = VoiceCaptureEngine.computeRmsNormalized(speechTone, speechTone.size)
        assertTrue("Speech tone RMS should be clearly above VAD threshold, got $speechRms", speechRms in 0.2f..0.95f)

        val clipping = ShortArray(1600) { Short.MAX_VALUE }
        assertEquals(1.0f, VoiceCaptureEngine.computeRmsNormalized(clipping, clipping.size), 0.0001f)
    }

    @Test
    fun `buildWavBytes writes valid 44-byte RIFF WAVE PCM 16kHz mono header`() {
        val pcm = VoiceCaptureEngine.shortsToLittleEndianBytes(ShortArray(320) { 1000 }, 320)
        val wav = VoiceCaptureEngine.buildWavBytes(pcm)
        assertEquals(44 + pcm.size, wav.size)

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + pcm.size, buf.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buf.getInt(16))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM format
        assertEquals(1.toShort(), buf.getShort(22)) // mono
        assertEquals(16_000, buf.getInt(24)) // sample rate
        assertEquals(32_000, buf.getInt(28)) // byte rate
        assertEquals(2.toShort(), buf.getShort(32)) // block align
        assertEquals(16.toShort(), buf.getShort(34)) // bits per sample
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(pcm.size, buf.getInt(40))
    }

    @Test
    fun `VadDetector emits SPEECH_START then UTTERANCE_END and rejects tiny clicks`() {
        val vad = VoiceCaptureEngine.VadDetector(
            sampleRate = 16_000,
            speechThreshold = 0.08f,
            silenceTailMs = 1000L,
            minSpeechMs = 300L,
        )
        val chunk100ms = 1600

        // Ambient silence stays SILENCE
        assertEquals(VadEvent.SILENCE, vad.process(0.02f, chunk100ms))

        // Tiny 100ms click followed by 1000ms silence -> rejected as SILENCE
        assertEquals(VadEvent.SPEECH_START, vad.process(0.35f, chunk100ms))
        repeat(9) {
            assertEquals(VadEvent.SPEECH_ACTIVE, vad.process(0.01f, chunk100ms))
        }
        assertEquals(VadEvent.SILENCE, vad.process(0.01f, chunk100ms))

        // Real 500ms utterance followed by 1000ms silence -> emits UTTERANCE_END
        assertEquals(VadEvent.SPEECH_START, vad.process(0.30f, chunk100ms))
        repeat(4) {
            assertEquals(VadEvent.SPEECH_ACTIVE, vad.process(0.30f, chunk100ms))
        }
        repeat(9) {
            assertEquals(VadEvent.SPEECH_ACTIVE, vad.process(0.01f, chunk100ms))
        }
        assertEquals(VadEvent.UTTERANCE_END, vad.process(0.01f, chunk100ms))
    }
}
