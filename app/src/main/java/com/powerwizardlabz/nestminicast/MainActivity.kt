package com.powerwizardlabz.nestminicast

import android.Manifest
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.mediarouter.app.MediaRouteButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import fi.iki.elonen.NanoHTTPD
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.MediaLoadRequestData
import com.powerwizardlabz.nestminicast.media.LocalAudioServer

class MainActivity : AppCompatActivity() {
    private data class Track(
        val id: Long,
        val title: String,
        val artist: String,
        val mime: String,
        val duration: Long,
        val uri: Uri
    )

    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var networkStatus: TextView
    private lateinit var server: LocalAudioServer
    private var castContext: CastContext? = null
    private var activeToken: String? = null
    private var lastNetworkSummary = "Network status not checked yet."
    private val tracks = mutableListOf<Track>()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadLibrary() else status.text = "Allow audio access to browse music on this phone."
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            status.text = "Connected to ${session.castDevice?.friendlyName ?: "Cast device"}"
        }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            status.text = "Connected to ${session.castDevice?.friendlyName ?: "Cast device"}"
        }
        override fun onSessionEnded(session: CastSession, error: Int) {
            stopLocalServer()
            status.text = "Disconnected. Select a speaker to connect."
        }
        override fun onSessionStarting(session: CastSession) { status.text = "Connecting to speaker…" }
        override fun onSessionStartFailed(session: CastSession, error: Int) { status.text = castErrorText(error) }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) { status.text = "Reconnect failed. ${castErrorText(error)}" }
        override fun onSessionSuspended(session: CastSession, reason: Int) { status.text = "Speaker connection paused." }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = LocalAudioServer(contentResolver, getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
        buildScreen()
        try {
            castContext = CastContext.getSharedInstance(this)
            castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java)
        } catch (e: Exception) {
            status.text = "Google Play services Cast is unavailable: ${e.localizedMessage ?: "unknown error"}"
        }
        refreshNetworkDiagnostics()
        requestAudioPermissionIfNeeded()
    }

    private fun buildScreen() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 16)
            setBackgroundColor(0xFF10131B.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = TextView(this).apply {
            text = "Nest Mini Cast"
            textSize = 24f
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val castButton = MediaRouteButton(this)
        header.addView(heading)
        header.addView(castButton, LinearLayout.LayoutParams(56, 56))
        root.addView(header)

        status = TextView(this).apply {
            text = "Find a speaker using the Cast icon."
            textSize = 14f
            setTextColor(0xFFB9C2D0.toInt())
            setPadding(0, 12, 0, 20)
        }
        root.addView(status)
        networkStatus = TextView(this).apply {\n            textSize = 12f\n            setTextColor(0xFF8D9AAF.toInt())\n            setPadding(0, 0, 0, 12)\n        }\n        root.addView(networkStatus)\n        root.addView(controlButton("Check Wi-Fi / Cast readiness") { refreshNetworkDiagnostics() })
        CastButtonFactory.setUpMediaRouteButton(applicationContext, castButton)

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(controlButton("Pause") { castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.pause() })
        controls.addView(controlButton("Play") { castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.play() })
        controls.addView(controlButton("Stop") {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.stop()
            stopLocalServer()
        })
        root.addView(controls)

        val libraryTitle = TextView(this).apply {
            text = "PHONE MUSIC"
            textSize = 12f
            setTextColor(0xFF8D9AAF.toInt())
            setPadding(0, 24, 0, 10)
        }
        root.addView(libraryTitle)
        setContentView(root)
    }

    private fun refreshNetworkDiagnostics() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val lp = network?.let { cm.getLinkProperties(it) }
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val ipv4 = lp?.linkAddresses?.firstOrNull {
            it.address is java.net.Inet4Address && !it.address.isLoopbackAddress
        }?.address?.hostAddress
        lastNetworkSummary = when {
            network == null -> "No active network. Connect your phone to Wi-Fi."
            !wifi -> "Active network is not Wi-Fi. Cast devices normally need the same Wi-Fi LAN."
            ipv4.isNullOrBlank() -> "Wi-Fi is connected, but no usable IPv4 address was found."
            else -> "Wi-Fi connected · phone LAN address $ipv4. Ensure Nest Mini is on this same network and client/AP isolation is disabled."
        }
        networkStatus.text = lastNetworkSummary
    }

    private fun castErrorText(code: Int): String =
        "Cast connection failed (status $code). Check that phone and Nest Mini share Wi-Fi, Google Play services are updated, and the speaker has completed Google Home setup."

    private fun controlButton(label: String, action: () -> Unit) =
        Button(this).apply { text = label; setOnClickListener { action() } }

    private fun requestAudioPermissionIfNeeded() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            loadLibrary()
        } else {
            permissionLauncher.launch(permission)
        }
    }

    private fun loadLibrary() {
        tracks.clear()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DURATION
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        val cursor: Cursor? = contentResolver.query(collection, projection, selection, null, sort)
        cursor?.use {
            val idCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val mimeCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val durationCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (it.moveToNext()) {
                val id = it.getLong(idCol)
                tracks += Track(
                    id,
                    it.getString(titleCol) ?: "Unknown title",
                    it.getString(artistCol) ?: "Unknown artist",
                    it.getString(mimeCol) ?: "audio/mpeg",
                    it.getLong(durationCol),
                    Uri.withAppendedPath(collection, id.toString())
                )
            }
        }
        renderTracks()
    }

    private fun renderTracks() {
        root.removeViews(4, (root.childCount - 4).coerceAtLeast(0))
        if (tracks.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "No music found. Add audio files to your phone and refresh."
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, 12, 0, 12)
            })
            root.addView(controlButton("Refresh library") { loadLibrary() })
            return
        }
        tracks.forEach { track ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 10, 0, 10)
                setOnClickListener { castTrack(track) }
            }
            item.addView(TextView(this).apply {
                text = track.title
                textSize = 16f
                setTextColor(0xFFFFFFFF.toInt())
            })
            item.addView(TextView(this).apply {
                text = track.artist + "  •  " + formatDuration(track.duration)
                textSize = 13f
                setTextColor(0xFF9BA8BB.toInt())
            })
            root.addView(item)
        }
    }

    private fun castTrack(track: Track) {
        val session = castContext?.sessionManager?.currentCastSession
        val remote = session?.remoteMediaClient
        if (session == null || remote == null) {
            Toast.makeText(this, "Connect to your Nest Mini using the Cast icon first.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            if (!server.isAlive) server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            val size = contentResolver.openAssetFileDescriptor(track.uri, "r")?.use { it.length } ?: -1L
            if (size <= 0) {
                Toast.makeText(this, "This audio file cannot be streamed.", Toast.LENGTH_LONG).show()
                return
            }
            stopPublishedTrackOnly()
            val published = server.publish(track.uri, track.mime, size)
            activeToken = published.token

            val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC).apply {
                putString(MediaMetadata.KEY_TITLE, track.title)
                putString(MediaMetadata.KEY_ARTIST, track.artist)
            }
            val media = MediaInfo.Builder(published.url)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(track.mime)
                .setMetadata(metadata)
                .setStreamDuration(track.duration)
                .build()
            remote.load(MediaLoadRequestData.Builder().setMediaInfo(media).build())
            status.text = "Sending “${track.title}” to ${session.castDevice?.friendlyName ?: "speaker"}…"
        } catch (e: Exception) {
            status.text = "Could not start local streaming: ${e.localizedMessage ?: "unknown error"}. $lastNetworkSummary"
        }
    }

    private fun stopPublishedTrackOnly() {
        activeToken?.let { server.unpublish(it) }
        activeToken = null
    }

    private fun stopLocalServer() {
        stopPublishedTrackOnly()
        if (server.isAlive) server.stop()
    }

    private fun formatDuration(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshNetworkDiagnostics()
    }

    override fun onDestroy() {
        castContext?.sessionManager?.removeSessionManagerListener(sessionListener, CastSession::class.java)
        stopLocalServer()
        super.onDestroy()
    }
}
