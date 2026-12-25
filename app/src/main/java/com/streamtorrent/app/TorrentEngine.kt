package com.streamtorrent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.Executors

data class TorrentFileItem(
    val index: Int,
    val name: String,
    val sizeMb: Long
)

data class StreamUiState(
    val activeMagnet: String = "",
    val activeTitle: String = "",
    val status: String = "Idle",
    val progress: Float = 0f,
    val downloadRateKbs: Int = 0,
    val streamUrl: String? = null,
    val files: List<TorrentFileItem> = emptyList(),
    val selectedIndex: Int = -1
)

class TorrentEngine(context: Context) {

    private val saveDir = File(context.filesDir, "torrents").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor()
    private val session = SessionManager()
    private val _state = MutableStateFlow(StreamUiState())
    val state: StateFlow<StreamUiState> = _state.asStateFlow()

    @Volatile
    private var currentHandle: TorrentHandle? = null

    @Volatile
    private var isStarted = false

    private val extraTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "http://tracker.opentrackr.org:1337/announce"
    ).joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.METADATA_RECEIVED.swig()
        )

        override fun alert(alert: Alert<*>) {
            if (alert is MetadataReceivedAlert) {
                try {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        currentHandle = handle
                        populateFilesAndStartStream(handle)
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun start() {
        executor.execute {
            if (isStarted) return@execute
            try {
                val settings = SettingsPack().apply {
                    setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
                    setString(
                        settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                        "router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.aelitis.com:6881"
                    )
                    setInteger(settings_pack.int_types.connections_limit.swigValue(), 120)
                }

                session.addListener(alertListener)
                session.start(SessionParams(settings))
                isStarted = true
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    status = "Engine start error: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun startMagnet(magnetUri: String, title: String = "Loading torrent...") {
        val cleanMagnet = magnetUri.trim()
        if (!cleanMagnet.startsWith("magnet:?")) {
            _state.value = _state.value.copy(status = "Invalid magnet link")
            return
        }

        val boostedMagnet = if (cleanMagnet.contains("&tr=")) cleanMagnet else cleanMagnet + extraTrackers

        _state.value = StreamUiState(
            activeMagnet = cleanMagnet,
            activeTitle = title,
            status = "Connecting to peers...",
            progress = 0f,
            downloadRateKbs = 0,
            streamUrl = null
        )

        executor.execute {
            try {
                if (!isStarted) {
                    val settings = SettingsPack().apply {
                        setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                        setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                        setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                        setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
                        setString(
                            settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                            "router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.aelitis.com:6881"
                        )
                        setInteger(settings_pack.int_types.connections_limit.swigValue(), 120)
                    }
                    session.addListener(alertListener)
                    session.start(SessionParams(settings))
                    isStarted = true
                }

                currentHandle?.let { old ->
                    try {
                        if (old.isValid) session.remove(old)
                    } catch (_: Throwable) {
                    }
                }
                currentHandle = null

                val params = AddTorrentParams.parseMagnetUri(boostedMagnet)
                params.swig().setSave_path(saveDir.absolutePath)
                val swigSession = session.swig() ?: return@execute
                val ec = error_code()
                val rawHandle = swigSession.add_torrent(params.swig(), ec)
                val handle = TorrentHandle(rawHandle)
                
                if (handle.isValid) {
                    currentHandle = handle
                    if (handle.status().hasMetadata()) {
                        populateFilesAndStartStream(handle)
                    }
                }
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    status = "Failed to start: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    private fun populateFilesAndStartStream(handle: TorrentHandle) {
        try {
            val info = handle.torrentFile() ?: return
            val storage = info.files()
            val numFiles = storage.numFiles()
            val list = mutableListOf<TorrentFileItem>()
            var largestVideoIdx = 0
            var largestVideoSize = -1L

            for (i in 0 until numFiles) {
                val path = storage.filePath(i)
                val sizeBytes = storage.fileSize(i)
                val sizeMb = sizeBytes / (1024L * 1024L)
                list.add(TorrentFileItem(index = i, name = File(path).name, sizeMb = sizeMb))

                val lower = path.lowercase()
                val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".avi")
                if (isVideo && sizeBytes > largestVideoSize) {
                    largestVideoSize = sizeBytes
                    largestVideoIdx = i
                }
            }

            _state.value = _state.value.copy(
                activeTitle = _state.value.activeTitle.ifBlank { info.name() },
                files = list,
                selectedIndex = largestVideoIdx
            )

            selectFile(largestVideoIdx)
        } catch (_: Throwable) {
        }
    }

    fun selectFile(index: Int) {
        executor.execute {
            try {
                val handle = currentHandle ?: return@execute
                if (!handle.isValid) return@execute
                val info = handle.torrentFile() ?: return@execute
                val numFiles = info.files().numFiles()
                if (index !in 0 until numFiles) return@execute

                val priorities = Array(numFiles) { i ->
                    if (i == index) Priority.TOP_PRIORITY else Priority.IGNORE
                }
                handle.prioritizeFiles(priorities)

                val filePath = File(saveDir, info.files().filePath(index))
                _state.value = _state.value.copy(
                    selectedIndex = index,
                    status = "Buffering file...",
                    streamUrl = if (filePath.exists()) filePath.toURI().toString() else _state.value.streamUrl
                )
            } catch (_: Throwable) {
            }
        }
    }

    fun refreshStats() {
        val handle = currentHandle ?: return
        try {
            if (!handle.isValid) return
            val status = handle.status()
            val progress = status.progress().coerceIn(0f, 1f)
            val rateKbs = status.downloadRate() / 1024
            val peers = status.numPeers()
            val seeds = status.numSeeds()
            val pct = (progress * 100f).toInt()

            val stateText = when {
                !status.hasMetadata() -> "Fetching metadata... • Peers: $peers"
                progress >= 0.99f -> "Ready (100%) • Peers: $peers"
                else -> "Downloading ($pct%) • Peers: $peers • Seeds: $seeds"
            }

            var url = _state.value.streamUrl
            val idx = _state.value.selectedIndex
            if (url == null && idx >= 0 && status.hasMetadata()) {
                val info = handle.torrentFile()
                if (info != null) {
                    val file = File(saveDir, info.files().filePath(idx))
                    if (file.exists() && file.length() > 512L * 1024L) {
                        url = file.toURI().toString()
                    }
                }
            }

            _state.value = _state.value.copy(
                status = stateText,
                progress = progress,
                downloadRateKbs = rateKbs,
                streamUrl = url
            )
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        executor.execute {
            try {
                session.removeListener(alertListener)
                if (isStarted) {
                    session.stop()
                    isStarted = false
                }
            } catch (_: Throwable) {
            }
        }
        executor.shutdownNow()
    }
}
