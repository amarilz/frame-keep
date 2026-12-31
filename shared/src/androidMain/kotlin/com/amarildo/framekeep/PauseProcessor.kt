package com.amarildo.framekeep

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.abs

/** Hold only the undecided run. Once it reaches 83 ms, discard it without padding. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PauseProcessor : BaseAudioProcessor() {
    var enabled = false
    var skippedFrames = 0L
        private set
    @Volatile
    var skippedMs = 0.0
        private set
    private var pending = ByteArray(0)
    private var size = 0
    private var skipping = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun isActive() = enabled && super.isActive()

    override fun onFlush() {
        val frames = (inputAudioFormat.sampleRate * 83 + 999) / 1000
        val capacity = frames * inputAudioFormat.bytesPerFrame
        if (pending.size != capacity) pending = ByteArray(capacity)
        size = 0
        skipping = false
        skippedFrames = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val before = skippedFrames
        val stride = inputAudioFormat.bytesPerFrame
        val output = replaceOutputBuffer(inputBuffer.remaining() + size)
        while (inputBuffer.remaining() >= stride) {
            val position = inputBuffer.position()
            var quiet = true
            for (offset in 0 until stride step 2) {
                if (abs(inputBuffer.getShort(position + offset).toInt()) > 250) {
                    quiet = false
                    break
                }
            }
            if (!quiet) {
                skipping = false
                output.put(pending, 0, size)
                size = 0
                for (offset in 0 until stride) output.put(inputBuffer.get())
            } else if (skipping) {
                skippedFrames++
                inputBuffer.position(position + stride)
            } else {
                inputBuffer.get(pending, size, stride)
                size += stride
                if (size == pending.size) {
                    skippedFrames += size / stride
                    size = 0
                    skipping = true
                }
            }
        }
        skippedMs += (skippedFrames - before) * 1000.0 / inputAudioFormat.sampleRate
        output.flip()
    }

    override fun onQueueEndOfStream() {
        if (size > 0) replaceOutputBuffer(size).put(pending, 0, size).flip()
        size = 0
    }

    override fun onReset() {
        size = 0
        skipping = false
        skippedFrames = 0
        pending = ByteArray(0)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PauseProcessorChain(private val processor: PauseProcessor = PauseProcessor()) :
    DefaultAudioSink.DefaultAudioProcessorChain(processor) {
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        processor.enabled = skipSilenceEnabled
        return skipSilenceEnabled
    }

    override fun getSkippedOutputFrameCount() = processor.skippedFrames
}
