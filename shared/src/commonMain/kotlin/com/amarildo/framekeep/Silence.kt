package com.amarildo.framekeep

import kotlin.math.abs
import kotlin.math.sqrt

internal expect fun scanAudio(
    platform: VideoPlatform, path: String, startMs: Long, scanner: SilenceScanner, running: () -> Boolean,
)

internal data class Silence(val startMs: Long, val endMs: Long)

internal data class SilenceIndex(
    val throughMs: Long = 0,
    val quietStartMs: Long? = null,
    val ranges: List<Silence> = emptyList(),
) {
    fun skipTarget(positionMs: Long): Long? {
        val index = ranges.binarySearch { range ->
            when {
                positionMs < range.startMs -> 1
                positionMs >= range.endMs -> -1
                else -> 0
            }
        }
        return ranges.getOrNull(index)?.endMs
    }

    fun remainingMs(durationMs: Long, positionMs: Long): Long {
        val skipped = ranges.sumOf { (it.endMs - maxOf(positionMs, it.startMs)).coerceAtLeast(0) }
        return (durationMs - positionMs - skipped).coerceAtLeast(0)
    }
}

/** Streaming signed, little-endian PCM. Checkpoints include the start of an unfinished pause. */
internal class SilenceScanner(
    private val durationMs: Long,
    initial: SilenceIndex,
    private val checkpoint: (SilenceIndex) -> Unit,
) {
    private val ranges = initial.ranges.toMutableList()
    private var through = initial.throughMs
    private var quietStart = initial.quietStartMs
    private var lastSave = through
    private var frameStart = through
    private var frameSize = 0
    private var rate = 0
    private var samples = IntArray(0)
    private var hasAudio = false

    fun append(pcm: ByteArray, timeMs: Long, sampleRate: Int, channels: Int) {
        require(sampleRate in 8000..384000 && channels in 1..32)
        val stride = channels * 2
        require(pcm.size % stride == 0)
        if (rate != sampleRate) {
            rate = sampleRate
            samples = IntArray(rate / 50)
            frameSize = 0
        }
        val count = pcm.size / stride
        val first = ((through - timeMs).coerceAtLeast(0) * rate / 1000).coerceAtMost(count.toLong()).toInt()
        if (first == count) return
        hasAudio = true
        if (timeMs > through + 40) {
            frameSize = 0
            record(through, minOf(timeMs, durationMs), true)
        }
        for (i in first until count) {
            if (frameSize == 0) frameStart = maxOf(through, timeMs + i * 1000L / rate)
            var loudest = 0
            for (channel in 0 until channels) {
                val offset = i * stride + channel * 2
                val sample = (pcm[offset].toInt() and 255) or (pcm[offset + 1].toInt() shl 8)
                if (abs(sample) > abs(loudest)) loudest = sample
            }
            samples[frameSize++] = loudest
            if (frameSize == samples.size) {
                val end = minOf(durationMs, frameStart + 20)
                record(frameStart, end, isQuiet())
                frameSize = 0
                if (through - lastSave >= 10_000) {
                    checkpoint(snapshot())
                    lastSave = through
                }
                if (through >= durationMs) return
            }
        }
    }

    private fun isQuiet(): Boolean {
        var energy = 0.0
        for (sample in samples) {
            if (abs(sample) >= 650) return false
            energy += sample.toDouble() * sample
        }
        val rms = sqrt(energy / samples.size)
        if (rms >= 130) return false
        if (rms < 4) return true
        // Preserve faint voiced sounds with a repeating waveform in the speech pitch range.
        val step = maxOf(1, rate / 8000)
        for (lag in rate / 400..rate / 85 step step) {
            var product = 0.0
            var power = 0.0
            for (i in lag until samples.size step step) {
                val a = samples[i].toDouble()
                val b = samples[i - lag].toDouble()
                product += a * b
                power += a * a + b * b
            }
            if (product * 2 > 0.65 * power) return false
        }
        return true
    }

    private fun record(start: Long, end: Long, quiet: Boolean) {
        if (end <= through) return
        if (quiet) {
            if (quietStart == null) quietStart = start
        } else {
            finishPause(start)
        }
        through = end
    }

    private fun finishPause(end: Long) {
        val start = quietStart ?: return
        if (end - start >= 1500) ranges.add(Silence(start + 150, end - 150))
        quietStart = null
    }

    internal fun snapshot() = SilenceIndex(through, quietStart, ranges.toList())

    internal fun finish(): SilenceIndex {
        if (frameSize > 0) {
            samples.fill(0, frameSize)
            record(frameStart, minOf(durationMs, frameStart + frameSize * 1000L / rate), isQuiet())
        }
        if (!hasAudio && through == 0L || durationMs - through > 40) {
            record(through, durationMs, true)
        }
        finishPause(through)
        through = durationMs
        return snapshot()
    }
}
