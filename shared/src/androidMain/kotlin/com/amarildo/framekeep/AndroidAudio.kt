package com.amarildo.framekeep

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat

internal actual fun scanAudio(
    platform: VideoPlatform, path: String, startMs: Long, scanner: SilenceScanner, running: () -> Boolean,
) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var lastOutput = android.os.SystemClock.elapsedRealtime()
            while (running()) {
                if (!inputEnded) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        val buffer = requireNotNull(codec.getInputBuffer(input))
                        val size = extractor.readSampleData(buffer, 0)
                        inputEnded = size < 0
                        if (inputEnded) {
                            codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            codec.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output < 0) {
                    check(android.os.SystemClock.elapsedRealtime() - lastOutput < 15_000)
                    continue
                }
                lastOutput = android.os.SystemClock.elapsedRealtime()
                try {
                    if (info.size > 0) {
                        val pcm = codec.getOutputFormat(output)
                        require(!pcm.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                            pcm.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                        val buffer = requireNotNull(codec.getOutputBuffer(output))
                        buffer.position(info.offset)
                        val bytes = ByteArray(info.size)
                        buffer.get(bytes)
                        scanner.append(bytes, info.presentationTimeUs / 1000,
                            pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE), pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } finally {
                    codec.releaseOutputBuffer(output, false)
                }
            }
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
}
