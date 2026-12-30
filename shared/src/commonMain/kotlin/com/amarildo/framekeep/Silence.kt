package com.amarildo.framekeep

import kotlin.math.abs

internal expect fun scanAudio(
    platform: VideoPlatform, path: String, startMs: Long, scanner: SilenceScanner, running: () -> Boolean,
)

internal data class Silence(val startMs: Long, val endMs: Long)

internal data class SilenceIndex(
    val throughMs: Long = 0,
    val quietStartMs: Long? = null,
    val ranges: List<Silence> = emptyList(),
) {
    val pauseSeconds: Long get() = (ranges.sumOf { it.endMs - it.startMs } + 500) / 1000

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
    private val hasSpeech: (FloatArray) -> Boolean,
    private val progress: (Int) -> Unit = {},
    private val checkpoint: (SilenceIndex) -> Unit,
) {
    private var percent = analysisPercent(initial.throughMs, durationMs)
    private val ranges = initial.ranges.toMutableList()
    private var through = initial.throughMs
    private var quietStart = initial.quietStartMs
    private var lastSave = through
    private var frameStart = through
    private var frameSize = 0
    private var rate = 0
    private val samples = FloatArray(512)
    private var phase = 0
    private var sum = 0
    private var countInBin = 0
    private var hasAudio = false

    fun append(pcm: ByteArray, timeMs: Long, sampleRate: Int, channels: Int) {
        require(sampleRate in 8000..384000 && channels in 1..32)
        val stride = channels * 2
        require(pcm.size % stride == 0)
        if (rate != sampleRate) {
            rate = sampleRate
            phase = 0
            sum = 0
            countInBin = 0
            frameSize = 0
        }
        val count = pcm.size / stride
        val first = ((through - timeMs).coerceAtLeast(0) * rate / 1000).coerceAtMost(count.toLong()).toInt()
        if (first == count) return
        hasAudio = true
        if (timeMs > through + 65) {
            frameSize = 0
            record(through, minOf(timeMs, durationMs), true)
        }
        for (i in first until count) {
            if (frameSize == 0 && countInBin == 0) frameStart = maxOf(through, timeMs + i * 1000L / rate)
            var loudest = 0
            for (channel in 0 until channels) {
                val offset = i * stride + channel * 2
                val sample = (pcm[offset].toInt() and 255) or (pcm[offset + 1].toInt() shl 8)
                if (abs(sample) > abs(loudest)) loudest = sample
            }
            // Average source samples into 16 kHz bins without accumulating timestamp drift.
            sum += loudest
            countInBin++
            phase += 16000
            if (phase < rate) continue
            while (phase >= rate) {
                phase -= rate
                samples[frameSize++] = sum / (countInBin * 32768f)
                if (frameSize == samples.size) {
                    record(frameStart, minOf(durationMs, frameStart + 32), !hasSpeech(samples))
                    frameSize = 0
                    if (through - lastSave >= 10_000) {
                        checkpoint(snapshot())
                        lastSave = through
                    }
                    if (through >= durationMs) return
                }
            }
            sum = 0
            countInBin = 0
        }
    }

    private fun record(start: Long, end: Long, quiet: Boolean) {
        if (end <= through) return
        if (quiet) {
            if (quietStart == null) quietStart = start
        } else {
            finishPause(start)
        }
        through = end
        val next = analysisPercent(through, durationMs)
        if (next != percent) {
            percent = next
            progress(percent)
        }
    }

    private fun finishPause(end: Long) {
        val start = quietStart ?: return
        if (end - start >= 1000) ranges.add(Silence(start + 150, end - 150))
        quietStart = null
    }

    internal fun snapshot() = SilenceIndex(through, quietStart, ranges.toList())

    internal fun finish(): SilenceIndex {
        if (frameSize > 0) {
            samples.fill(0f, frameSize)
            record(frameStart, minOf(durationMs, frameStart + frameSize * 1000L / 16000), !hasSpeech(samples))
        }
        if ((!hasAudio && through == 0L) || durationMs - through > 40) {
            record(through, durationMs, true)
        }
        finishPause(through)
        through = durationMs
        return snapshot()
    }
}

internal fun analysisPercent(throughMs: Long, durationMs: Long): Int =
    (throughMs * 100 / durationMs).toInt().coerceIn(0, 99)
