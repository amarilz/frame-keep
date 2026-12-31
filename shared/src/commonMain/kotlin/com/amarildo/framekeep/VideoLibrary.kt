package com.amarildo.framekeep

import kotlinx.serialization.json.*
import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.Source

internal data class Video(
    val id: String,
    val name: String,
    val durationMs: Long,
    val resume: ResumePoint = ResumePoint(),
)

internal class VideoLibrary(private val directory: Path) {
    private val files = FileSystem.SYSTEM
    private val index = directory / "library.json"
    private val entries = mutableListOf<Video>()
    val videos: List<Video> get() = entries.toList()
    var skipSilence = false
        private set
    var speed = PlaybackSpeed()
        private set

    init {
        files.createDirectories(directory)
        if (files.exists(index)) {
            val root = Json.parseToJsonElement(files.read(index) { readUtf8() }).jsonObject
            skipSilence = root["skipSilence"]?.jsonPrimitive?.boolean ?: false
            speed = PlaybackSpeed(root.getValue("speed").jsonPrimitive.int)
            for (item in root.getValue("videos").jsonArray) {
                val fields = item.jsonObject
                entries.add(Video(
                    fields.getValue("id").jsonPrimitive.content,
                    fields.getValue("name").jsonPrimitive.content,
                    fields.getValue("duration").jsonPrimitive.long,
                    ResumePoint(
                        fields.getValue("position").jsonPrimitive.long,
                        fields.getValue("completed").jsonPrimitive.boolean,
                    ),
                ))
            }
        }
    }

    private fun extension(name: String): String {
        val suffix = name.substringAfterLast('.', "").lowercase()
        return if (suffix.matches(Regex("[a-z0-9]{1,8}"))) suffix else "mp4"
    }

    private fun temp(name: String) = directory / "import.${extension(name)}"

    fun path(video: Video): Path {
        val legacy = directory / video.id
        return if (files.exists(legacy)) legacy else directory / "${video.id}.${extension(video.name)}"
    }

    fun importVideo(name: String, source: Source, inspect: (Path) -> Long): Video =
        commitImport(prepareImport(name, source, inspect = inspect))

    fun prepareImport(name: String, source: Source, existing: List<Video> = videos,
                      inspect: (Path) -> Long): Video {
        val temp = temp(name)
        try {
            val content = HashingSource.sha256(source)
            try {
                files.write(temp) { writeAll(content) }
            } finally {
                content.close()
            }
            val id = content.hash.hex()
            existing.firstOrNull { it.id == id }?.let {
                files.delete(temp)
                return it
            }
            val duration = inspect(temp)
            require(duration > 0) { "Invalid video duration" }
            return Video(id, name, duration)
        } catch (e: Exception) {
            files.delete(temp)
            throw e
        }
    }

    fun commitImport(video: Video): Video {
        val temp = temp(video.name)
        entries.firstOrNull { it.id == video.id }?.let {
            files.delete(temp)
            return it
        }
        files.atomicMove(temp, path(video))
        save(listOf(video) + entries, speed)
        return video
    }

    fun updateSkipSilence(enabled: Boolean) = save(videos, speed, enabled)

    fun updateSpeed(value: PlaybackSpeed) = save(videos, value)

    fun updatePosition(id: String, point: ResumePoint, moveToTop: Boolean = false) {
        val video = entries.first { it.id == id }
        require(point.positionMs in 0..video.durationMs)
        val updated = video.copy(resume = point)
        val ordered = if (moveToTop) {
            listOf(updated) + entries.filterNot { it.id == id }
        } else {
            entries.map { if (it.id == id) updated else it }
        }
        save(ordered, speed)
    }

    fun delete(id: String) {
        val video = entries.first { it.id == id }
        save(entries.filterNot { it.id == id }, speed)
        files.delete(path(video))
    }

    private fun save(updated: List<Video>, rate: PlaybackSpeed, skip: Boolean = skipSilence) {
        val root = buildJsonObject {
            put("speed", rate.tenths)
            put("skipSilence", skip)
            putJsonArray("videos") {
                for (video in updated) {
                    addJsonObject {
                        put("id", video.id)
                        put("name", video.name)
                        put("duration", video.durationMs)
                        put("position", video.resume.positionMs)
                        put("completed", video.resume.completed)
                    }
                }
            }
        }
        val temp = directory / "library.tmp"
        files.write(temp) { writeUtf8(root.toString()) }
        files.atomicMove(temp, index)
        entries.clear()
        entries.addAll(updated)
        speed = rate
        skipSilence = skip
    }
}
