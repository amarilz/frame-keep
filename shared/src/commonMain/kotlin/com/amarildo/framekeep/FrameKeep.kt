package com.amarildo.framekeep

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import okio.FileSystem
import okio.Path.Companion.toPath


interface VideoPlatform {
    fun pickVideo()
    fun inspect(path: String): Long
    fun open(path: String, title: String, positionMs: Long, speed: Float)
    fun play(speed: Float)
    fun pause()
    fun seek(positionMs: Long)
    fun close()
    val positionMs: Long
    val playing: Boolean
    val completed: Boolean
    fun preview(path: String, startMs: Long, endMs: Long, loop: Boolean)
    fun stopPreview()
    fun export(path: String, output: String, startMs: Long, endMs: Long, compress: Boolean,
               finished: (Boolean) -> Unit)
}

internal fun clock(ms: Long): String {
    val seconds = ms / 1000
    val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:$minutes:$remainder" else "$minutes:$remainder"
}

internal fun clipSubject(name: String, selection: ClipSelection): String {
    val range = "${clock(selection.startMs)}–${clock(selection.endMs)}"
    var title = name.replace(Regex("[\\r\\n]+"), " ")
    while (title.encodeToByteArray().size > 75) title = title.dropLast(1)
    return "[Frame Keep] $title · $range"
}

internal const val MAX_ATTACHMENT_BYTES = 18_000_000L

class FrameKeep(directory: String, internal val platform: VideoPlatform,
                internal val vault: SettingsVault, factory: SmtpConnectionFactory) {
    private val root = directory.toPath()
    private val fs = FileSystem.SYSTEM
    private val library = VideoLibrary(root / "videos")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val analysis = SilenceAnalysis(scope, library, SilenceStore(root / "videos")) { path, start, scanner, running ->
        scanAudio(platform, path, start, scanner, running)
    }
    internal var skipSilence by mutableStateOf(library.skipSilence)
        private set
    private val draft = root / "draft.mp4"
    internal val queue = DeliveryQueue((root / "outbox").toString(), vault, factory)
    internal var videos by mutableStateOf(library.videos)
        private set
    internal var importRevision by mutableIntStateOf(0)
        private set
    internal var speed by mutableStateOf(library.speed)
        private set
    internal var active by mutableStateOf<Video?>(null)
        private set
    internal var playerVisible by mutableStateOf(false)
        private set
    internal var positionMs by mutableLongStateOf(0L)
        private set
    internal var playing by mutableStateOf(false)
        private set
    internal var busy by mutableStateOf(false)
        private set
    internal var error by mutableStateOf("")
    internal var selection by mutableStateOf<ClipSelection?>(null)
        private set
    internal var actualBytes by mutableStateOf<Long?>(null)
        private set
    internal var settings by mutableStateOf(false)
    internal var outbox by mutableStateOf(false)
    internal fun videoPath(video: Video) = library.path(video).toString()
    internal val videoBytes get() = fs.metadata(library.path(checkNotNull(active))).size ?: 0L
    private var resumeAfterEditor = false
    private var saved = ResumePoint()

    init {
        fs.delete(draft)
        queue.setForeground(true)
        analysis.setForeground(true)
        scope.launch {
            while (isActive) {
                delay(if (skipSilence && playing && selection == null) 50 else 200)
                if (active != null && selection == null) sample()
            }
        }
    }

    val canGoBack get() = settings || outbox || playerVisible || busy

    fun back() {
        when {
            busy -> return
            settings -> settings = false
            outbox -> outbox = false
            selection != null -> exitEditor()
            else -> showLibrary()
        }
    }

    fun setForeground(value: Boolean) {
        queue.setForeground(value)
        analysis.setForeground(value)
        if (!value && active != null && selection == null) {
            sample()
            checkpoint()
        }
    }

    fun importVideo(name: String, path: String, finished: (Boolean) -> Unit) {
        importSource(name, { fs.source(path.toPath()) }, finished)
    }

    internal fun importSource(name: String, source: () -> okio.Source, finished: (Boolean) -> Unit) {
        if (busy || selection != null) {
            error = "Finish the current operation before importing another video."
            finished(false)
            return
        }
        busy = true
        scope.launch {
            var success = false
            try {
                val existing = videos
                val video = withContext(Dispatchers.IO) {
                    library.prepareImport(name, source(), existing) { platform.inspect(it.toString()) }
                }
                library.commitImport(video)
                videos = library.videos
                if (existing.none { it.id == video.id }) importRevision++
                analysis.schedule()
                success = true
            } catch (_: Exception) {
                error = "This video could not be imported."
            } finally {
                busy = false
                finished(success)
            }
        }
    }

    internal fun restoreSession(id: String) {
        val video = videos.firstOrNull { it.id == id } ?: return
        active = video
        analysis.prioritize(video)
        playerVisible = true
        saved = video.resume
        sample()
    }

    internal fun release() {
        setForeground(false)
        platform.stopPreview()
        scope.cancel()
    }

    internal fun showLibrary() {
        sample()
        checkpoint()
        playerVisible = false
    }

    internal fun open(video: Video) {
        if (active?.id == video.id && !platform.completed) {
            playerVisible = true
            return
        }
        closeVideo()
        playerVisible = true
        val point = library.videos.first { it.id == video.id }.resume.onPlay()
        active = video
        analysis.prioritize(video)
        saved = point
        positionMs = point.positionMs
        playing = true
        library.updatePosition(video.id, point, moveToTop = true)
        videos = library.videos
        platform.open(videoPath(video), video.name, positionMs, speed.rate)
    }

    private fun sample() {
        val video = active ?: return
        val wasPlaying = playing
        val done = platform.completed
        playing = platform.playing
        positionMs = if (done) video.durationMs else platform.positionMs.coerceIn(0, video.durationMs)
        if (playing && skipSilence) {
            analysis.index(video)?.skipTarget(positionMs)?.let { target ->
                positionMs = target
                platform.seek(target)
            }
        }
        if (done != saved.completed || wasPlaying && !playing || kotlin.math.abs(positionMs - saved.positionMs) >= 3000) {
            checkpoint()
        }
    }

    private fun checkpoint() {
        val video = active ?: return
        if (selection != null) return
        val point = ResumePoint(positionMs, platform.completed)
        if (point == saved) return
        library.updatePosition(video.id, point)
        saved = point
        videos = library.videos
    }

    internal fun closeVideo() {
        if (active == null) return
        sample()
        checkpoint()
        platform.close()
        active = null
        analysis.prioritize(null)
        playerVisible = false
        playing = false
    }

    internal fun setWatched(video: Video, watched: Boolean) {
        if (busy) return
        if (active?.id == video.id) closeVideo()
        val point = if (watched) ResumePoint(video.durationMs, completed = true) else ResumePoint()
        library.updatePosition(video.id, point)
        videos = library.videos
    }

    internal fun remove(video: Video) {
        if (busy) return
        if (active?.id == video.id) closeVideo()
        library.delete(video.id)
        analysis.remove(video)
        videos = library.videos
    }

    fun togglePlayback() {
        if (active == null || selection != null) return
        if (platform.playing) {
            platform.pause()
            sample()
            checkpoint()
        } else {
            if (platform.completed) seek(0)
            platform.play(speed.rate)
        }
    }

    internal fun seek(target: Long) {
        val video = active ?: return
        positionMs = target.coerceIn(0, video.durationMs)
        platform.seek(positionMs)
        checkpoint()
    }

    internal fun setSkipSilence(enabled: Boolean) {
        library.updateSkipSilence(enabled)
        skipSilence = enabled
    }

    internal fun analysisUnavailable(video: Video) = analysis.unavailable(video)
    internal fun analysisProgress(video: Video) =
        if (analysis.loading(video)) "…" else "${analysis.percent(video)}%"
    internal fun pauseSeconds(video: Video) = analysis.index(video)?.pauseSeconds ?: 0L

    internal fun analysisStatus(video: Video): String? = when {
        analysis.unavailable(video) -> "Audio analysis unavailable"
        analysis.loading(video) -> "Loading audio analysis…"
        analysis.index(video)?.throughMs != video.durationMs -> "Analyzing audio… ${analysis.percent(video)}%"
        else -> null
    }

    internal fun pauseSummary(video: Video): String? {
        val index = analysis.index(video) ?: return null
        val suffix = if (index.throughMs < video.durationMs) " so far" else ""
        return "${index.pauseSeconds} s of pauses$suffix"
    }

    internal fun remainingTime(video: Video, position: Long): String {
        if (!skipSilence) return clock(speed.remainingTimeMs(video.durationMs, position))
        val remaining = analysis.index(video)?.remainingMs(video.durationMs, position) ?: video.durationMs - position
        val prefix = if (analysisStatus(video) != null) "≈" else ""
        return prefix + clock(speed.remainingTimeMs(remaining, 0))
    }

    internal fun changeSpeed(faster: Boolean) {
        speed = if (faster) speed.increase() else speed.decrease()
        library.updateSpeed(speed)
        if (playing) platform.play(speed.rate)
    }

    internal fun edit() {
        val video = active ?: return
        resumeAfterEditor = playing
        platform.pause()
        sample()
        checkpoint()
        preview(ClipSelection.centered(video.durationMs, positionMs), true)
    }

    internal fun preview(clip: ClipSelection, loop: Boolean, edgeMs: Long = clip.startMs) {
        val video = active ?: return
        selection = clip
        actualBytes = null
        platform.preview(videoPath(video), edgeMs, clip.endMs, loop)
    }

    internal fun export(compress: Boolean) {
        val video = active ?: return
        val clip = selection ?: return
        busy = true
        platform.stopPreview()
        fs.delete(draft)
        platform.export(videoPath(video), draft.toString(), clip.startMs, clip.endMs, compress) { success ->
            scope.launch {
                busy = false
                actualBytes = if (success) fs.metadataOrNull(draft)?.size?.takeIf { it > 0 } else null
                if (actualBytes == null) {
                    error = "Could not export this clip."
                    preview(clip, true)
                }
            }
        }
    }

    internal fun send() {
        val clip = selection ?: return
        val video = active ?: return
        if ((actualBytes ?: 0L) !in 1L..MAX_ATTACHMENT_BYTES || !queue.state.value.configured) return
        try {
            queue.enqueue(draft, clip.durationMs, clipSubject(video.name, clip))
            exitEditor()
        } catch (_: Exception) {
            error = "Could not save this clip to the outbox."
        }
    }

    internal fun exitEditor() {
        platform.stopPreview()
        fs.delete(draft)
        selection = null
        actualBytes = null
        if (resumeAfterEditor) platform.play(speed.rate)
    }
}
