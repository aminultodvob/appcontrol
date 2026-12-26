package com.appcontrol.family.child

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.appcontrol.family.core.ActivityLog
import com.appcontrol.family.core.ChannelMatcher
import com.appcontrol.family.core.EventType

/**
 * YouTube tells Android the title and channel of what is playing so it can be shown on the lock
 * screen. This service reads that, logs it, and stops videos from blocked channels. Android grants
 * media access through "notification access", but notifications themselves are never read.
 */
class VideoWatchService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val watched = HashMap<MediaController, MediaController.Callback>()
    private var manager: MediaSessionManager? = null
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    override fun onListenerConnected() {
        instance = this
        GuardService.ensureRunning(this)
        val m = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
        manager = m
        val me = ComponentName(this, VideoWatchService::class.java)
        runCatching {
            m.removeOnActiveSessionsChangedListener(sessionsChanged)
            m.addOnActiveSessionsChangedListener(sessionsChanged, me, main)
            follow(m.getActiveSessions(me))
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        manager?.removeOnActiveSessionsChangedListener(sessionsChanged)
        follow(emptyList())
    }

    // Required by the base class; notification contents are deliberately ignored.
    override fun onNotificationPosted(sbn: StatusBarNotification?) = Unit
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit

    private fun follow(controllers: List<MediaController>) {
        val relevant = controllers.filter { it.packageName in Enforcer.YOUTUBE_APPS || it.packageName in Enforcer.BROWSERS }
        watched.entries.removeAll { (old, callback) ->
            val gone = relevant.none { it.sessionToken == old.sessionToken }
            if (gone) old.unregisterCallback(callback)
            gone
        }
        for (c in relevant) {
            if (watched.keys.any { it.sessionToken == c.sessionToken }) continue
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = inspect(c)
                override fun onPlaybackStateChanged(state: PlaybackState?) = inspect(c)
            }
            c.registerCallback(callback, main)
            watched[c] = callback
            inspect(c)
        }
        if (relevant.isEmpty()) Enforcer.nowPlaying = ""
    }

    /** Checks one player. Also called for all players when the rules change. */
    private fun inspect(c: MediaController) {
        val state = c.playbackState?.state
        if (state != PlaybackState.STATE_PLAYING && state != PlaybackState.STATE_BUFFERING) {
            if (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_STOPPED) Enforcer.nowPlaying = ""
            return
        }
        val data = c.metadata ?: return
        val title = data.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: data.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val channel = data.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: data.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: data.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        if (title.isBlank() && channel.isBlank()) return
        val rules = ChildStore.get(this).rules.value
        // "Block all of YouTube" says nothing about other sites that play media in a browser.
        val inBrowser = c.packageName in Enforcer.BROWSERS
        val block = ChannelMatcher.mustBlock(channel, if (inBrowser) rules.copy(blockYoutube = false) else rules)
        if (block) {
            Enforcer.nowPlaying = ""
            c.transportControls.pause()
            Enforcer.logBlocked(this, EventType.VIDEO, title, channel)
            Enforcer.showBlock(this, c.packageName, "This channel is blocked", channel)
        } else {
            val now = if (channel.isBlank()) title else "$title · $channel"
            if (now != Enforcer.nowPlaying) {
                Enforcer.nowPlaying = now
                ActivityLog.get(this).record(EventType.VIDEO, title, channel, mergeMs = 60 * 60_000L)
            }
        }
    }

    companion object {
        @Volatile var instance: VideoWatchService? = null
            private set

        fun reconnectIfNeeded(context: Context) {
            if (instance == null) runCatching { requestRebind(ComponentName(context, VideoWatchService::class.java)) }
        }

        fun pauseAll() {
            instance?.run { main.post { watched.keys.forEach { it.transportControls.pause() } } }
        }

        fun recheck() {
            instance?.run { main.post { watched.keys.toList().forEach(::inspect) } }
        }
    }
}
