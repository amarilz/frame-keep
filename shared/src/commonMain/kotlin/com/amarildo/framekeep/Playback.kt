package com.amarildo.framekeep

internal data class PlaybackSpeed(val tenths: Int = 10) {
    init {
        require(tenths in 10..30)
    }

    val rate get() = tenths / 10f

    fun remainingTimeMs(durationMs: Long, positionMs: Long): Long {
        val remainingMs = (durationMs - positionMs).coerceAtLeast(0)
        // Round up to whole seconds so the countdown reaches zero only at the end.
        val msPerSecond = tenths * 100L
        return ((remainingMs + msPerSecond - 1) / msPerSecond) * 1000
    }

    fun increase() = PlaybackSpeed((tenths + 1).coerceAtMost(30))
    fun decrease() = PlaybackSpeed((tenths - 1).coerceAtLeast(10))
}

internal data class ResumePoint(val positionMs: Long = 0, val completed: Boolean = false) {
    fun onPlay() = if (completed) ResumePoint() else this

    fun skip(seconds: Int, durationMs: Long): ResumePoint {
        val target = (positionMs + seconds * 1000L).coerceIn(0, durationMs)
        return ResumePoint(target, target == durationMs)
    }
}
