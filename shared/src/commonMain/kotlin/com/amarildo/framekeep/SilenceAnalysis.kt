package com.amarildo.framekeep

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.*
import framekeep.shared.generated.resources.Res

/** One decoder at a time. All queue changes and sidecar commits run on the main dispatcher. */
internal class SilenceAnalysis(
    private val scope: CoroutineScope,
    private val library: VideoLibrary,
    private val store: SilenceStore,
    private val decode: (String, Long, SilenceScanner, () -> Boolean) -> Unit,
) {
    private val indexes = mutableStateMapOf<String, SilenceIndex>()
    private val failed = mutableStateMapOf<String, Boolean>()
    private var weights: FloatArray? = null
    private var preferred: Video? = null
    private var foreground = false
    private var current: Video? = null
    private val livePercent = mutableIntStateOf(0)
    private var worker: Job? = null
    private val restoring = mutableStateOf(true)

    init {
        val savedVideos = library.videos
        scope.launch {
            val saved = withContext(Dispatchers.IO) { savedVideos.associate { it.id to store.load(it) } }
            // A video may have been deleted while its index was being read.
            for (video in library.videos) {
                saved[video.id]?.let { indexes[video.id] = it }
            }
            restoring.value = false
            schedule()
        }
    }

    fun index(video: Video): SilenceIndex? = indexes[video.id]
    fun loading(video: Video) = restoring.value && index(video) == null
    fun unavailable(video: Video) = failed[video.id] == true
    fun percent(video: Video): Int {
        val saved = analysisPercent(index(video)?.throughMs ?: 0, video.durationMs)
        return if (current?.id == video.id) maxOf(saved, livePercent.intValue) else saved
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (!value) worker?.cancel()
        else schedule()
    }

    fun prioritize(video: Video?) {
        preferred = video
        if (video != null && current?.id != video.id && needsAnalysis(video)) worker?.cancel()
        schedule()
    }

    fun remove(video: Video) {
        if (current?.id == video.id) worker?.cancel()
        if (preferred?.id == video.id) preferred = null
        indexes.remove(video.id)
        failed.remove(video.id)
        store.delete(video)
    }

    private fun needsAnalysis(video: Video) =
        !unavailable(video) && index(video)?.throughMs != video.durationMs

    fun schedule() {
        if (restoring.value || !foreground || worker != null || !scope.isActive) return
        val video = preferred?.takeIf(::needsAnalysis) ?: library.videos.firstOrNull(::needsAnalysis) ?: return
        current = video
        livePercent.intValue = 0
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val task = coroutineContext.job
            try {
                val initial = index(video) ?: withContext(Dispatchers.IO) { store.load(video) }
                indexes[video.id] = initial
                if (initial.throughMs == video.durationMs) return@launch
                val result = withContext(Dispatchers.IO) {
                    val parameters = weights ?: SpeechDetector.weights(Res.readBytes("files/silero-16k.bin"))
                        .also { weights = it }
                    val detector = SpeechDetector(parameters)
                    val scanner = SilenceScanner(video.durationMs, initial,
                        hasSpeech = { detector.probability(it) >= 0.35f },
                        progress = { percent ->
                            scope.launch { if (task.isActive) livePercent.intValue = percent }
                        },
                    ) { partial ->
                        scope.launch {
                            if (task.isActive) commit(video, partial)
                        }
                    }
                    decode(library.path(video).toString(), initial.throughMs, scanner) { task.isActive }
                    task.ensureActive()
                    scanner.finish()
                }
                commit(video, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed[video.id] = true
            } finally {
                worker = null
                current = null
                schedule()
            }
        }
        worker = job
        job.start()
    }

    private fun commit(video: Video, index: SilenceIndex) {
        try {
            store.save(video, index)
            indexes[video.id] = index
        } catch (_: Exception) {
            failed[video.id] = true
            worker?.cancel()
        }
    }
}
