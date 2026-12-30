package com.amarildo.framekeep

import kotlinx.cinterop.*
import platform.Foundation.NSData
import platform.posix.memcpy

class AppleAudioSink internal constructor(private val scanner: SilenceScanner, private val running: () -> Boolean) {
    val cancelled get() = !running()

    @OptIn(ExperimentalForeignApi::class)
    fun append(data: NSData, timeMs: Long, sampleRate: Int, channels: Int) {
        if (cancelled || data.length == 0UL) return
        val bytes = ByteArray(data.length.toInt())
        bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        scanner.append(bytes, timeMs, sampleRate, channels)
    }
}

internal actual fun scanAudio(
    platform: VideoPlatform, path: String, startMs: Long, scanner: SilenceScanner, running: () -> Boolean,
) {
    check((platform as AppleVideoPlatform).readAudio(path, startMs, AppleAudioSink(scanner, running)))
}
