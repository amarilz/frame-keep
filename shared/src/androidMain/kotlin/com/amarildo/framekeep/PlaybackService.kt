package com.amarildo.framekeep

import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import kotlin.math.roundToLong
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

internal val trimCommand = SessionCommand("com.amarildo.framekeep.TRIM", Bundle.EMPTY)

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var tracking: SavingsTracker
    private lateinit var session: MediaSession

    override fun onCreate() {
        super.onCreate()
        val processor = PauseProcessor()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                                        enableAudioTrackPlaybackParams: Boolean) =
                DefaultAudioSink.Builder(context).setAudioProcessorChain(PauseProcessorChain(processor)).build()
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setSeekBackIncrementMs(15000)
            .setSeekForwardIncrementMs(15000)
            .build()
        tracking = SavingsTracker(player, processor, PlaybackSavings(filesDir.absolutePath))
        player.addListener(tracking)
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        val builder = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo):
                MediaSession.ConnectionResult {
                if (controller.packageName != packageName) return super.onConnect(session, controller)
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(trimCommand).build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(commands).build()
            }

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                                         customCommand: SessionCommand, args: Bundle) =
                if (customCommand == trimCommand && controller.packageName == packageName) {
                    player.skipSilenceEnabled = args.getBoolean("enabled")
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else {
                    super.onCustomCommand(session, controller, customCommand, args)
                }
        })
        packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            builder.setSessionActivity(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        }
        session = builder.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        tracking.close()
        session.player.release()
        session.release()
        super.onDestroy()
    }
}

private class SavingsTracker(private val player: Player, private val processor: PauseProcessor,
                             private val savings: PlaybackSavings) : Player.Listener, Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private var skipped = 0L
    private var position = 0L
    private var active = false

    private fun sample(end: Long) {
        val total = processor.skippedMs.roundToLong()
        val delta = (total - skipped).coerceIn(0, (end - position).coerceAtLeast(0))
        savings.advance(end, delta)
        skipped += delta
        position = end
    }

    override fun run() {
        sample(player.currentPosition)
        savings.save()
        handler.postDelayed(this, 5000)
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo,
                                         reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_INTERNAL && active &&
            newPosition.positionMs > oldPosition.positionMs && processor.skippedMs > skipped) {
            sample(newPosition.positionMs)
            return
        }
        if (active) sample(oldPosition.positionMs)
        position = newPosition.positionMs
        skipped = processor.skippedMs.roundToLong()
        if (active) savings.start(position, player.playbackParameters.speed)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) return
        if (active) sample(player.currentPosition)
        handler.removeCallbacks(this)
        active = player.isPlaying
        if (active) {
            position = player.currentPosition
            savings.start(position, player.playbackParameters.speed)
            handler.postDelayed(this, 5000)
        } else {
            savings.stop()
        }
    }

    fun close() {
        player.removeListener(this)
        handler.removeCallbacks(this)
        if (active) sample(player.currentPosition)
        savings.stop()
    }
}
