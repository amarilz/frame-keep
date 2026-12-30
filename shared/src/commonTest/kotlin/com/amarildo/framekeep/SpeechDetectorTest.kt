package com.amarildo.framekeep

import kotlinx.coroutines.runBlocking
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechDetectorTest {
    @Test
    fun matchesSileroReferenceWithRecurrentState() = runBlocking {
        val detector = SpeechDetector(SpeechDetector.weights(testWeights()))
        val expected = listOf(0.01081964f, 0.31277204f, 0.439394f, 0.5401424f, 0.4591591f, 0.39867833f)
        for (frame in expected.indices) {
            val samples = FloatArray(512) { if (frame == 0) 0f else (sin((it + 64) * 0.07) * 0.1).toFloat() }
            assertEquals(expected[frame], detector.probability(samples), 0.0001f)
        }
    }
}

internal expect suspend fun testWeights(): ByteArray
