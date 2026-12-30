package com.amarildo.framekeep

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import framekeep.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal expect fun VideoSurface(platform: VideoPlatform, preview: Boolean, modifier: Modifier)

@Composable
internal expect fun VideoThumbnail(platform: VideoPlatform, path: String, midpointMs: Long, modifier: Modifier)

@Composable
fun App(model: FrameKeep, version: String) {
    val queue by model.queue.state.collectAsState()
    val libraryScroll = rememberLazyListState()
    LaunchedEffect(model.importRevision) {
        if (model.importRevision > 0) libraryScroll.scrollToItem(0)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.setForeground(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.setForeground(false) }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFFF9968), onPrimary = Color(0xFF30180D),
        background = Color(0xFF191715), surface = Color(0xFF25211E),
        surfaceVariant = Color(0xFF39332F), onSurface = Color(0xFFF6F0EA),
        onSurfaceVariant = Color(0xFFC1B6AC), outline = Color(0xFF82766E),
        secondaryContainer = Color(0xFF3A2D26), onSecondaryContainer = Color(0xFFFFAA80),
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                model.settings -> EmailSettings(model.vault, { model.settings = false }, model.queue::settingsSaved)
                model.outbox -> OutboxScreen(model, queue)
                else -> Column(Modifier.safeContentPadding().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val video = model.active
                    val clip = model.selection
                    if (clip != null) {
                        ClipEditor(model, clip)
                    } else {
                        Header(model, version, queue)
                        if (video != null && model.playerVisible) {
                            VideoSurface(model.platform, false, Modifier.weight(1f).fillMaxWidth()
                                .clip(MaterialTheme.shapes.large).background(Color.Black))
                        } else {
                            LibraryScreen(model, libraryScroll)
                        }
                        if (video != null) PlaybackControls(model, video)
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
private fun Header(model: FrameKeep, version: String, queue: QueueState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (model.playerVisible) {
            TextButton(model::showLibrary, enabled = !model.busy, contentPadding = PaddingValues(0.dp)) {
                Icon(painterResource(Res.drawable.chevron_left), null)
                Text("Library")
            }
            Spacer(Modifier.weight(1f))
            TextButton(model::edit, enabled = !model.busy) { Text("Create clip") }
        } else {
            Row(Modifier.weight(1f)) {
                Text("Frame Keep", Modifier.alignByBaseline(), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold)
                if (version.isNotBlank()) {
                    Text("v$version", Modifier.alignByBaseline().padding(start = 6.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (model.videos.isNotEmpty()) {
                IconButton(model.platform::pickVideo, enabled = !model.busy) {
                    Icon(painterResource(Res.drawable.add), "Import video", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        val status = queue.outboxAlert
        IconButton({ model.outbox = true }, enabled = !model.busy) {
            BadgedBox(badge = {
                if (status != null) {
                    Badge(containerColor = MaterialTheme.colorScheme.primary)
                }
            }) {
                Icon(painterResource(Res.drawable.outbox), status ?: "Outbox")
            }
        }
    }
}

@Composable
private fun ColumnScope.LibraryScreen(model: FrameKeep, scroll: LazyListState) {
    var selected by remember { mutableStateOf<Video?>(null) }
    var deleting by remember { mutableStateOf<Video?>(null) }
    if (model.videos.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(model.platform::pickVideo, enabled = !model.busy) { Text("Import video") }
        }
        return
    }
    LazyColumn(Modifier.weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(model.videos, key = { it.id }) { video ->
            val completed = video.resume.completed
            val color = if (completed) Color(0xFF968C84) else MaterialTheme.colorScheme.onSurface
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                .combinedClickable(
                    enabled = !model.busy,
                    onLongClickLabel = "Video actions",
                    onLongClick = { selected = video },
                    onClick = { model.open(video) },
                ).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                VideoThumbnail(model.platform, model.videoPath(video), video.durationMs / 2,
                    Modifier.size(76.dp, 52.dp).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(video.name, color = color)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(if (completed) "Completed" else "${clock(video.resume.positionMs)} / ${clock(video.durationMs)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AnalysisIndicator(model, video)
                        }
                    }
                    LinearProgressIndicator({ video.resume.positionMs.toFloat() / video.durationMs },
                        Modifier.fillMaxWidth().height(2.dp), color = if (completed) color else MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    selected?.let { video ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    TextButton({
                        model.setWatched(video, !video.resume.completed)
                        selected = null
                    }) { Text(if (video.resume.completed) "Mark as unwatched" else "Mark as watched") }
                    TextButton({ selected = null; deleting = video }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton({ selected = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { video ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete video?") },
            text = { Text(video.name) }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
            confirmButton = { TextButton({ model.remove(video); deleting = null }) { Text("Delete") } })
    }
}

@Composable
private fun AnalysisIndicator(model: FrameKeep, video: Video) {
    val status = model.analysisStatus(video)
    val tint = when {
        status == null -> MaterialTheme.colorScheme.primary
        model.analysisUnavailable(video) -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Icon(painterResource(Res.drawable.audio_analysis), status ?: "Audio analyzed", Modifier.size(16.dp), tint)
    if (status == null) {
        Icon(painterResource(Res.drawable.check), null, Modifier.size(15.dp), tint)
        Text("${model.pauseSeconds(video)} s saved", Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = tint)
    } else {
        Text(if (model.analysisUnavailable(video)) "!" else model.analysisProgress(video),
            Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

@Composable
private fun SpeedControls(model: FrameKeep, video: Video) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        IconButton({ model.changeSpeed(false) }, enabled = model.speed.tenths > 10) {
            Icon(painterResource(Res.drawable.remove), "Decrease speed")
        }
        Text("${model.speed.rate}×", Modifier.padding(horizontal = 24.dp))
        IconButton({ model.changeSpeed(true) }, enabled = model.speed.tenths < 30) {
            Icon(painterResource(Res.drawable.add), "Increase speed")
        }
    }
    Row(Modifier.fillMaxWidth().toggleable(model.skipSilence, role = Role.Switch,
        onValueChange = model::setSkipSilence), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Skip pauses")
            model.pauseSummary(video)?.let {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            model.analysisStatus(video)?.let {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = model.skipSilence, onCheckedChange = null)
    }
}

@Composable
private fun PlaybackControls(model: FrameKeep, video: Video) {
    var showSpeed by remember(video.id) { mutableStateOf(false) }
    var dragging by remember(video.id) { mutableStateOf<Float?>(null) }
    val position = dragging?.toLong() ?: model.positionMs
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable {
                    if (model.playerVisible) model.showLibrary() else model.open(video)
                },
                    verticalAlignment = Alignment.CenterVertically) {
                    VideoThumbnail(model.platform, model.videoPath(video), video.durationMs / 2,
                        Modifier.size(48.dp, 36.dp).clip(RoundedCornerShape(6.dp)))
                    Text(video.name, Modifier.weight(1f).padding(horizontal = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${model.remainingTime(video, position)} left", color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium)
                }
                IconButton(model::closeVideo) {
                    Icon(painterResource(Res.drawable.close), "Stop playback")
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(position), style = MaterialTheme.typography.labelMedium)
                Slider(position.toFloat(), { dragging = it }, Modifier.weight(1f).padding(horizontal = 8.dp),
                    valueRange = 0f..video.durationMs.toFloat(),
                    onValueChangeFinished = { dragging?.let { model.seek(it.toLong()) }; dragging = null })
                Text(clock(video.durationMs), style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                SkipButton(forward = false) { model.seek(model.positionMs - 15000) }
                FilledIconButton(model::togglePlayback, modifier = Modifier.size(44.dp)) {
                    val icon = if (model.playing) Res.drawable.pause else Res.drawable.play
                    Icon(painterResource(icon), if (model.playing) "Pause" else "Play")
                }
                SkipButton(forward = true) { model.seek(model.positionMs + 15000) }
                TextButton({ showSpeed = !showSpeed }, contentPadding = PaddingValues(4.dp)) {
                    Icon(painterResource(Res.drawable.speed), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${model.speed.rate}×")
                }
            }
            if (showSpeed) SpeedControls(model, video)
        }
    }
}

@Composable
private fun SkipButton(forward: Boolean, onClick: () -> Unit) {
    val icon = if (forward) Res.drawable.forward_15 else Res.drawable.rewind_15
    val label = if (forward) "Forward 15 seconds" else "Back 15 seconds"
    IconButton(onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), label, Modifier.size(32.dp))
            Text("15", style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clearAndSetSemantics {})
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
