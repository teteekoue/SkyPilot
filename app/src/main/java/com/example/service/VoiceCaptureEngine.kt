package com.example.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure Kotlin WAV / RMS / VAD audio utilities + real AudioRecord continuous capture
 * engine for Whisper-compatible cloud STT (/audio/transcriptions).
 */
class VoiceCaptureEngine(
    private val cacheDir: File,
    private val scope: CoroutineScope,
) {
    private var captureJob: Job? = null

    @Volatile
    private var isCapturing: Boolean = false

    val active: Boolean
        get() = isCapturing

    @SuppressLint("MissingPermission")
    fun startContinuousCapture(
        isTtsSpeaking: () -> Boolean,
        onAmplitude: (Float) -> Unit,
        onUtteranceReady: (File) -> Unit,
        onStatusChanged: (String) -> Unit,
        onFatalError: (String) -> Unit,
    ) {
        stop(flush = false)

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onFatalError("Configuration audio incompatible sur cet appareil.")
            return
        }
        val readBufSize = maxOf(minBuf, SAMPLE_RATE / 5) // ~100ms chunks in bytes
        val recorder = runCatching {
            createBestRecorder(readBufSize)
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            onFatalError("Impossible d'ouvrir le microphone (AudioRecord occupé ou bloqué).")
            return
        }

        isCapturing = true
        captureJob = scope.launch(Dispatchers.IO) {
            val vad = VadDetector(sampleRate = SAMPLE_RATE)
            val pcmBuffer = ShortArray(readBufSize / 2)
            val utteranceOut = ByteArrayOutputStream(SAMPLE_RATE * 6)
            try {
                recorder.startRecording()
                onStatusChanged("Micro Whisper actif — parlez à tout moment.")

                while (isActive && isCapturing) {
                    val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read < 0) {
                        if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                            onFatalError("Flux microphone interrompu (erreur $read).")
                            break
                        }
                        continue
                    }
                    if (read == 0) continue

                    // Ignore speaker echo while SkyPilot's own TTS is talking
                    if (isTtsSpeaking()) {
                        onAmplitude(0f)
                        continue
                    }

                    val amp = computeRmsNormalized(pcmBuffer, read)
                    onAmplitude(amp)

                    val chunkBytes = shortsToLittleEndianBytes(pcmBuffer, read)
                    when (vad.process(amp, read)) {
                        VadEvent.SILENCE -> {
                            // Keep a tiny rolling pre-roll so the first syllable isn't clipped
                            if (utteranceOut.size() > SAMPLE_RATE) {
                                utteranceOut.reset()
                            }
                            utteranceOut.write(chunkBytes)
                        }
                        VadEvent.SPEECH_START -> {
                            onStatusChanged("Écoute de votre instruction…")
                            utteranceOut.write(chunkBytes)
                        }
                        VadEvent.SPEECH_ACTIVE -> {
                            utteranceOut.write(chunkBytes)
                        }
                        VadEvent.UTTERANCE_END -> {
                            utteranceOut.write(chunkBytes)
                            val pcm = utteranceOut.toByteArray()
                            utteranceOut.reset()
                            onAmplitude(0f)
                            if (pcm.size >= MIN_UTTERANCE_BYTES) {
                                val wavFile = writeWavFile(cacheDir, pcm)
                                onUtteranceReady(wavFile)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isCapturing) {
                    onFatalError(t.message ?: "Erreur d'enregistrement vocal.")
                }
            } finally {
                isCapturing = false
                onAmplitude(0f)
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    fun stop(flush: Boolean = false) {
        isCapturing = false
        captureJob?.cancel()
        captureJob = null
    }

    @SuppressLint("MissingPermission")
    private fun createBestRecorder(bufferSize: Int): AudioRecord {
        val voiceRec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize * 2,
            )
        }.getOrNull()
        if (voiceRec != null && voiceRec.state == AudioRecord.STATE_INITIALIZED) {
            return voiceRec
        }
        runCatching { voiceRec?.release() }
        return AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize * 2,
        )
    }

    enum class VadEvent { SILENCE, SPEECH_START, SPEECH_ACTIVE, UTTERANCE_END }

    /**
     * Energy-based Voice Activity Detector tuned for handheld speech in French.
     */
    class VadDetector(
        private val sampleRate: Int = SAMPLE_RATE,
        private val speechThreshold: Float = 0.08f,
        private val silenceTailMs: Long = 1050L,
        private val minSpeechMs: Long = 320L,
        private val maxUtteranceMs: Long = 22_000L,
    ) {
        private var inSpeech = false
        private var speechSamples = 0L
        private var trailingSilenceSamples = 0L
        private var totalUtteranceSamples = 0L

        fun process(normalizedAmplitude: Float, sampleCount: Int): VadEvent {
            val isLoud = normalizedAmplitude >= speechThreshold
            if (!inSpeech) {
                return if (isLoud) {
                    inSpeech = true
                    speechSamples = sampleCount.toLong()
                    trailingSilenceSamples = 0L
                    totalUtteranceSamples = sampleCount.toLong()
                    VadEvent.SPEECH_START
                } else {
                    VadEvent.SILENCE
                }
            }

            totalUtteranceSamples += sampleCount.toLong()
            if (isLoud) {
                speechSamples += sampleCount.toLong()
                trailingSilenceSamples = 0L
            } else {
                trailingSilenceSamples += sampleCount.toLong()
            }

            val silenceMs = (trailingSilenceSamples * 1000L) / sampleRate
            val totalMs = (totalUtteranceSamples * 1000L) / sampleRate
            val speechMs = (speechSamples * 1000L) / sampleRate

            if (silenceMs >= silenceTailMs || totalMs >= maxUtteranceMs) {
                inSpeech = false
                speechSamples = 0L
                trailingSilenceSamples = 0L
                totalUtteranceSamples = 0L
                return if (speechMs >= minSpeechMs) VadEvent.UTTERANCE_END else VadEvent.SILENCE
            }
            return VadEvent.SPEECH_ACTIVE
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        const val MIN_UTTERANCE_BYTES = SAMPLE_RATE * 2 / 3 // ~0.33s PCM minimum

        /**
         * Returns normalized RMS loudness in 0..1 from 16-bit signed PCM samples.
         */
        fun computeRmsNormalized(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until count) {
                val s = samples[i].toDouble() / 32768.0
                sumSq += s * s
            }
            val rms = sqrt(sumSq / count)
            // Boost typical speech RMS (~0.02..0.22) onto 0..1 smoothly for orb & VAD
            return (rms * 5.0).toFloat().coerceIn(0f, 1f)
        }

        fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
            val out = ByteArray(count * 2)
            for (i in 0 until count) {
                val v = samples[i].toInt()
                out[i * 2] = (v and 0xFF).toByte()
                out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            return out
        }

        /**
         * Wraps raw 16kHz mono 16-bit little-endian PCM bytes in a standard 44-byte RIFF/WAVE header.
         */
        fun buildWavBytes(
            pcmData: ByteArray,
            sampleRate: Int = SAMPLE_RATE,
            channels: Int = CHANNELS,
            bitsPerSample: Int = BITS_PER_SAMPLE,
        ): ByteArray {
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + pcmData.size)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1.toShort()) // AudioFormat = PCM
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcmData.size)
            }.array()
            return header + pcmData
        }

        fun writeWavFile(cacheDir: File, pcmData: ByteArray): File {
            val wavFile = File(cacheDir, "skypilot_voice_${System.currentTimeMillis()}.wav")
            wavFile.writeBytes(buildWavBytes(pcmData))
            return wavFile
        }
    }
}
