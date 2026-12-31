package com.geminicharm.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Echo-safe, volume-compliant PCM audio engine tailored for Gemini Live API on Android:
 * - Capture: 16 kHz mono 16-bit PCM with hardware AEC, NoiseSuppressor & AGC.
 * - Playback: 24 kHz mono 16-bit PCM on USAGE_MEDIA / CONTENT_TYPE_SPEECH (STREAM_MUSIC),
 *   so hardware Volume Up/Down keys, Bluetooth A2DP controls, Samsung's Media volume slider,
 *   and true 0% mute all work identically to every other Android app (unlike STREAM_VOICE_CALL,
 *   which Android clamps to Min=1 and locks out mute/media controls).
 * - Software Gain: Supports real-time AudioTrack.setVolume() scaling (0f..1f) synced with
 *   Luna's quick volume slider and STREAM_MUSIC so 0% is dead silent and every adjustment is immediate.
 * - Speaker Echo Gate: When using the built-in loudspeaker (no headphones/BT earbuds), suppresses
 *   mic uplink while Luna is actively playing + a 450 ms acoustic reverb tail so Luna NEVER
 *   interrupts herself mid-thought.
 */
class CharmAudioEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onInputLevel: (Float) -> Unit,
    private val onOutputLevel: (Float) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var recordJob: Job? = null

    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null
    private val playbackQueue = LinkedBlockingQueue<ByteArray>(96)

    // Rolling raw 16 kHz 16-bit mono PCM buffer of recent PTT microphone recordings
    // (up to 20 seconds) so Luna can relay actual audio recordings (e.g. songs, ambient audio)
    // directly to Antigravity rather than only text transcriptions.
    private val recentPcmLock = Any()
    private val recentPcmChunks = ArrayDeque<ByteArray>()
    private var recentPcmTotalBytes = 0
    @Volatile
    private var lastAudioCapturedMs = 0L

    @Volatile
    private var isRecording = false

    @Volatile
    private var isPlaying = false

    @Volatile
    private var activeWriteInProgress = false

    @Volatile
    private var lastPlaybackEndMs = 0L

    @Volatile
    private var outputGain: Float = 1.0f

    val isUsingHeadsetOrEarbuds: Boolean
        get() {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return devices.any { dev ->
                when (dev.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                    else -> false
                }
            }
        }

    val isSpeakerEchoGateActive: Boolean
        get() {
            if (isUsingHeadsetOrEarbuds) return false
            val now = System.currentTimeMillis()
            return activeWriteInProgress ||
                playbackQueue.isNotEmpty() ||
                (now - lastPlaybackEndMs) < SPEAKER_ECHO_TAIL_MS
        }

    val isHardwareAecAttached: Boolean
        get() = aec?.enabled == true

    /**
     * Updates the AudioTrack software gain in real time (0f = true mute, 1f = full track level).
     * Combined with STREAM_MUSIC hardware volume so dragging the slider or hitting 0% is immediate.
     */
    fun setOutputVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        // True silence at <= 1%; otherwise gentle gain floor synced with STREAM_MUSIC hardware steps
        outputGain = if (clamped <= 0.01f) 0f else (0.18f + 0.82f * clamped).coerceIn(0f, 1f)
        runCatching {
            audioTrack?.setVolume(outputGain)
        }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(onPcmChunk: (ByteArray) -> Unit) {
        if (isRecording) return

        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBuf * 2, CHUNK_BYTES * 2)

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialize")
            record.release()
            return
        }

        // Start a fresh audio capture clip for this PTT turn so music/songs & voice are preserved cleanly
        synchronized(recentPcmLock) {
            recentPcmChunks.clear()
            recentPcmTotalBytes = 0
        }

        val sessionId = record.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        // Keep NoiseSuppressor disabled during PTT so ambient music/songs ("what's this song?")
        // are preserved faithfully in the raw WAV recording instead of being filtered out as noise.
        ns = null
        agc = null
        Log.d(TAG, "Recording started: session=$sessionId aec=${aec?.enabled} headset=$isUsingHeadsetOrEarbuds")

        audioRecord = record
        isRecording = true
        record.startRecording()

        recordJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(CHUNK_BYTES)
            while (isActive && isRecording) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
                    if (isSpeakerEchoGateActive) {
                        // Suppress mic uplink while Luna speaks on built-in speaker to prevent self-interruption
                        onInputLevel(0f)
                        continue
                    }
                    val chunk = buffer.copyOf(read)
                    appendRecentPcm(chunk)
                    val rms = computeNormalizedRms(chunk)
                    onInputLevel(rms)
                    onPcmChunk(chunk)
                }
            }
            onInputLevel(0f)
        }
    }

    fun stopRecording() {
        isRecording = false
        recordJob?.cancel()
        recordJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching { aec?.release() }
        runCatching { ns?.release() }
        runCatching { agc?.release() }
        aec = null
        ns = null
        agc = null
        onInputLevel(0f)
    }

    fun startPlayback() {
        if (isPlaying) return

        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf * 2, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        runCatching { track.setVolume(outputGain) }
        audioTrack = track
        isPlaying = true
        track.play()

        playbackJob = scope.launch(Dispatchers.IO) {
            while (isActive && isPlaying) {
                val chunk = try {
                    playbackQueue.take()
                } catch (_: InterruptedException) {
                    break
                }
                if (!isPlaying) break
                activeWriteInProgress = true
                onOutputLevel(computeNormalizedRms(chunk))
                runCatching {
                    track.write(chunk, 0, chunk.size)
                }
                lastPlaybackEndMs = System.currentTimeMillis()
                activeWriteInProgress = false
                if (playbackQueue.isEmpty()) {
                    onOutputLevel(0f)
                }
            }
            activeWriteInProgress = false
            onOutputLevel(0f)
        }
    }

    fun enqueueAudioOutput(pcm24kBytes: ByteArray) {
        if (!isPlaying) startPlayback()
        lastPlaybackEndMs = System.currentTimeMillis()
        if (!playbackQueue.offer(pcm24kBytes)) {
            playbackQueue.poll()
            playbackQueue.offer(pcm24kBytes)
        }
    }

    fun interruptPlayback() {
        playbackQueue.clear()
        activeWriteInProgress = false
        lastPlaybackEndMs = 0L
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        }
        onOutputLevel(0f)
    }

    fun stopPlayback() {
        isPlaying = false
        activeWriteInProgress = false
        lastPlaybackEndMs = 0L
        playbackQueue.clear()
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
        }
        playbackJob?.cancel()
        playbackJob = null
        runCatching { audioTrack?.release() }
        audioTrack = null
        onOutputLevel(0f)
    }

    private fun appendRecentPcm(chunk: ByteArray) {
        synchronized(recentPcmLock) {
            recentPcmChunks.addLast(chunk)
            recentPcmTotalBytes += chunk.size
            while (recentPcmTotalBytes > MAX_RECENT_PCM_BYTES && recentPcmChunks.isNotEmpty()) {
                val dropped = recentPcmChunks.removeFirst()
                recentPcmTotalBytes -= dropped.size
            }
            lastAudioCapturedMs = System.currentTimeMillis()
        }
    }

    /**
     * Returns true if a usable recent microphone recording (>= 0.4s) was captured within [withinMs].
     */
    fun hasRecentAudio(withinMs: Long = 120_000L): Boolean {
        val now = System.currentTimeMillis()
        return synchronized(recentPcmLock) {
            recentPcmTotalBytes >= (INPUT_SAMPLE_RATE * 2 * 4) / 10 &&
                (now - lastAudioCapturedMs) <= withinMs
        }
    }

    /**
     * Exports the most recent PTT microphone recording (up to 28s) as a standard RIFF/WAVE
     * 16 kHz 16-bit mono audio file with leading/trailing silence & noise trimmed.
     */
    fun snapshotRecentAudioWav(isSong: Boolean = false): ByteArray? {
        val pcm: ByteArray = synchronized(recentPcmLock) {
            if (recentPcmTotalBytes < (INPUT_SAMPLE_RATE * 2 * 3) / 10) return null
            val out = ByteArray(recentPcmTotalBytes)
            var offset = 0
            for (c in recentPcmChunks) {
                System.arraycopy(c, 0, out, offset, c.size)
                offset += c.size
            }
            out
        }
        val trimmed = AudioClipTrimmer.trimPcm16Mono(pcm, INPUT_SAMPLE_RATE, isSong = isSong)
        return encodePcm16MonoToWav(trimmed.pcmBytes, INPUT_SAMPLE_RATE)
    }

    private fun encodePcm16MonoToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = pcm.size
        val chunkSize = 36 + dataSize
        val header = ByteArray(44)
        fun putAscii(pos: Int, text: String) {
            for (i in text.indices) header[pos + i] = text[i].code.toByte()
        }
        fun putIntLE(pos: Int, v: Int) {
            header[pos] = (v and 0xFF).toByte()
            header[pos + 1] = ((v ushr 8) and 0xFF).toByte()
            header[pos + 2] = ((v ushr 16) and 0xFF).toByte()
            header[pos + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        fun putShortLE(pos: Int, v: Int) {
            header[pos] = (v and 0xFF).toByte()
            header[pos + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        putAscii(0, "RIFF")
        putIntLE(4, chunkSize)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLE(16, 16) // PCM fmt chunk size
        putShortLE(20, 1) // AudioFormat = PCM
        putShortLE(22, channels)
        putIntLE(24, sampleRate)
        putIntLE(28, byteRate)
        putShortLE(32, blockAlign)
        putShortLE(34, bitsPerSample)
        putAscii(36, "data")
        putIntLE(40, dataSize)

        val wav = ByteArray(header.size + pcm.size)
        System.arraycopy(header, 0, wav, 0, header.size)
        System.arraycopy(pcm, 0, wav, header.size, pcm.size)
        return wav
    }

    data class AmbientAudioCapture(
        val wavBytes: ByteArray,
        val originalDurationMs: Long,
        val trimmedDurationMs: Long,
        val wasTrimmed: Boolean
    )

    /**
     * Records a clean, uninterrupted ambient room audio clip (e.g. 18-24s of a song playing
     * nearby, or 5-8s for shorter non-song sounds) using raw unprocessed mic input when
     * supported so melodies/lyrics aren't muffled, waits out any speaker echo tail, and trims
     * leading/trailing silence and steady room noise before encoding to WAV.
     */
    suspend fun recordAmbientAudio(
        durationMs: Long = 6_000L,
        isSong: Boolean = false
    ): AmbientAudioCapture? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val clampedMs = durationMs.coerceIn(2_000L, 30_000L)

            // Wait briefly if PTT recording is winding down so we don't abort early or collide on the mic
            var waitRecording = 0
            while (isRecording && waitRecording < 7) {
                kotlinx.coroutines.delay(50L)
                waitRecording++
            }
            if (isRecording) return@withContext null

            // Let Luna's own speaker reverb tail decay before capturing ambient audio on speakerphone
            if (!isUsingHeadsetOrEarbuds && lastPlaybackEndMs > 0L) {
                val sincePlayback = System.currentTimeMillis() - lastPlaybackEndMs
                if (sincePlayback in 0L until SPEAKER_ECHO_TAIL_MS) {
                    kotlinx.coroutines.delay((SPEAKER_ECHO_TAIL_MS - sincePlayback).coerceAtMost(SPEAKER_ECHO_TAIL_MS))
                }
            }

            val record = openAmbientAudioRecord() ?: return@withContext null
            val targetBytes = ((INPUT_SAMPLE_RATE * 2L * clampedMs) / 1000L).toInt()
            val out = java.io.ByteArrayOutputStream(targetBytes)
            val buf = ByteArray(CHUNK_BYTES)
            try {
                record.startRecording()
                val deadline = System.currentTimeMillis() + clampedMs + 600L
                while (out.size() < targetBytes && System.currentTimeMillis() < deadline && !isRecording) {
                    val read = record.read(buf, 0, minOf(buf.size, targetBytes - out.size()))
                    if (read > 0) {
                        out.write(buf, 0, read)
                        onInputLevel(computeNormalizedRms(buf.copyOf(read)))
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                onInputLevel(0f)
                runCatching { record.stop() }
                runCatching { record.release() }
            }
            val pcm = out.toByteArray()
            if (pcm.size < (INPUT_SAMPLE_RATE * 2 * 4) / 10) return@withContext null
            val trimmed = AudioClipTrimmer.trimPcm16Mono(pcm, INPUT_SAMPLE_RATE, isSong = isSong)
            Log.d(
                TAG,
                "Ambient audio captured: isSong=$isSong origMs=${trimmed.originalDurationMs} " +
                    "trimmedMs=${trimmed.trimmedDurationMs} wasTrimmed=${trimmed.wasTrimmed}"
            )
            AmbientAudioCapture(
                wavBytes = encodePcm16MonoToWav(trimmed.pcmBytes, INPUT_SAMPLE_RATE),
                originalDurationMs = trimmed.originalDurationMs,
                trimmedDurationMs = trimmed.trimmedDurationMs,
                wasTrimmed = trimmed.wasTrimmed
            )
        }

    suspend fun recordAmbientAudioWav(durationMs: Long = 6_000L, isSong: Boolean = false): ByteArray? =
        recordAmbientAudio(durationMs = durationMs, isSong = isSong)?.wavBytes

    @SuppressLint("MissingPermission")
    private fun openAmbientAudioRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBuf * 2, CHUNK_BYTES * 2)
        val supportsUnprocessed = audioManager.getProperty(
            AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED
        ) == "true"
        val sources = if (supportsUnprocessed) {
            listOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.MIC)
        } else {
            listOf(MediaRecorder.AudioSource.MIC)
        }
        for (source in sources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull() ?: continue
            if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                Log.d(TAG, "Ambient AudioRecord initialized with source=$source")
                return candidate
            }
            candidate.release()
        }
        return null
    }

    fun release() {
        stopRecording()
        stopPlayback()
    }

    private fun computeNormalizedRms(pcm16: ByteArray): Float {
        if (pcm16.size < 2) return 0f
        var sum = 0.0
        val samples = pcm16.size / 2
        var i = 0
        while (i + 1 < pcm16.size) {
            val lo = pcm16[i].toInt() and 0xFF
            val hi = pcm16[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sum += sample.toDouble() * sample.toDouble()
            i += 2
        }
        val rms = sqrt(sum / samples)
        return min(1f, (rms / 9000.0).toFloat())
    }

    companion object {
        private const val TAG = "CharmAudioEngine"
        const val INPUT_SAMPLE_RATE = 16_000
        const val OUTPUT_SAMPLE_RATE = 24_000
        private const val CHUNK_BYTES = 3200 // 100 ms of 16 kHz 16-bit mono PCM
        private const val MAX_RECENT_PCM_BYTES = INPUT_SAMPLE_RATE * 2 * 28 // 28s rolling audio clip (~896 KB)
        const val SPEAKER_ECHO_TAIL_MS = 450L
    }
}
