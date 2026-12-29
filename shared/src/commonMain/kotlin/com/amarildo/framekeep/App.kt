package com.amarildo.framekeep

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle

@Composable
internal expect fun VideoSurface(platform: VideoPlatform, preview: Boolean, modifier: Modifier)

@Composable
internal expect fun VideoThumbnail(platform: VideoPlatform, path: String, modifier: Modifier)

@Composable
fun App(model: FrameKeep, version: String) {
    val queue by model.queue.state.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.setForeground(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.setForeground(false) }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFB4E68B), onPrimary = Color(0xFF163608),
        background = Color(0xFF101416), surface = Color(0xFF1C2325),
        surfaceVariant = Color(0xFF2A3235),
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                model.settings -> EmailSettings(model.vault, { model.settings = false }, model.queue::settingsSaved)
                model.outbox -> OutboxScreen(model, queue)
                else -> Column(Modifier.safeContentPadding().padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text("Frame Keep", style = MaterialTheme.typography.headlineSmall)
                            Text(version, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton({ model.outbox = true }, enabled = !model.busy) {
                            Text(when {
                                queue.problem.isNotEmpty() -> "Send failed"
                                queue.sending != null -> "Sending…"
                                queue.clips.isNotEmpty() -> "Outbox (${queue.clips.size})"
                                queue.sent -> "Sent ✓"
                                else -> "Outbox"
                            })
                        }
                    }
                    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val video = model.active
                    val clip = model.selection
                    when {
                        video == null || !model.playerVisible -> LibraryScreen(model, video)
                        clip == null -> Column(Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) { PlayerScreen(model, video) }
                        else -> ClipEditor(model, clip)
                    }
                }
            }
            if (model.error.isNotEmpty()) AlertDialog(
                onDismissRequest = { model.error = "" }, text = { Text(model.error) },
                confirmButton = { TextButton({ model.error = "" }) { Text("OK") } },
            )
        }
    }
}

@Composable
private fun ColumnScope.LibraryScreen(model: FrameKeep, active: Video?) {
    var deleting by remember { mutableStateOf<Video?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button(model.platform::pickVideo, enabled = !model.busy) { Text("Import video") }
        Spacer(Modifier.weight(1f))
        TextButton({ model.settings = true }) { Text("Email settings") }
    }
    if (model.videos.isEmpty()) Text("Import a video from Files or share one with Frame Keep.")
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(model.videos, key = { it.id }) { video ->
            val completed = video.resume.completed
            val color = if (completed) Color(0xFF929A9D) else MaterialTheme.colorScheme.onSurface
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                .clickable(enabled = !model.busy) { model.open(video) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                VideoThumbnail(model.platform, model.videoPath(video), Modifier.size(72.dp, 52.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(video.name, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (completed) "Completed" else "${clock(video.resume.positionMs)} / ${clock(video.durationMs)}",
                        style = MaterialTheme.typography.bodySmall, color = color)
                    LinearProgressIndicator({ video.resume.positionMs.toFloat() / video.durationMs },
                        Modifier.fillMaxWidth(), color = if (completed) color else MaterialTheme.colorScheme.primary)
                }
                TextButton({ deleting = video }, enabled = !model.busy) { Text("Delete") }
            }
        }
    }
    if (active != null) MiniPlayer(model, active)
    deleting?.let { video ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete video?") },
            text = { Text(video.name) }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
            confirmButton = { TextButton({ model.remove(video); deleting = null }) { Text("Delete") } })
    }
}

@Composable
private fun PlayerScreen(model: FrameKeep, video: Video) {
    TextButton(model::showLibrary, enabled = !model.busy) { Text("Library") }
    Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
    VideoSurface(model.platform, false, Modifier.fillMaxWidth().aspectRatio(16f / 9).background(Color.Black))
    var dragging by remember(video.id) { mutableStateOf<Float?>(null) }
    val position = dragging?.toLong() ?: model.positionMs
    Slider(position.toFloat(), { dragging = it }, valueRange = 0f..video.durationMs.toFloat(),
        onValueChangeFinished = { dragging?.let { model.seek(it.toLong()) }; dragging = null })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(clock(position), Modifier.weight(1f))
        val remaining = model.speed.remainingTimeMs(video.durationMs, position)
        Text("${clock(remaining)} left", color = MaterialTheme.colorScheme.primary)
        Text(clock(video.durationMs), Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        OutlinedButton({ model.seek(model.positionMs - 15000) }) { Text("−15 s") }
        Button(model::togglePlayback) { Text(if (model.playing) "Pause" else "Play") }
        OutlinedButton({ model.seek(model.positionMs + 15000) }) { Text("+15 s") }
    }
    SpeedControls(model)
    Button(model::edit, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Create clip") }
}

@Composable
private fun SpeedControls(model: FrameKeep) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ model.changeSpeed(false) }, enabled = model.speed.tenths > 10) { Text("−") }
        Text("${model.speed.rate}×", Modifier.padding(horizontal = 24.dp))
        OutlinedButton({ model.changeSpeed(true) }, enabled = model.speed.tenths < 30) { Text("+") }
    }
}

@Composable
private fun MiniPlayer(model: FrameKeep, video: Video) {
    var showSpeed by remember(video.id) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { model.open(video) },
                    verticalAlignment = Alignment.CenterVertically) {
                    VideoThumbnail(model.platform, model.videoPath(video), Modifier.size(48.dp, 36.dp))
                    Text(video.name, Modifier.weight(1f).padding(horizontal = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val remaining = model.speed.remainingTimeMs(video.durationMs, model.positionMs)
                    Text("${clock(remaining)} left", color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium)
                }
                TextButton(model::closeVideo, modifier = Modifier.width(48.dp),
                    contentPadding = PaddingValues(0.dp)) { Text("×", style = MaterialTheme.typography.titleLarge) }
            }
            LinearProgressIndicator({ model.positionMs.toFloat() / video.durationMs }, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton({ model.seek(model.positionMs - 15000) }, contentPadding = PaddingValues(4.dp)) {
                    Text("−15 s")
                }
                Button(model::togglePlayback, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(if (model.playing) "Pause" else "Play")
                }
                TextButton({ model.seek(model.positionMs + 15000) }, contentPadding = PaddingValues(4.dp)) {
                    Text("+15 s")
                }
                TextButton({ showSpeed = !showSpeed }, contentPadding = PaddingValues(4.dp)) {
                    Text("${model.speed.rate}×")
                }
            }
            if (showSpeed) SpeedControls(model)
        }
    }
}

@Composable
private fun OutboxScreen(model: FrameKeep, state: QueueState) {
    Column(Modifier.safeContentPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton({ model.outbox = false }) { Text("Back") }
        Text("Outbox", style = MaterialTheme.typography.headlineMedium)
        TextButton({ model.settings = true }) { Text(if (state.configured) "Email settings" else "Set up email") }
        if (state.problem.isNotEmpty()) {
            Text(state.problem, color = MaterialTheme.colorScheme.error)
            Button(model.queue::retry) { Text("Retry") }
        }
        if (state.clips.isEmpty()) Text(if (state.sent) "Clip sent" else "No pending clips")
        LazyColumn {
            items(state.clips, key = { it.name }) { clip ->
                Text(clip.subject)
                Text("${clip.status} · ${videoSize(clip.size ?: 0L)}")
                TextButton({ model.queue.delete(clip.name) }, enabled = clip.name != state.sending) { Text("Remove") }
            }
        }
    }
}
