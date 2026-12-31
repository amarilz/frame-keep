package com.amarildo.framekeep

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PauseProcessorTest {
    private val processor = PauseProcessor()

    private fun feed(frames: Int, left: Int, right: Int): Int {
        val buffer = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { buffer.putShort(left.toShort()).putShort(right.toShort()) }
        buffer.flip()
        processor.queueInput(buffer)
        return processor.output.remaining() / 4
    }

    @Test
    fun trimsOnlyContinuousQuietFramesAcrossBuffers() {
        processor.enabled = true
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        assertEquals(0, feed(3983, 250, -250))
        assertEquals(3984, feed(1, 0, 251))
        assertEquals(0, feed(2000, 0, 0))
        assertEquals(0, feed(1984, 250, 0))
        assertEquals(0, feed(1000, 0, 0))
        assertEquals(4984L, processor.skippedFrames)
        assertEquals(1, feed(1, -251, 0))
        assertEquals(0, feed(800, 0, 0))
        processor.queueEndOfStream()
        assertEquals(800, processor.output.remaining() / 4)
        processor.flush()
        assertEquals(0L, processor.skippedFrames)
    }

    @Test
    fun inactiveUntilEnabledAndIgnoresUnsupportedFormats() {
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertFalse(processor.isActive)
        processor.enabled = true
        assertTrue(processor.isActive)
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        assertFalse(processor.isActive)
    }
}
