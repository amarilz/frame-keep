package com.amarildo.framekeep

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.media.MediaMetadataRetriever
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.transformer.*
import kotlinx.coroutines.*
import java.io.File
import okio.source

class AndroidHost(context: Context, private val picker: () -> Unit, ready: (FrameKeep) -> Unit) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = MediaController.Builder(app,
        SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
    private var model: FrameKeep? = null
    private var released = false
    private var pending: Uri? = null

    init {
        controller.addListener({
            if (released) return@addListener
            val platform = AndroidVideo(app, controller.get(), picker)
            val host = FrameKeep(app.filesDir.absolutePath, platform, AndroidSettingsVault(app),
                object : SmtpConnectionFactory {
                    override fun connect(settings: MailSettings) = AndroidSmtpChannel(settings.host, settings.port)
                })
            controller.get().currentMediaItem?.mediaId?.let(host::restoreSession)
            model = host
            ready(host)
            pending?.let(::importVideo)
            pending = null
        }, app.mainExecutorCompat())
    }

    fun importVideo(uri: Uri) {
        val host = model
        if (host == null) {
            pending = uri
            return
        }
        scope.launch {
            try {
                val resolver = app.contentResolver
                val name = withContext(Dispatchers.IO) {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment ?: "Video"
                }
                host.importSource(name, { requireNotNull(resolver.openInputStream(uri)).source() }) {}
            } catch (_: Exception) {
                host.error = "Unable to read this video."
            }
        }
    }

    fun release() {
        released = true
        model?.release()
        MediaController.releaseFuture(controller)
        scope.cancel()
    }
}

private fun Context.mainExecutorCompat() = java.util.concurrent.Executor { Handler(Looper.getMainLooper()).post(it) }

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class AndroidVideo(private val context: Context, private val player: MediaController,
                           private val picker: () -> Unit) : VideoPlatform {
    private var previewPlayer: ExoPlayer? = null
    private var previewPath: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var loop: Runnable? = null

    override fun pickVideo() = picker()

    override fun inspect(path: String): Long {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(path)
            require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            return reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        } finally {
            reader.release()
        }
    }

    override fun open(path: String, title: String, positionMs: Long, speed: Float) {
        val item = MediaItem.Builder().setUri(Uri.fromFile(File(path))).setMediaId(File(path).nameWithoutExtension)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build()
        player.setMediaItem(item, positionMs)
        player.prepare()
        play(speed)
    }

    override fun play(speed: Float) {
        player.playbackParameters = PlaybackParameters(speed, 1f)
        player.play()
    }

    override fun setTrimEnabled(enabled: Boolean) {
        player.sendCustomCommand(trimCommand, android.os.Bundle().apply { putBoolean("enabled", enabled) })
    }

    override fun pause() = player.pause()
    override fun seek(positionMs: Long) = player.seekTo(positionMs)
    override fun close() {
        player.stop()
        player.clearMediaItems()
    }

    override val positionMs get() = player.currentPosition
    override val playing get() = player.playWhenReady && !completed
    override val completed get() = player.playbackState == Player.STATE_ENDED

    override fun preview(path: String, startMs: Long, endMs: Long, loop: Boolean) {
        val preview = previewPlayer ?: ExoPlayer.Builder(context).build().also { previewPlayer = it }
        if (previewPath != path) {
            previewPath = path
            preview.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            preview.prepare()
        }
        this.loop?.let(handler::removeCallbacks)
        preview.pause()
        preview.seekTo(startMs)
        if (!loop) return
        preview.play()
        this.loop = object : Runnable {
            override fun run() {
                if (preview.currentPosition >= endMs || preview.playbackState == Player.STATE_ENDED) {
                    preview.seekTo(startMs)
                    preview.play()
                }
                handler.postDelayed(this, 25)
            }
        }.also(handler::post)
    }

    override fun stopPreview() {
        loop?.let(handler::removeCallbacks)
        loop = null
        previewPlayer?.release()
        previewPlayer = null
        previewPath = null
    }

    fun surface(preview: Boolean): Player = if (preview) checkNotNull(previewPlayer) else player

    override fun export(path: String, output: String, startMs: Long, endMs: Long, compress: Boolean,
                        finished: (Boolean) -> Unit) {
        val input = MediaItem.Builder().setUri(Uri.fromFile(File(path)))
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs).setEndPositionMs(endMs).build()).build()
        val builder = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
        if (compress) {
            val settings = VideoEncoderSettings.Builder().setBitrate(1_200_000).build()
            builder.setEncoderFactory(DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(settings).build())
        }
        val transformer = builder.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) = finished(true)
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) =
                finished(false)
        }).build()
        try {
            transformer.start(input, output)
        } catch (_: Exception) {
            finished(false)
        }
    }
}

@Composable
internal actual fun VideoSurface(platform: VideoPlatform, preview: Boolean, modifier: Modifier) {
    val player = (platform as AndroidVideo).surface(preview)
    AndroidView(factory = { VideoTexture(it, player) },
        modifier = modifier, onRelease = { it.release() })
}

private class VideoTexture(context: Context, private val player: Player) : TextureView(context), Player.Listener {
    init {
        player.addListener(this)
        player.setVideoTextureView(this)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) = fit(videoSize)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit(player.videoSize)
    }

    private fun fit(size: VideoSize) {
        if (width <= 0 || height <= 0 || size.width <= 0 || size.height <= 0) return
        val ratio = size.width * size.pixelWidthHeightRatio / size.height * height / width
        val matrix = android.graphics.Matrix()
        matrix.setScale(minOf(1f, ratio), minOf(1f, 1f / ratio), width / 2f, height / 2f)
        setTransform(matrix)
    }

    fun release() {
        player.removeListener(this)
        player.clearVideoTextureView(this)
    }
}

@Composable
internal actual fun VideoThumbnail(platform: VideoPlatform, path: String, midpointMs: Long, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(path)
                if (Build.VERSION.SDK_INT >= 27) {
                    reader.getScaledFrameAtTime(midpointMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 200, 150)
                } else {
                    reader.getFrameAtTime(midpointMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { Bitmap.createScaledBitmap(it, 200, 150, true) }
                }
            } catch (_: Exception) {
                null
            } finally {
                reader.release()
            }
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) }
}
