package com.streamtorrent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import java.io.File

data class TorrentFileItem(
    val index: Int,
    val name: String,
    val sizeMb: Long,
    val relativePath: String
)

data class StreamUiState(
    val status: String = "Idle — paste a magnet link",
    val activeTitle: String = "",
    val activeMagnet: String = "",
    val fileName: String = "",
    val selectedIndex: Int = -1,
    val files: List<TorrentFileItem> = emptyList(),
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

    private val videoExtensions = setOf("mp4", "mkv", "webm", "avi", "mov")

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
                    alert.handle().setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    _state.value = _state.value.copy(status = "Fetching metadata...")
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle()
                    val info = handle.torrentFile() ?: return
                    val fs = info.files()

                    val list = mutableListOf<TorrentFileItem>()
                    for (i in 0 until fs.numFiles()) {
                        val relPath = fs.filePath(i)
                        val file = File(relPath)
                        val sizeMb = fs.fileSize(i) / (1024L * 1024L)
                        list.add(TorrentFileItem(i, file.name, sizeMb, relPath))
                    }

                    val videoList = list.filter {
                        it.name.substringAfterLast('.', "").lowercase() in videoExtensions
                    }
                    val defaultFile = (videoList.ifEmpty { list }).maxByOrNull { it.sizeMb } ?: return

                    _state.value = _state.value.copy(
                        activeTitle = info.name(),
                        files = videoList.ifEmpty { list }
                    )
                    selectFile(defaultFile.index)
                }
            }
        }
    }

    fun selectFile(fileIndex: Int) {
        val handle = activeHandle ?: return
        val info = handle.torrentFile() ?: return
        val fs = info.files()
        if (fileIndex < 0 || fileIndex >= fs.numFiles()) return

        val priorities = Array(fs.numFiles()) { idx ->
            if (idx == fileIndex) Priority.TOP_PRIORITY else Priority.IGNORE
        }
        handle.prioritizeFiles(priorities)
        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)

        val videoFile = File(saveDir, fs.filePath(fileIndex))
        server.currentFile = videoFile
        _state.value = _state.value.copy(
            status = "Buffering sequentially...",
            fileName = videoFile.name,
            selectedIndex = fileIndex,
            streamUrl = "${server.streamUrl()}?i=$fileIndex"
        )
    }

    fun start() {
        server.start()
        session.addListener(listener)
        session.start()
    }

fun startMagnet(magnetUri: String, titleHint: String = "") {
        val cleanUri = magnetUri.trim()
        if (!cleanUri.startsWith("magnet:?")) {
            _state.value = _state.value.copy(status = "Invalid magnet link")
            return
        }
        _state.value = StreamUiState(
            status = "Connecting to peers...",
            activeMagnet = cleanUri,
            activeTitle = titleHint
        )
        try {
            if (!session.isRunning) {
                session.start()
            }
            if (!saveDir.exists()) {
                saveDir.mkdirs()
            }
            val params = AddTorrentParams.parseMagnetUri(cleanUri)
            params.savePath = saveDir.absolutePath
            params.flags = TorrentFlags.SEQUENTIAL_DOWNLOAD
            val swigSession = session.swig()
            if (swigSession == null) {
                _state.value = _state.value.copy(status = "Error: torrent engine not ready")
                return
            }
            swigSession.async_add_torrent(params.swig())
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                status = "Error: ${e.message ?: e.javaClass.simpleName}"
            )
        }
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
