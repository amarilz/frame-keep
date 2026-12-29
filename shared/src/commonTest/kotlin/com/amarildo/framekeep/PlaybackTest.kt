package com.amarildo.framekeep

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackTest {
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
