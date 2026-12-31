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
    fun preservesSpeedSavingsAcrossUpgradesSeeksAndRestarts() {
        val fs = FileSystem.SYSTEM
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "framekeep-${Random.nextLong()}"
        fs.createDirectories(directory)
        try {
            val file = directory / "playback-savings"
            fs.write(file) { writeUtf8("5000.0 15000.0") }
            val savings = PlaybackSavings(directory.toString())
            assertEquals("5000.0", fs.read(file) { readUtf8() })
            savings.start(0, 2f)
            savings.advance(30000)
            savings.start(120000, 1f)
            savings.advance(130000)
            savings.stop()
            savings.advance(150000)
            val reopened = PlaybackSavings(directory.toString())
            assertEquals(listOf(0L, 0L, 0L, 20L), reopened.speedTime)
            reopened.start(0, 2.5f)
            repeat(100) { reopened.advance((it + 1) * 100L) }
            reopened.save()
            assertEquals(listOf(0L, 0L, 0L, 26L), PlaybackSavings(directory.toString()).speedTime)
        } finally {
            fs.deleteRecursively(directory)
        }
    }
}
