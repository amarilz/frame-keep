package com.amarildo.framekeep

@ConsistentCopyVisibility
internal data class ClipSelection private constructor(
    val videoMs: Long,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs get() = endMs - startMs

    init {
        require(startMs >= 0 && endMs <= videoMs && durationMs in 1..MAX_MS)
    }

    fun moveTo(positionMs: Long): ClipSelection {
        val start = positionMs.coerceIn(0, videoMs - durationMs)
        return copy(startMs = start, endMs = start + durationMs)
    }

    fun resizeStart(positionMs: Long) =
        copy(startMs = positionMs.coerceIn(maxOf(0, endMs - MAX_MS), endMs - 1))

    fun resizeEnd(positionMs: Long) =
        copy(endMs = positionMs.coerceIn(startMs + 1, startMs + minOf(MAX_MS, videoMs - startMs)))

    fun estimatedBytes(videoBytes: Long): Long {
        require(videoBytes >= 0)
        return (videoBytes * (durationMs.toDouble() / videoMs)).toLong()
    }

    companion object {
        const val MAX_MS = 60_000L

        fun centered(videoMs: Long, positionMs: Long): ClipSelection {
            require(positionMs in 0..videoMs && videoMs > 0)
            val length = minOf(videoMs, MAX_MS)
            val start = (positionMs - length / 2).coerceIn(0, videoMs - length)
            return ClipSelection(videoMs, start, start + length)
        }
    }
}
