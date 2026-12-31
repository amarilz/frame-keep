package com.amarildo.framekeep

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.Buffer
import okio.FileSystem
import kotlin.random.Random

class VideoLibraryTest {
    @Test
    fun reopeningPreservesProgressAndDeduplicatesByContent() {
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "framekeep-${Random.nextLong()}"
        try {
            val library = VideoLibrary(directory)
            val first = library.importVideo("a.mp4", Buffer().writeUtf8("a")) { 50000 }
            val second = library.importVideo("b.mp4", Buffer().writeUtf8("b")) { 40000 }
            library.updatePosition(second.id, ResumePoint(40000, true))
            library.updatePosition(first.id, ResumePoint(12000), moveToTop = true)
            library.updateSpeed(PlaybackSpeed(25))

            val index = directory / "library.json"
            val saved = FileSystem.SYSTEM.read(index) { readUtf8() }
            FileSystem.SYSTEM.write(index) { writeUtf8(saved.replaceFirst("{", "{\"skipSilence\":true,")) }
            val reopened = VideoLibrary(directory)
            assertEquals(saved, FileSystem.SYSTEM.read(index) { readUtf8() })
            assertEquals(2.5f, reopened.speed.rate)
            assertEquals(library.videos, reopened.videos)
            assertEquals(first.id, reopened.videos.first().id)
            val duplicate = reopened.importVideo("renamed.mp4", Buffer().writeUtf8("a")) {
                error("Duplicate should reuse existing metadata")
            }
            assertEquals(ResumePoint(12000), duplicate.resume)
            reopened.delete(first.id)
            assertEquals(listOf(second.id), VideoLibrary(directory).videos.map { it.id })
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    @Test
    fun playbackCheckpointsKeepTheNewlyImportedVideoAtTheTop() {
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "framekeep-${Random.nextLong()}"
        try {
            val library = VideoLibrary(directory)
            val playing = library.importVideo("a.mp4", Buffer().writeUtf8("a")) { 50000 }
            val imported = library.importVideo("b.mp4", Buffer().writeUtf8("b")) { 40000 }
            library.updatePosition(playing.id, ResumePoint(3000))
            val reopened = VideoLibrary(directory)
            assertEquals(imported, reopened.videos.first())
            assertEquals(3000L, reopened.videos.last().resume.positionMs)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }
}
