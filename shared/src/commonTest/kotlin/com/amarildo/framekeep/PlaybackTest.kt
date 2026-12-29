package com.amarildo.framekeep

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackTest {
    @Test
    fun remainingTimeUsesCurrentSpeedAndSeekPosition() {
        assertEquals(330_000L, PlaybackSpeed().remainingTimeMs(600_000, 270_000))
        assertEquals(165_000L, PlaybackSpeed(20).remainingTimeMs(600_000, 270_000))
        assertEquals(126_000L, PlaybackSpeed(25).remainingTimeMs(600_000, 285_000))
    }

    @Test
    fun countdownRoundsUpUntilPlaybackEnds() {
        val speed = PlaybackSpeed(30)
        assertEquals(1_000L, speed.remainingTimeMs(600_000, 599_999))
        assertEquals(0L, speed.remainingTimeMs(600_000, 600_000))
        assertEquals(0L, speed.remainingTimeMs(600_000, 600_001))
    }

    @Test
    fun speedStepsStayWithinBounds() {
        var speed = PlaybackSpeed()
        assertEquals(speed, speed.decrease())
        repeat(15) { speed = speed.increase() }
        assertEquals(2.5f, speed.rate)
        repeat(10) { speed = speed.increase() }
        assertEquals(3f, speed.rate)
        assertEquals(2.9f, speed.decrease().rate)
    }

    @Test
    fun replayClearsCompletionAndSkippingRespectsVideoBounds() {
        val point = ResumePoint(9000)
        assertEquals(point, point.onPlay())
        assertEquals(ResumePoint(), point.skip(-15, 20000))
        val end = point.skip(15, 20000)
        assertEquals(ResumePoint(20000, true), end)
        assertEquals(ResumePoint(), end.onPlay())
    }
}
