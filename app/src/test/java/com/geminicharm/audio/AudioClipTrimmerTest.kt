package com.geminicharm.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioClipTrimmerTest {

    private val sampleRate = 16_000

    private fun generateToneSamples(durationMs: Int, amplitude: Int, freqHz: Double = 440.0): ByteArray {
        val count = (sampleRate * durationMs) / 1000
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val sample = (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (sample and 0xFF).toByte()
            out[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun generateLowNoiseSamples(durationMs: Int, amplitude: Int): ByteArray {
        val count = (sampleRate * durationMs) / 1000
        val out = ByteArray(count * 2)
        var seed = 1337
        for (i in 0 until count) {
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            val normalized = ((seed % 2001) - 1000) / 1000.0
            val sample = (normalized * amplitude).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (sample and 0xFF).toByte()
            out[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun concat(vararg chunks: ByteArray): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, offset, c.size)
            offset += c.size
        }
        return out
    }

    @Test
    fun trimsLeadingAndTrailingRoomNoiseFromSongSnippet() {
        val leadingNoise = generateLowNoiseSamples(durationMs = 4_000, amplitude = 320)
        val song = generateToneSamples(durationMs = 7_000, amplitude = 4_500)
        val trailingNoise = generateLowNoiseSamples(durationMs = 5_000, amplitude = 320)
        val raw = concat(leadingNoise, song, trailingNoise)

        val result = AudioClipTrimmer.trimPcm16Mono(raw, sampleRate, isSong = true)

        assertTrue(result.wasTrimmed)
        assertTrue("Expected at least 6s removed, got ${result.removedDurationMs}", result.removedDurationMs >= 6_000L)
        assertTrue(
            "Expected song body (>= 6.5s) preserved, got ${result.trimmedDurationMs}",
            result.trimmedDurationMs in 6_500L..8_500L
        )
    }

    @Test
    fun preservesContinuousMusicWithoutFalseTrimming() {
        val song = generateToneSamples(durationMs = 12_000, amplitude = 3_200)

        val result = AudioClipTrimmer.trimPcm16Mono(song, sampleRate, isSong = true)

        assertFalse(result.wasTrimmed)
        assertTrue(result.trimmedDurationMs == result.originalDurationMs)
    }

    @Test
    fun compactsLongInternalSilenceGapInNonSongAudio() {
        val beep1 = generateToneSamples(durationMs = 1_000, amplitude = 3_500)
        val middleSilence = generateLowNoiseSamples(durationMs = 3_000, amplitude = 120)
        val beep2 = generateToneSamples(durationMs = 1_000, amplitude = 3_500)
        val raw = concat(beep1, middleSilence, beep2)

        val result = AudioClipTrimmer.trimPcm16Mono(raw, sampleRate, isSong = false)

        assertTrue(result.wasTrimmed)
        assertTrue(
            "Expected internal silence compacted (< 3.2s total), got ${result.trimmedDurationMs}",
            result.trimmedDurationMs in 2_000L..3_200L
        )
    }

    @Test
    fun shortensPureSteadyRoomNoiseInsteadOfUploadingLongDeadAir() {
        val steadyNoise = generateLowNoiseSamples(durationMs = 10_000, amplitude = 260)

        val result = AudioClipTrimmer.trimPcm16Mono(steadyNoise, sampleRate, isSong = false)

        assertTrue(result.wasTrimmed)
        assertTrue(result.trimmedDurationMs <= 3_500L)
    }
}
