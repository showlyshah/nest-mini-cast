package com.powerwizardlabz.nestminicast.media

import android.content.ContentResolver
import android.net.Uri
import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

/**
 * Serves only explicitly registered MediaStore items to a Cast receiver on the same LAN.
 * Supports single byte-range requests so receiver-side seeking can work.
 */
class LocalAudioServer(
    private val resolver: ContentResolver
) : NanoHTTPD("0.0.0.0", 0) {

    data class PublishedTrack(val url: String, val mimeType: String, val token: String)

    private data class Track(val uri: Uri, val mime: String, val length: Long)
    private val tracks = mutableMapOf<String, Track>()

    @Synchronized
    fun publish(uri: Uri, mimeType: String, length: Long): PublishedTrack {
        val token = UUID.randomUUID().toString()
        tracks[token] = Track(uri, mimeType.ifBlank { "audio/mpeg" }, length)
        val ip = localIpv4Address() ?: throw IllegalStateException("No local Wi-Fi/LAN IPv4 address found")
        return PublishedTrack("http://$ip:${listeningPort}/audio/$token", mimeType, token)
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

        val rangeHeader = session.headers["range"]
        var start = 0L
        var end = track.length - 1
        var status = Response.Status.OK

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val parts = rangeHeader.removePrefix("bytes=").split("-", limit = 2)
            try {
                start = parts[0].toLong()
                if (parts.size > 1 && parts[1].isNotBlank()) end = parts[1].toLong()
            } catch (_: NumberFormatException) {
                return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "Invalid range")
            }
            if (start < 0 || end < start || start >= track.length) {
                val response = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "Invalid range")
                response.addHeader("Content-Range", "bytes */${track.length}")
                return response
            }
            end = minOf(end, track.length - 1)
            status = Response.Status.PARTIAL_CONTENT
        }

        val count = (end - start + 1).coerceAtLeast(0)
        val response = try {
            val descriptor = resolver.openFileDescriptor(track.uri, "r")
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "File unavailable")
            val stream = java.io.FileInputStream(descriptor.fileDescriptor)
            var remaining = start
            while (remaining > 0) {
                val skipped = stream.skip(remaining)
                if (skipped <= 0) break
                remaining -= skipped
            }
            val bounded = object : java.io.FilterInputStream(stream) {
                private var left = count
                override fun read(): Int {
                    if (left <= 0) return -1
                    val value = super.read()
                    if (value >= 0) left--
                    return value
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (left <= 0) return -1
                    val n = super.read(buffer, offset, minOf(length.toLong(), left).toInt())
                    if (n > 0) left -= n
                    return n
                }
            }
            newFixedLengthResponse(status, track.mime, bounded, count)
        } catch (_: Exception) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Unable to read audio")
        }

        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Cache-Control", "no-store")
        if (status == Response.Status.PARTIAL_CONTENT) {
            response.addHeader("Content-Range", "bytes $start-$end/${track.length}")
        }
        return response
    }

    private fun localIpv4Address(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        while (interfaces.hasMoreElements()) {
            val network = interfaces.nextElement()
            if (!network.isUp || network.isLoopback) continue
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address && !address.isLoopbackAddress && address.isSiteLocalAddress) {
                    return address.hostAddress
                }
            }
        }
        return null
    }
}
