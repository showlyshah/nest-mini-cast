package com.powerwizardlabz.nestminicast

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.ComponentName
import android.os.IBinder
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
import androidx.mediarouter.media.MediaRouter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.MediaLoadRequestData
import com.powerwizardlabz.nestminicast.media.LocalAudioServerService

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
    private var streamingService: LocalAudioServerService? = null
    private var castInitialized = false
    private var audioPermissionRequested = false
    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var castScanActive = false
    private var lastNetworkSummary = "Network status not checked yet."
    private val tracks = mutableListOf<Track>()

    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) initializeCast()
        else status.text = "Local network access is needed to discover Nest Mini speakers and stream audio. Grant it in Android Settings."
        requestAudioPermissionIfNeeded()
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadLibrary() else status.text = "Allow audio access to browse music on this phone."
    }


    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = updateCastDiscoveryStatus()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = updateCastDiscoveryStatus()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = updateCastDiscoveryStatus()
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            status.text = "Connected to ${session.castDevice?.friendlyName ?: "Cast device"}"
        }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            status.text = "Connected to ${session.castDevice?.friendlyName ?: "Cast device"}"
        }
        override fun onSessionEnded(session: CastSession, error: Int) {
            stopStreamingService()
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
        buildScreen()
        refreshNetworkDiagnostics()
        requestLocalNetworkPermissionIfNeeded()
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
        networkStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF8D9AAF.toInt())
            setPadding(0, 0, 0, 12)
        }
        root.addView(networkStatus)
        root.addView(controlButton("Find Cast speakers") { startCastDiscovery() })
        root.addView(controlButton("Check Wi-Fi / Cast readiness") { refreshNetworkDiagnostics(); startCastDiscovery() })
        if (Build.VERSION.SDK_INT >= 37) {
            root.addView(controlButton("Grant local network access") { requestLocalNetworkPermission() })
        }
        CastButtonFactory.setUpMediaRouteButton(this, castButton)

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(controlButton("Pause") { castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.pause() })
        controls.addView(controlButton("Play") { castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.play() })
        controls.addView(controlButton("Stop") {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.stop()
            stopStreamingService()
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
        val hasLocalPermission = Build.VERSION.SDK_INT < 37 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        lastNetworkSummary = when {
            !hasLocalPermission -> "Android 17 local-network permission is not granted. Allow it to discover Cast speakers."
            network == null -> "No active network. Connect your phone to Wi-Fi."
            !wifi -> "Active network is not Wi-Fi. Cast devices normally need the same Wi-Fi LAN."
            ipv4.isNullOrBlank() -> "Wi-Fi is connected, but no usable IPv4 address was found."
            else -> "Wi-Fi connected · phone LAN address $ipv4. Ensure Nest Mini is on this same network and client/AP isolation is disabled."
        }
        networkStatus.text = lastNetworkSummary
    }

    private fun requestLocalNetworkPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 37) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
                initializeCast()
                requestAudioPermissionIfNeeded()
            } else requestLocalNetworkPermission()
        } else {
            initializeCast()
            requestAudioPermissionIfNeeded()
        }
    }

    private fun requestLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        else initializeCast()
    }

    private fun initializeCast() {
        if (castInitialized) return
        try {
            castContext = CastContext.getSharedInstance(this)
            castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java)
            mediaRouter = MediaRouter.getInstance(this)
            castInitialized = true
            status.text = "Cast is ready. Tap Find Cast speakers to scan your Wi-Fi."
            startCastDiscovery()
        } catch (e: Exception) {
            status.text = "Google Play services Cast is unavailable: ${e.localizedMessage ?: "unknown error"}"
        }
    }


    private fun startCastDiscovery() {
        val context = castContext
        val router = mediaRouter
        if (context == null || router == null) {
            status.text = "Cast is not initialized yet. Grant local-network access and try again."
            return
        }
        try {
            router.addCallback(context.mergedSelector, routeCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            castScanActive = true
            status.text = "Scanning this Wi-Fi for Google Cast speakers…"
            updateCastDiscoveryStatus()
        } catch (e: Exception) {
            status.text = "Could not start Cast discovery: ${e.localizedMessage ?: "unknown error"}"
        }
    }

    private fun updateCastDiscoveryStatus() {
        val router = mediaRouter ?: return
        val selector = castContext?.mergedSelector ?: return
        val found = router.routes.filter { it.isEnabled && it.matchesSelector(selector) }
        runOnUiThread {
            if (found.isNotEmpty()) {
                status.text = "Found ${found.size} Cast device(s): ${found.joinToString { it.name }}. Tap the Cast icon to connect."
            } else if (castScanActive) {
                status.text = "Scanning for Cast devices… None found yet. Check same Wi-Fi, Google Home setup, VPN and router client isolation."
            }
        }
    }

    private fun castErrorText(code: Int): String =
        "Cast connection failed (status $code). Check that phone and Nest Mini share Wi-Fi, Google Play services are updated, and the speaker has completed Google Home setup."

    private fun controlButton(label: String, action: () -> Unit) =
        Button(this).apply { text = label; setOnClickListener { action() } }

    private fun requestAudioPermissionIfNeeded() {
        if (audioPermissionRequested) return
        audioPermissionRequested = true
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
        val firstTrackIndex = if (Build.VERSION.SDK_INT >= 37) 6 else 5
        root.removeViews(firstTrackIndex, (root.childCount - firstTrackIndex).coerceAtLeast(0))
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
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            requestLocalNetworkPermission()
            return
        }
        val session = castContext?.sessionManager?.currentCastSession
        val remote = session?.remoteMediaClient
        if (session == null || remote == null) {
            Toast.makeText(this, "Connect to your Nest Mini using the Cast icon first.", Toast.LENGTH_LONG).show()
            return
        }
        val serviceIntent = Intent(this, LocalAudioServerService::class.java)
        try {
            ContextCompat.startForegroundService(this, serviceIntent)
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val service = (binder as? LocalAudioServerService.LocalBinder)?.service
                    if (service == null) {
                        status.text = "Could not connect to the background streaming service."
                        unbindService(this)
                        return
                    }
                    streamingService = service
                    try {
                        val size = contentResolver.openAssetFileDescriptor(track.uri, "r")?.use { it.length } ?: -1L
                        if (size <= 0) {
                            status.text = "This audio file cannot be streamed."
                            stopStreamingService()
                            unbindService(this)
                            return
                        }
                        val published = service.publish(track.uri, track.mime, size)
                        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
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
                        status.text = "Could not start local streaming: ${e.localizedMessage ?: "unknown error"}. ${lastNetworkSummary}"
                        stopStreamingService()
                    }
                    unbindService(this)
                }
                override fun onServiceDisconnected(name: ComponentName?) {
                    streamingService = null
                }
            }
            bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            status.text = "Could not start background streaming: ${e.localizedMessage ?: "unknown error"}"
        }
    }

    private fun stopStreamingService() {
        streamingService?.stopStreaming()
        streamingService = null
        stopService(Intent(this, LocalAudioServerService::class.java))
    }

    private fun formatDuration(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) {
            refreshNetworkDiagnostics()
            if (Build.VERSION.SDK_INT >= 37 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
            ) initializeCast()
        }
    }

    override fun onDestroy() {
        castContext?.sessionManager?.removeSessionManagerListener(sessionListener, CastSession::class.java)
        if (castScanActive) mediaRouter?.removeCallback(routeCallback)
        super.onDestroy()
    }
}
