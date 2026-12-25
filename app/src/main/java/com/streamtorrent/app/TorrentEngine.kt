package com.streamtorrent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import java.io.File

data class StreamUiState(
    val status: String = "Idle — paste a magnet link",
    val fileName: String = "",
    val progress: Float = 0f,
    val downloadRateKbs: Int = 0,
    val streamUrl: String? = null
)

class TorrentEngine(context: Context) {

    private val saveDir = File(context.getExternalFilesDir(null), "torrents").apply { mkdirs() }
    private val session = SessionManager()
    private val server = LocalStreamServer(8080)
    private var activeHandle: TorrentHandle? = null

    private val _state = MutableStateFlow(StreamUiState())
    val state: StateFlow<StreamUiState> = _state

    private val listener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.TORRENT_ERROR.swig()
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is AddTorrentAlert -> {
                    activeHandle = alert.handle()
                    alert.handle().setFlags(alert.handle().flags().or_(org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD))
                    _state.value = _state.value.copy(status = "Fetching metadata...")
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle()
                    val info = handle.torrentFile() ?: return
                    val files = info.files()

                    // Pick the largest file (usually the video)
                    var bestIndex = 0
                    var bestSize = -1L
                    for (i in 0 until files.numFiles()) {
                        val size = files.fileSize(i)
                        if (size > bestSize) {
                            bestSize = size
                            bestIndex = i
                        }
                    }

                    // Prioritize only the selected video file
                    val priorities = Array(files.numFiles()) { idx ->
                        if (idx == bestIndex) Priority.TOP_PRIORITY else Priority.IGNORE
                    }
                    handle.prioritizeFiles(priorities)
                    handle.setFlags(handle.flags().or_(org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD))

                    val videoFile = File(saveDir, files.filePath(bestIndex))
                    server.currentFile = videoFile
                    _state.value = _state.value.copy(
                        status = "Buffering sequentially...",
                        fileName = videoFile.name,
                        streamUrl = server.streamUrl()
                    )
                }
            }
        }
    }

    fun start() {
        server.start()
        session.addListener(listener)
        session.start()
    }

    fun startMagnet(magnetUri: String) {
        if (!magnetUri.startsWith("magnet:?")) {
            _state.value = _state.value.copy(status = "Invalid magnet link")
            return
        }
        _state.value = StreamUiState(status = "Connecting to peers...")
        session.download(magnetUri, saveDir)
    }

    fun refreshStats() {
        val handle = activeHandle ?: return
        if (!handle.isValid) return
        val s = handle.status()
        val progress = s.progress()
        val rateKbs = s.downloadPayloadRate() / 1024
        val label = if (progress >= 1f) "Completed" else "Downloading (${(progress * 100).toInt()}%)"
        _state.value = _state.value.copy(
            status = label,
            progress = progress,
            downloadRateKbs = rateKbs
        )
    }

    fun stop() {
        session.removeListener(listener)
        session.stop()
        server.stop()
    }
}
