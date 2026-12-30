package com.amarildo.framekeep

import kotlin.math.sin
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.*
import okio.Buffer
import okio.FileSystem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope

class SilenceTest {
    @Test
    fun reopeningRestoresAllSavedIndexesBeforePlaybackOrDecoding() = runBlocking {
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "restore-${Random.nextLong()}"
        try {
            val library = VideoLibrary(directory)
            val store = SilenceStore(directory)
            val first = library.importVideo("a.mp4", Buffer().writeUtf8("a")) { 10000 }
            val second = library.importVideo("b.mp4", Buffer().writeUtf8("b")) { 20000 }
            store.save(first, SilenceIndex(10000, ranges = listOf(Silence(1000, 4000))))
            store.save(second, SilenceIndex(10000))
            val analysis = coroutineScope {
                SilenceAnalysis(this, VideoLibrary(directory), store) { _, _, _, _ ->
                    error("Restoring the library must not decode video")
                }
            }
            assertEquals(3L, analysis.index(first)?.pauseSeconds)
            assertEquals(first.durationMs, analysis.index(first)?.throughMs)
            assertEquals(50, analysis.percent(second))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    @Test
    fun pauseSecondsRoundsTheCombinedDurationOfAllIntervals() {
        val index = SilenceIndex(ranges = listOf(Silence(150, 1450), Silence(3000, 4300)))
        assertEquals(3L, index.pauseSeconds)
        assertEquals(0L, SilenceIndex().pauseSeconds)
    }

    @Test
    fun reportsProgressBetweenCheckpointsAndReservesCompletionForTheSavedIndex() {
        val updates = mutableListOf<Int>()
        val scanner = SilenceScanner(3200, SilenceIndex(1600), ::isSpeech, updates::add) {
            error("No checkpoint expected before ten seconds")
        }
        scanner.append(pcm(1600) { 0 }, 1600, 8000, 1)
        assertEquals(51, updates.first())
        assertEquals(99, updates.last())
        assertEquals(3200L, scanner.finish().throughMs)
    }

    private fun pcm(ms: Int, sample: (Int) -> Int): ByteArray {
        val buffer = Buffer()
        repeat(ms * 8) { buffer.writeShortLe(sample(it)) }
        return buffer.readByteArray()
    }

    private fun isSpeech(samples: FloatArray) = samples.any { abs(it) > 0.0007f }

    @Test
    fun preservesSpeechAndSkipsOnlyLongPauses() {
        val scanner = SilenceScanner(6000, SilenceIndex(), ::isSpeech) {}
        val noise = Random(23)
        scanner.append(pcm(1024) { (30 * sin(it * 0.15)).toInt() }, 0, 8000, 1)
        scanner.append(pcm(2016) { noise.nextInt(-12, 13) }, 1024, 8000, 1)
        scanner.append(pcm(960) { 900 }, 3040, 8000, 1)
        scanner.append(pcm(992) { 0 }, 4000, 8000, 1)
        scanner.append(pcm(1008) { 900 }, 4992, 8000, 1)
        val index = scanner.finish()
        assertEquals(listOf(Silence(1174, 2890)), index.ranges)
        assertNull(index.skipTarget(1173))
        assertEquals(2890L, index.skipTarget(1174))
        assertNull(index.skipTarget(2890))
        assertEquals(3110L, index.remainingMs(6000, 1700))
        assertEquals(3000L, PlaybackSpeed(20).remainingTimeMs(index.remainingMs(6000, 0), 0))
    }

    @Test
    fun skipsOneSecondPauseWithBothMargins() {
        val scanner = SilenceScanner(1000, SilenceIndex(), ::isSpeech) {}
        scanner.append(pcm(1000) { 0 }, 0, 8000, 1)
        assertEquals(listOf(Silence(150, 850)), scanner.finish().ranges)
    }

    @Test
    fun resumesAnUnfinishedPauseAndReusesAnalysisAfterToggling() {
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "silence-${Random.nextLong()}"
        try {
            val library = VideoLibrary(directory)
            val video = library.importVideo("a.mp4", Buffer().writeUtf8("video")) { 15000 }
            library.updatePosition(video.id, ResumePoint(2500))
            val store = SilenceStore(directory)
            val first = SilenceScanner(video.durationMs, SilenceIndex(), ::isSpeech) { store.save(video, it) }
            first.append(pcm(11000) { 0 }, 0, 8000, 1)
            val saved = store.load(video)
            assertEquals(10016L, saved.throughMs)
            val resumed = SilenceScanner(video.durationMs, saved, ::isSpeech) {}
            resumed.append(pcm(5000) { 0 }, 10000, 8000, 1)
            val finished = resumed.finish()
            assertEquals(listOf(Silence(150, 14850)), finished.ranges)
            store.save(video, finished)
            library.updateSkipSilence(true)
            library.updateSkipSilence(false)
            assertFalse(VideoLibrary(directory).skipSilence)
            library.updateSkipSilence(true)
            assertTrue(VideoLibrary(directory).skipSilence)
            assertEquals(finished, store.load(video))
            assertEquals(2500L, VideoLibrary(directory).videos.single().resume.positionMs)
            val legacy = directory / "${video.id}.silence.json"
            for (version in 1..2) {
                FileSystem.SYSTEM.write(legacy) { writeUtf8("""{"version":$version,"through":15000,"ranges":[]}""") }
                assertEquals(SilenceIndex(), store.load(video))
            }
            store.delete(video)
            assertEquals(SilenceIndex(), store.load(video))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }
}
