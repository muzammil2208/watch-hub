package com.watchhub.app.ble

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log

/**
 * Music controls on the watch: sends what's playing on the phone, and turns the watch's
 * play/pause, next/previous and volume buttons into media controls. Uses the notification
 * listener's access to the phone's media sessions.
 */
object WatchMusic {
    private var controller: MediaController? = null
    private var appContext: Context? = null
    private var lastSent: String? = null

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = sendNowPlaying()
        override fun onPlaybackStateChanged(state: PlaybackState?) = sendNowPlaying()
        override fun onSessionDestroyed() { attach(null); sendNowPlaying() }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attach(list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull())
    }

    fun start(context: Context, listener: ComponentName) {
        appContext = context.applicationContext
        val msm = context.getSystemService(MediaSessionManager::class.java) ?: return
        runCatching {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listener)
            sessionsListener.onActiveSessionsChanged(msm.getActiveSessions(listener))
        }.onFailure { Log.w(WatchSync.TAG, "Music: no access to media sessions", it) }
    }

    fun stop(context: Context) {
        runCatching { context.getSystemService(MediaSessionManager::class.java)?.removeOnActiveSessionsChangedListener(sessionsListener) }
        attach(null)
    }

    private fun attach(c: MediaController?) {
        if (controller?.sessionToken == c?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = c
        c?.registerCallback(callback)
        sendNowPlaying()
    }

    /** MUSIC_INFO_SET: state, volume, max volume, track (64 bytes), artist (64 bytes). */
    fun sendNowPlaying() {
        val ctx = appContext ?: return
        val c = controller
        val meta = c?.metadata
        val state = c?.playbackState?.state
        val stateByte: Byte = when {
            c == null || meta == null -> 0x00
            state == PlaybackState.STATE_PLAYING -> 0x02
            else -> 0x01
        }
        val track = WatchFeatures.utf8Truncated(meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(), 63)
        val artist = WatchFeatures.utf8Truncated(
            (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(), 63,
        )
        val am = ctx.getSystemService(AudioManager::class.java)
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val key = "$stateByte|$vol|${String(track)}|${String(artist)}"
        if (key == lastSent) return
        lastSent = key
        val payload = ByteArray(131)
        payload[0] = stateByte
        payload[1] = vol.toByte()
        payload[2] = max.toByte()
        track.copyInto(payload, 3)
        artist.copyInto(payload, 67)
        WatchFeatures.send(ctx, CmfCommand.MUSIC_INFO_SET, payload, ttlMs = 60_000)
    }

    /**
     * A button pressed on the watch's music screen. Two bytes: action (1 play/pause, 2 skip,
     * 3 volume) and direction (1 = play / next / up, 0 = pause / previous / down).
     */
    fun onWatchButton(context: Context, payload: ByteArray) {
        Log.i(WatchSync.TAG, "Music button from watch: ${WatchSync.hex(payload)}")
        if (payload.size < 2) return
        val action = payload[0].toInt()
        val up = payload[1].toInt() == 1
        val t = controller?.transportControls
        val am = context.getSystemService(AudioManager::class.java)
        when (action) {
            1 -> if (up) t?.play() else t?.pause()
            2 -> if (up) t?.skipToNext() else t?.skipToPrevious()
            3 -> am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0,
            )
        }
        lastSent = null
        sendNowPlaying()
    }
}
