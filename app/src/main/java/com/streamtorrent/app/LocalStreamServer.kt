package com.streamtorrent.app

import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream

class LocalStreamServer(
    private val port: Int = 8080
) : NanoHTTPD(port) {

    @Volatile
    var currentFile: File? = null

    fun streamUrl(): String = "http://127.0.0.1:$port/video"

    override fun serve(session: IHTTPSession): Response {
        val file = currentFile ?: return newFixedLengthResponse(
            Response.Status.NOT_FOUND,
            MIME_PLAINTEXT,
            "No active stream file"
        )

        if (!file.exists()) {
            return newFixedLengthResponse(
                Response.Status.NOT_FOUND,
                MIME_PLAINTEXT,
                "Buffering file..."
            )
        }

        val fileLen = file.length()
        val rangeHeader = session.headers["range"]
        val mime = when (file.extension.lowercase()) {
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }

        return try {
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val parts = rangeHeader.removePrefix("bytes=").split("-")
                val start = parts[0].toLongOrNull() ?: 0L
                val end = if (parts.size > 1 && parts[1].isNotEmpty()) {
                    parts[1].toLongOrNull() ?: (fileLen - 1)
                } else {
                    fileLen - 1
                }.coerceAtMost(fileLen - 1)

                val contentLen = (end - start + 1).coerceAtLeast(0L)
                val fis = FileInputStream(file)
                fis.skip(start)

                newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, contentLen).apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Length", contentLen.toString())
                    addHeader("Content-Range", "bytes $start-$end/$fileLen")
                }
            } else {
                val fis = FileInputStream(file)
                newFixedLengthResponse(Response.Status.OK, mime, fis, fileLen).apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Length", fileLen.toString())
                }
            }
        } catch (e: Exception) {
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "Stream error: ${e.message}"
            )
        }
    }
}
