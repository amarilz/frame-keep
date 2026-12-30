package com.amarildo.framekeep

import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path

internal class SilenceStore(private val directory: Path) {
    private val version = 2
    private val fs = FileSystem.SYSTEM
    private fun path(video: Video) = directory / "${video.id}.silence.json"
    private fun temp(video: Video) = directory / "${video.id}.silence.tmp"

    fun load(video: Video): SilenceIndex {
        val file = path(video)
        if (!fs.exists(file)) return SilenceIndex()
        return try {
            val root = Json.parseToJsonElement(fs.read(file) { readUtf8() }).jsonObject
            require(root.getValue("version").jsonPrimitive.int == version)
            val through = root.getValue("through").jsonPrimitive.long
            require(through in 0..video.durationMs)
            val quiet = root["quietStart"]?.jsonPrimitive?.long
            require(quiet == null || quiet in 0..through)
            var previous = 0L
            val ranges = root.getValue("ranges").jsonArray.map {
                val pair = it.jsonArray
                val start = pair[0].jsonPrimitive.long
                val end = pair[1].jsonPrimitive.long
                require(start >= previous && end > start && end <= through)
                previous = end
                Silence(start, end)
            }
            SilenceIndex(through, quiet, ranges)
        } catch (_: Exception) {
            SilenceIndex()
        }
    }

    fun save(video: Video, index: SilenceIndex) {
        val root = buildJsonObject {
            put("version", version)
            put("through", index.throughMs)
            index.quietStartMs?.let { put("quietStart", it) }
            putJsonArray("ranges") {
                index.ranges.forEach { range ->
                    addJsonArray { add(range.startMs); add(range.endMs) }
                }
            }
        }
        fs.write(temp(video)) { writeUtf8(root.toString()) }
        fs.atomicMove(temp(video), path(video))
    }

    fun delete(video: Video) {
        fs.delete(path(video))
        fs.delete(temp(video))
    }
}
