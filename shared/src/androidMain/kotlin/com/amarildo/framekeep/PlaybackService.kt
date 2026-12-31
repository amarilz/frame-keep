package com.amarildo.framekeep

import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var tracking: SavingsTracker
    private lateinit var session: MediaSession

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(15000)
            .setSeekForwardIncrementMs(15000)
            .build()
        tracking = SavingsTracker(player, PlaybackSavings(filesDir.absolutePath))
        player.addListener(tracking)
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        val builder = MediaSession.Builder(this, player)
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

private class SavingsTracker(private val player: Player, private val savings: PlaybackSavings) : Player.Listener, Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private var active = false

    override fun run() {
        savings.advance(player.currentPosition)
        savings.save()
        handler.postDelayed(this, 5000)
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo,
                                         reason: Int) {
        if (!active) return
        savings.advance(oldPosition.positionMs)
        savings.start(newPosition.positionMs, player.playbackParameters.speed)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) return
        if (active) savings.advance(player.currentPosition)
        handler.removeCallbacks(this)
        active = player.isPlaying
        if (active) {
            savings.start(player.currentPosition, player.playbackParameters.speed)
            handler.postDelayed(this, 5000)
        } else {
            savings.stop()
        }
    }

    fun close() {
        player.removeListener(this)
        handler.removeCallbacks(this)
        if (active) savings.advance(player.currentPosition)
        savings.stop()
    }
}
