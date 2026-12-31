package com.amarildo.framekeep

import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.math.roundToLong

/** All totals are in milliseconds. Keep fractions between samples and across launches. */
class PlaybackSavings(directory: String) {
    private val file = directory.toPath() / "playback-savings"
    private val fs = FileSystem.SYSTEM
    private var speedMs = 0.0
    private var skipMs = 0.0
    private var dirty = false
    private var position: Long? = null
    private var rate = 1.0

    init {
        reload()
    }

    private fun reload() {
        if (!fs.exists(file)) return
        val values = fs.read(file) { readUtf8() }.split(' ')
        speedMs = values[0].toDouble()
        skipMs = values[1].toDouble()
    }

    internal val speedTime get() = savedTime(speedMs.roundToLong())
    internal val pauseTime get() = savedTime(skipMs.roundToLong())

    fun start(positionMs: Long, speed: Float) {
        position = positionMs
        rate = speed.toDouble()
    }

    fun advance(positionMs: Long, skippedMs: Long) {
        val previous = position ?: return
        position = positionMs
        val elapsed = positionMs - previous
        if (elapsed <= 0) return
        val skipped = skippedMs.coerceIn(0, elapsed)
        val played = elapsed - skipped
        if (skipped == 0L && rate == 1.0) return
        dirty = true
        speedMs += played * (1 - 1 / rate)
        skipMs += skipped / rate
    }

    fun suspendTracking() {
        position = null
    }

    fun stop() {
        suspendTracking()
        save()
    }

    fun save() {
        if (!dirty) return
        val tmp = file.parent!! / "playback-savings.tmp"
        fs.write(tmp) { writeUtf8("$speedMs $skipMs") }
        fs.atomicMove(tmp, file)
        dirty = false
    }
}

internal fun savedTime(ms: Long): List<Long> {
    val seconds = ms / 1000
    return listOf(seconds / 86400, seconds / 3600 % 24, seconds / 60 % 60, seconds % 60)
}
