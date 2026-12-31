package com.amarildo.framekeep

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import okio.FileSystem

class PlaybackSavingsTest {
    @Test
    fun splitsDaysHoursMinutesAndSeconds() {
        assertEquals(listOf(2L, 3L, 4L, 5L), savedTime(183845000))
        assertEquals(listOf(0L, 0L, 0L, 0L), savedTime(0))
    }

    @Test
    fun separatesSpeedAndPausesAcrossSeeksAndRestarts() {
        val fs = FileSystem.SYSTEM
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "framekeep-${Random.nextLong()}"
        fs.createDirectories(directory)
        try {
            val savings = PlaybackSavings(directory.toString())
            savings.start(0, 2f)
            savings.advance(60000, 20000)
            savings.start(120000, 1f)
            savings.advance(130000, 5000)
            savings.stop()
            savings.advance(150000, 0)
            val reopened = PlaybackSavings(directory.toString())
            assertEquals(listOf(0L, 0L, 0L, 20L), reopened.speedTime)
            assertEquals(listOf(0L, 0L, 0L, 15L), reopened.pauseTime)
            reopened.start(0, 2.5f)
            repeat(100) { reopened.advance((it + 1) * 100L, 0) }
            reopened.save()
            assertEquals(listOf(0L, 0L, 0L, 26L), PlaybackSavings(directory.toString()).speedTime)
        } finally {
            fs.deleteRecursively(directory)
        }
    }
}
