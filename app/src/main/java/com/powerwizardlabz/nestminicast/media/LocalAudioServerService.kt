package com.powerwizardlabz.nestminicast.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.powerwizardlabz.nestminicast.MainActivity
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import fi.iki.elonen.NanoHTTPD

/**
 * Keeps the LAN media endpoint alive while a Cast receiver is fetching or seeking in a track,
 * even if Android backgrounds or recreates the Activity.
 */
class LocalAudioServerService : Service() {
    inner class LocalBinder : Binder() {
        val service: LocalAudioServerService get() = this@LocalAudioServerService
    }

    private val binder = LocalBinder()
    private lateinit var server: LocalAudioServer
    private var activeToken: String? = null
    private var castContext: CastContext? = null
    private val castSessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {}
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {}
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionStartFailed(session: CastSession, error: Int) { stopStreaming() }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) { stopStreaming() }
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) { stopStreaming() }
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    override fun onCreate() {
        super.onCreate()
        server = LocalAudioServer(
            contentResolver,
            getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        )
        createNotificationChannel()
        try {
            castContext = CastContext.getSharedInstance(this)
            castContext?.sessionManager?.addSessionManagerListener(castSessionListener, CastSession::class.java)
        } catch (_: Exception) {
            // The sender Activity surfaces Cast initialization errors; the service remains a media endpoint.
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopStreaming()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    @Synchronized
    fun publish(uri: Uri, mime: String, length: Long): LocalAudioServer.PublishedTrack {
        if (!server.isAlive) server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        activeToken?.let(server::unpublish)
        return server.publish(uri, mime, length).also { activeToken = it.token }
    }

    @Synchronized
    fun stopStreaming() {
        try {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.stop()
        } catch (_: Exception) {
            // The Cast session may already have ended.
        }
        activeToken?.let(server::unpublish)
        activeToken = null
        if (::server.isInitialized && server.isAlive) server.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        castContext?.sessionManager?.removeSessionManagerListener(castSessionListener, CastSession::class.java)
        activeToken?.let(server::unpublish)
        if (::server.isInitialized && server.isAlive) server.stop()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cast streaming",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Keeps the selected audio available to your Cast speaker." }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopService = PendingIntent.getService(
            this, 1, Intent(this, LocalAudioServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Nest Mini Cast is streaming")
            .setContentText("Your selected audio is available to the Cast speaker.")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopService)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.powerwizardlabz.nestminicast.action.STOP_STREAM"
        private const val CHANNEL_ID = "cast_streaming"
        private const val NOTIFICATION_ID = 371
    }
}
