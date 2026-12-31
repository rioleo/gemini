package com.geminicharm.audio

import kotlin.math.min
import kotlin.math.sqrt

data class AudioTrimResult(
    val pcmBytes: ByteArray,
    val originalDurationMs: Long,
    val trimmedDurationMs: Long,
    val removedDurationMs: Long,
    val wasTrimmed: Boolean
)

/**
 * Pure-Kotlin 16 kHz / 16-bit mono PCM silence & steady-noise trimmer.
 *
 * Designed for long-window ambient captures (e.g. 18-24s song recordings or 5-8s sound clips):
 * 1. Estimates the ambient noise floor from the 15th percentile of DC-removed 50 ms frame RMS.
 * 2. Preserves continuous music/audio untouched if no significant quiet sections exist.
 * 3. Strips leading and trailing silence / steady room noise while keeping gentle attack/decay pads.
 * 4. Compacts long internal silent gaps with a 10 ms linear crossfade to prevent splice clicks.
 */
object AudioClipTrimmer {

    private const val FRAME_MS = 50
    private const val CROSSFADE_MS = 10
    private const val MIN_INPUT_MS = 400L
    private const val MIN_KEPT_MS = 500L
    private const val MIN_REMOVAL_TO_APPLY_MS = 400L

    fun trimPcm16Mono(
        pcm16Mono: ByteArray,
        sampleRate: Int = 16_000,
        isSong: Boolean = false
    ): AudioTrimResult {
        val evenLen = pcm16Mono.size and 0x7FFFFFFE
        val bytesPerSecond = sampleRate * 2L
        if (evenLen <= 0 || bytesPerSecond <= 0L) {
            return AudioTrimResult(ByteArray(0), 0L, 0L, 0L, false)
        }

        val totalSamples = evenLen / 2
        val originalMs = (totalSamples * 1000L) / sampleRate
        if (originalMs < MIN_INPUT_MS) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        val frameSamples = ((sampleRate * FRAME_MS) / 1000).coerceAtLeast(1)
        val frameCount = totalSamples / frameSamples
        if (frameCount < 8) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        val frameRms = DoubleArray(frameCount)
        for (f in 0 until frameCount) {
            frameRms[f] = computeDcRemovedFrameRms(pcm16Mono, f * frameSamples, frameSamples)
        }

        val sorted = frameRms.sortedArray()
        val maxRms = sorted.last()
        val p15 = percentile(sorted, 0.15)
        val p50 = percentile(sorted, 0.50)
        val p85 = percentile(sorted, 0.85)

        // If the quietest 15% of the recording is already loud and close to the median,
        // this is continuous music/audio with no silence/noise gaps worth cutting.
        if (p15 >= 500.0 && p15 >= p50 * 0.45) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        // If the entire clip is digital silence or flat steady room hum with no distinct signal bursts,
        // keep a concise window centered around the loudest frame rather than uploading dead air.
        val hasDistinctSignal = maxRms >= 80.0 && (p85 >= 500.0 || maxRms >= p15 * 1.45)
        if (!hasDistinctSignal) {
            val maxKeepMs = if (isSong) 8_000L else 3_000L
            if (originalMs <= maxKeepMs + MIN_REMOVAL_TO_APPLY_MS) {
                val copy = pcm16Mono.copyOf(evenLen)
                return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
            }
            val peakFrame = frameRms.indices.maxByOrNull { frameRms[it] } ?: 0
            val keepFrames = ((maxKeepMs / FRAME_MS).toInt()).coerceIn(1, frameCount)
            val startF = (peakFrame - keepFrames / 2).coerceIn(0, frameCount - keepFrames)
            val endF = startF + keepFrames - 1
            val outBytes = sliceFrames(pcm16Mono, evenLen, frameSamples, startF, endF)
            val trimmedMs = ((outBytes.size / 2) * 1000L) / sampleRate
            return AudioTrimResult(
                pcmBytes = outBytes,
                originalDurationMs = originalMs,
                trimmedDurationMs = trimmedMs,
                removedDurationMs = (originalMs - trimmedMs).coerceAtLeast(0L),
                wasTrimmed = true
            )
        }

        val noiseMultiplier = if (isSong) 1.65 else 1.85
        val activeThreshold = maxOf(90.0, p15 * noiseMultiplier)
            .coerceAtMost(maxOf(p15 * 1.25, p85 * 0.65))
            .coerceAtMost(1_200.0)

        val rawActive = BooleanArray(frameCount) { i -> frameRms[i] >= activeThreshold }
        val sustainedActive = BooleanArray(frameCount) { i ->
            rawActive[i] && (
                frameRms[i] >= activeThreshold * 1.6 ||
                    (i > 0 && rawActive[i - 1]) ||
                    (i + 1 < frameCount && rawActive[i + 1])
                )
        }

        val activeMask = if (sustainedActive.any { it }) sustainedActive else rawActive
        val firstActive = activeMask.indexOfFirst { it }
        val lastActive = activeMask.indexOfLast { it }
        if (firstActive < 0 || lastActive < firstActive) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        val leadPadFrames = if (isSong) 6 else 4
        val trailPadFrames = if (isSong) 8 else 5
        val startFrame = (firstActive - leadPadFrames).coerceAtLeast(0)
        val endFrame = (lastActive + trailPadFrames).coerceAtMost(frameCount - 1)

        val maxInternalGapFrames = if (isSong) 24 else 12
        val keepGapEdgeFrames = if (isSong) 4 else 2

        val keptRanges = mutableListOf<IntRange>()
        var runStart = startFrame
        var i = startFrame
        while (i <= endFrame) {
            if (!activeMask[i]) {
                val gapStart = i
                while (i <= endFrame && !activeMask[i]) {
                    i++
                }
                val gapEnd = i - 1
                val gapLen = gapEnd - gapStart + 1
                if (gapLen > maxInternalGapFrames) {
                    val leftEnd = (gapStart + keepGapEdgeFrames - 1).coerceAtMost(gapEnd)
                    if (runStart <= leftEnd) {
                        keptRanges.add(runStart..leftEnd)
                    }
                    runStart = (gapEnd - keepGapEdgeFrames + 1).coerceAtLeast(gapStart)
                }
            } else {
                i++
            }
        }
        if (runStart <= endFrame) {
            keptRanges.add(runStart..endFrame)
        }

        val minKeepFrames = ((MIN_KEPT_MS / FRAME_MS).toInt()).coerceAtLeast(1)
        val totalKeptFrames = keptRanges.sumOf { it.last - it.first + 1 }
        if (keptRanges.isEmpty() || totalKeptFrames < minKeepFrames) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        val outBytes = concatenateRangesWithCrossfade(
            pcm = pcm16Mono,
            evenLen = evenLen,
            frameSamples = frameSamples,
            frameCount = frameCount,
            ranges = keptRanges,
            crossfadeSamples = ((sampleRate * CROSSFADE_MS) / 1000).coerceAtLeast(16)
        )

        val trimmedMs = ((outBytes.size / 2) * 1000L) / sampleRate
        val removedMs = (originalMs - trimmedMs).coerceAtLeast(0L)
        if (removedMs < MIN_REMOVAL_TO_APPLY_MS || outBytes.size >= evenLen) {
            val copy = pcm16Mono.copyOf(evenLen)
            return AudioTrimResult(copy, originalMs, originalMs, 0L, false)
        }

        return AudioTrimResult(
            pcmBytes = outBytes,
            originalDurationMs = originalMs,
            trimmedDurationMs = trimmedMs,
            removedDurationMs = removedMs,
            wasTrimmed = true
        )
    }

    private fun computeDcRemovedFrameRms(pcm: ByteArray, startSample: Int, count: Int): Double {
        var sum = 0.0
        for (s in 0 until count) {
            sum += readSample(pcm, startSample + s)
        }
        val mean = sum / count
        var sqSum = 0.0
        for (s in 0 until count) {
            val centered = readSample(pcm, startSample + s) - mean
            sqSum += centered * centered
        }
        return sqrt(sqSum / count)
    }

    private fun readSample(pcm: ByteArray, sampleIndex: Int): Int {
        val byteIdx = sampleIndex * 2
        val lo = pcm[byteIdx].toInt() and 0xFF
        val hi = pcm[byteIdx + 1].toInt()
        return (hi shl 8) or lo
    }

    private fun writeSample(pcm: ByteArray, sampleIndex: Int, value: Int) {
        val clamped = value.coerceIn(-32768, 32767)
        val byteIdx = sampleIndex * 2
        pcm[byteIdx] = (clamped and 0xFF).toByte()
        pcm[byteIdx + 1] = ((clamped ushr 8) and 0xFF).toByte()
    }

    private fun percentile(sorted: DoubleArray, q: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (q * (sorted.size - 1)).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    private fun sliceFrames(
        pcm: ByteArray,
        evenLen: Int,
        frameSamples: Int,
        startFrame: Int,
        endFrame: Int
    ): ByteArray {
        val startByte = (startFrame * frameSamples * 2).coerceIn(0, evenLen)
        val endByte = ((endFrame + 1) * frameSamples * 2).coerceIn(startByte, evenLen)
        return pcm.copyOfRange(startByte, endByte)
    }

    private fun concatenateRangesWithCrossfade(
        pcm: ByteArray,
        evenLen: Int,
        frameSamples: Int,
        frameCount: Int,
        ranges: List<IntRange>,
        crossfadeSamples: Int
    ): ByteArray {
        var totalBytes = 0
        val byteRanges = ranges.mapIndexed { idx, r ->
            val startByte = (r.first * frameSamples * 2).coerceIn(0, evenLen)
            val endByte = if (idx == ranges.lastIndex && r.last == frameCount - 1) {
                evenLen
            } else {
                ((r.last + 1) * frameSamples * 2).coerceIn(startByte, evenLen)
            }
            totalBytes += (endByte - startByte)
            startByte to endByte
        }

        val out = ByteArray(totalBytes)
        var offset = 0
        for ((idx, pair) in byteRanges.withIndex()) {
            val (s, e) = pair
            val len = e - s
            System.arraycopy(pcm, s, out, offset, len)
            val segSamples = len / 2
            val ramp = min(crossfadeSamples, segSamples / 3)
            if (idx > 0 && ramp > 0) {
                val baseSample = offset / 2
                for (k in 0 until ramp) {
                    val gain = k.toDouble() / ramp
                    val v = (readSample(out, baseSample + k) * gain).toInt()
                    writeSample(out, baseSample + k, v)
                }
            }
            if (idx < byteRanges.lastIndex && ramp > 0) {
                val endSample = (offset + len) / 2
                for (k in 0 until ramp) {
                    val gain = k.toDouble() / ramp
                    val pos = endSample - 1 - k
                    val v = (readSample(out, pos) * gain).toInt()
                    writeSample(out, pos, v)
                }
            }
            offset += len
        }
        return out
    }
}
