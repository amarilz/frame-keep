package com.amarildo.framekeep

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToLong

private enum class Handle { START, END, WINDOW }

@Composable
internal fun ClipEditor(model: FrameKeep, clip: ClipSelection) {
    val size = model.actualBytes
    val queue by model.queue.state.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(model::exitEditor, enabled = !model.busy) { Text("Cancel") }
        Text("Create clip", style = MaterialTheme.typography.titleLarge)
        if (size == null) {
            VideoSurface(model.platform, true, Modifier.fillMaxWidth().aspectRatio(16f / 9))
            Timeline(model, clip)
            Text("${clock(clip.startMs)} – ${clock(clip.endMs)} · ${clock(clip.durationMs)}")
            Text("Estimated size: ${videoSize(clip.estimatedBytes(model.videoBytes))}")
            Button({ model.export(false) }, Modifier.fillMaxWidth(), enabled = !model.busy) {
                Text(if (model.busy) "Exporting…" else "Export clip")
            }
        } else {
            Text(clipSubject(model.active!!.name, clip))
            Text("Actual size: ${videoSize(size)}", style = MaterialTheme.typography.titleLarge)
            if (size > MAX_ATTACHMENT_BYTES) {
                Text("This clip exceeds the 18 MB attachment limit. Compress it or shorten the selection.")
                Button({ model.export(true) }, enabled = !model.busy) { Text("Compress") }
            } else if (queue.configured) {
                Button(model::send, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Send email") }
            } else {
                Button({ model.settings = true }) { Text("Set up email") }
            }
            OutlinedButton({ model.preview(clip, true) }, enabled = !model.busy) { Text("Adjust selection") }
        }
    }
}

@Composable
private fun Timeline(model: FrameKeep, clip: ClipSelection) {
    val span = minOf(180_000L, clip.videoMs)
    val origin = remember(clip.videoMs) {
        (clip.startMs - 60_000L).coerceIn(0, clip.videoMs - span)
    }
    val color = MaterialTheme.colorScheme.primary
    val current by rememberUpdatedState(clip)
    Canvas(Modifier.fillMaxWidth().height(64.dp).pointerInput(origin, span, model.busy) {
        if (model.busy) return@pointerInput
        var initial = current
        var handle = Handle.WINDOW
        var delta = 0f
        var result = initial
        val radius = 18.dp.toPx()
        fun x(ms: Long) = (ms - origin).toFloat() / span * size.width
        detectDragGestures(
            onDragStart = { point ->
                initial = current
                result = initial
                delta = 0f
                val left = abs(point.x - x(initial.startMs))
                val right = abs(point.x - x(initial.endMs))
                handle = when {
                    left < radius && left < right -> Handle.START
                    right < radius -> Handle.END
                    else -> Handle.WINDOW
                }
            },
            onDrag = { change, amount ->
                change.consume()
                delta += amount.x
                val shift = (delta / size.width * span).roundToLong()
                result = when (handle) {
                    Handle.START -> initial.resizeStart((initial.startMs + shift)
                        .coerceIn(origin, initial.endMs - minOf(1000L, initial.durationMs)))
                    Handle.END -> initial.resizeEnd((initial.endMs + shift)
                        .coerceIn(initial.startMs + minOf(1000L, initial.durationMs), origin + span))
                    Handle.WINDOW -> initial.moveTo((initial.startMs + shift)
                        .coerceIn(origin, origin + span - initial.durationMs))
                }
                model.preview(result, false, if (handle == Handle.END) result.endMs else result.startMs)
            },
            onDragEnd = { model.preview(result, true) },
            onDragCancel = { model.preview(result, true) },
        )
    }) {
        val left = (clip.startMs - origin).toFloat() / span * size.width
        val right = (clip.endMs - origin).toFloat() / span * size.width
        drawRect(Color(0xFF313B3F))
        drawRect(color.copy(alpha = 0.25f), Offset(left, 0f), Size(right - left, size.height))
        for (x in listOf(left, right)) {
            drawLine(color, Offset(x, 0f), Offset(x, size.height), 5.dp.toPx())
            drawCircle(color, 7.dp.toPx(), Offset(x, size.height / 2))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(clock(origin))
        Text(clock(origin + span))
    }
}
