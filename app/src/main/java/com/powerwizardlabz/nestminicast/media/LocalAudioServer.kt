package com.powerwizardlabz.nestminicast.media

import android.content.ContentResolver
import android.net.ConnectivityManager
import android.net.Uri
import android.net.NetworkCapabilities
import fi.iki.elonen.NanoHTTPD
import java.io.FilterInputStream
import java.io.FileInputStream
import java.net.Inet4Address
import java.util.UUID

/**
 * Serves only explicitly registered MediaStore items to a Cast receiver on the LAN.
 * Supports GET, HEAD and single byte ranges for receiver-side seeking.
 */
class LocalAudioServer(
    private val resolver: ContentResolver,
    private val connectivityManager: ConnectivityManager
) : NanoHTTPD("0.0.0.0", 0) {

    data class PublishedTrack(val url: String, val mimeType: String, val token: String)
    private data class Track(val uri: Uri, val mime: String, val length: Long)
    private val tracks = mutableMapOf<String, Track>()

    @Synchronized
    fun publish(uri: Uri, mimeType: String, length: Long): PublishedTrack {
        require(length > 0) { "Audio file has no readable content length" }
        check(isAlive) { "Local audio server is not running" }
        val token = UUID.randomUUID().toString()
        val mime = mimeType.ifBlank { "application/octet-stream" }
        tracks[token] = Track(uri, mime, length)
        val ip = activeWifiIpv4Address()
            ?: run {
                tracks.remove(token)
                throw IllegalStateException("No active Wi-Fi IPv4 address. Connect to the same Wi-Fi as your Nest Mini.")
            }
        return PublishedTrack("http://$ip:$listeningPort/audio/$token", mime, token)
    }

    @Synchronized
    fun unpublish(token: String) {
        tracks.remove(token)
    }

    override fun serve(session: IHTTPSession): Response {
        val token = session.uri.substringAfterLast('/')
        val track = synchronized(this) { tracks[token] }
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")

        if (session.method != Method.GET && session.method != Method.HEAD) {
            return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "Method not allowed")
        }

        var start = 0L
        var end = track.length - 1
        var responseStatus = Response.Status.OK
        val range = session.headers["range"]

        if (!range.isNullOrBlank()) {
            if (!range.startsWith("bytes=") || range.contains(",")) {
                return rangeNotSatisfiable(track.length)
            }
            val parts = range.removePrefix("bytes=").split("-", limit = 2)
            if (parts.size != 2) return rangeNotSatisfiable(track.length)
            try {
                if (parts[0].isBlank()) {
                    val suffixLength = parts[1].toLong()
                    if (suffixLength <= 0) return rangeNotSatisfiable(track.length)
                    start = (track.length - suffixLength).coerceAtLeast(0)
                } else {
                    start = parts[0].toLong()
                    if (parts[1].isNotBlank()) end = parts[1].toLong()
                }
            } catch (_: NumberFormatException) {
                return rangeNotSatisfiable(track.length)
            }
            if (start < 0 || end < start || start >= track.length) return rangeNotSatisfiable(track.length)
            end = minOf(end, track.length - 1)
            responseStatus = Response.Status.PARTIAL_CONTENT
        }

        val count = end - start + 1
        if (session.method == Method.HEAD) {
            val response = newFixedLengthResponse(responseStatus, track.mime, "")
            response.addHeader("Content-Length", count.toString())
            addMediaHeaders(response, responseStatus, start, end, track.length)
            return response
        }

        val descriptor = try {
            resolver.openFileDescriptor(track.uri, "r")
        } catch (_: Exception) {
            null
        } ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "File unavailable")

        val stream = try {
            FileInputStream(descriptor.fileDescriptor).also { input ->
                var remaining = start
                while (remaining > 0) {
                    val skipped = input.skip(remaining)
                    if (skipped <= 0) throw IllegalStateException("Unable to seek within audio file")
                    remaining -= skipped
                }
            }
        } catch (_: Exception) {
            descriptor.close()
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Unable to seek audio")
        }

        val bounded = object : FilterInputStream(stream) {
            private var remaining = count
            override fun read(): Int {
                if (remaining <= 0) return -1
                val value = super.read()
                if (value >= 0) remaining--
                return value
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val n = super.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
                if (n > 0) remaining -= n
                return n
            }
            override fun close() {
                try { super.close() } finally { descriptor.close() }
            }
        }

        val response = newFixedLengthResponse(responseStatus, track.mime, bounded, count)
        addMediaHeaders(response, responseStatus, start, end, track.length)
        return response
    }

    private fun rangeNotSatisfiable(length: Long): Response =
        newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "Invalid range").also {
            it.addHeader("Content-Range", "bytes */$length")
            it.addHeader("Accept-Ranges", "bytes")
        }

    private fun addMediaHeaders(response: Response, status: Response.Status, start: Long, end: Long, total: Long) {
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("Connection", "close")
        if (status == Response.Status.PARTIAL_CONTENT) {
            response.addHeader("Content-Range", "bytes $start-$end/$total")
        }
    }

    private fun activeWifiIpv4Address(): String? {
        val network = connectivityManager.activeNetwork ?: return null
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val properties = connectivityManager.getLinkProperties(network) ?: return null
        return properties.linkAddresses
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }
}
