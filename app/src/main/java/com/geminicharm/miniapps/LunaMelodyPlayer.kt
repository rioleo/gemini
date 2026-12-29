package com.geminicharm.miniapps

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Lightweight native polyphonic-feel music box / chime synthesizer for Luna Mini-Apps.
 * Lets generated kids/personal apps (like Karuta Song Camera) play pleasant musical melodies
 * instantaneously offline without requiring external MP3 assets.
 */
class LunaMelodyPlayer(private val scope: CoroutineScope) {

    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null

    fun playMelodyJson(notesJson: String) {
        stop()
        val notes = runCatching {
            val arr = JSONArray(notesJson)
            buildList {
                for (i in 0 until minOf(arr.length(), 64)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val freq = obj.optDouble("freq", 0.0).coerceIn(0.0, 2400.0)
                    val ms = obj.optInt("ms", 260).coerceIn(50, 2000)
                    add(freq to ms)
                }
            }
        }.getOrDefault(emptyList())

        if (notes.isEmpty()) return

        playJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 24_000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 16384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            activeTrack = track
            track.play()

            try {
                for ((freq, durationMs) in notes) {
                    if (!isActive) break
                    val sampleCount = (sampleRate * durationMs) / 1000
                    val pcm = ShortArray(sampleCount)
                    if (freq > 20.0) {
                        for (n in 0 until sampleCount) {
                            val t = n.toDouble() / sampleRate
                            val attack = (t / 0.014).coerceAtMost(1.0)
                            val decay = exp(-t * 4.2)
                            // Warm music-box chime: fundamental + gentle 2nd & 3rd harmonics
                            val wave = 0.72 * sin(2.0 * PI * freq * t) +
                                0.20 * sin(2.0 * PI * freq * 2.0 * t) +
                                0.08 * sin(2.0 * PI * freq * 3.0 * t)
                            pcm[n] = (wave * attack * decay * 18000.0).toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    track.write(pcm, 0, pcm.size)
                }
            } finally {
                runCatching {
                    track.stop()
                    track.release()
                }
                if (activeTrack === track) activeTrack = null
            }
        }
    }

    fun stop() {
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
        }
        playJob?.cancel()
        playJob = null
        runCatching { activeTrack?.release() }
        activeTrack = null
    }
}
