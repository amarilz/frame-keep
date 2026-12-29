package com.amarildo.framekeep

import kotlin.test.Test
import kotlin.test.assertEquals

class ClipSelectionTest {
    @Test
    fun keepsFullMinuteAtBothEdges() {
        val clip = ClipSelection.centered(600000, 300000)
        assertEquals(270000L, clip.startMs)
        assertEquals(330000L, clip.endMs)
        assertEquals(0L, ClipSelection.centered(600000, 10000).startMs)
        assertEquals(540000L, ClipSelection.centered(600000, 599000).startMs)
        assertEquals(12000L, ClipSelection.centered(12000, 5000).durationMs)
    }

    @Test
    fun resizingAndDraggingRespectBoundsAndUpdateEstimate() {
        val clip = ClipSelection.centered(600000, 300000)
        val shorter = clip.resizeStart(300000)
        assertEquals(5000000L, shorter.estimatedBytes(100000000))
        assertEquals(570000L, shorter.moveTo(600000).startMs)
        assertEquals(60000L, shorter.resizeEnd(600000).durationMs)
        assertEquals(clip, shorter.resizeStart(0))
    }
}
