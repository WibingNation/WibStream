package com.streamtorrent.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private lateinit var engine: TorrentEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = TorrentEngine(this)
        engine.start()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0E0E10),
                    surface = Color(0xFF18181B),
                    primary = Color(0xFFE50914)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    StreamScreen(engine)
                }
            }
        }
    }

    override fun onDestroy() {
        engine.stop()
        super.onDestroy()
    }
}

@Composable
fun StreamScreen(engine: TorrentEngine) {
    val context = LocalContext.current
    val uiState by engine.state.collectAsState()
    var magnetInput by remember { mutableStateOf("") }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build()
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    // Poll download progress every second
    LaunchedEffect(Unit) {
        while (true) {
            engine.refreshStats()
            delay(1000L)
        }
    }

    // Start playback when local stream URL becomes ready
    LaunchedEffect(uiState.streamUrl) {
        uiState.streamUrl?.let { url ->
            exoPlayer.setMediaItem(MediaItem.fromUri(url))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("StreamTorrent", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = magnetInput,
            onValueChange = { magnetInput = it },
            label = { Text("Paste magnet:? link") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Button(
            onClick = { engine.startMagnet(magnetInput.trim()) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Stream & Download")
        }

        LinearProgressIndicator(
            progress = { uiState.progress },
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = "${uiState.status}  •  ${uiState.downloadRateKbs} KB/s",
            style = MaterialTheme.typography.bodyMedium
        )

        if (uiState.fileName.isNotEmpty()) {
            Text(
                text = uiState.fileName,
                style = MaterialTheme.typography.bodySmall,
                color = Color.LightGray
            )
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
        )
    }
}
