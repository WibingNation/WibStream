package com.streamtorrent.app

import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WibBg = Color(0xFF0A0C12)
private val WibSurface = Color(0xFF131620)
private val WibCard = Color(0xFF1B2030)
private val WibAccent = Color(0xFF00D4FF)
private val WibAccentAlt = Color(0xFF7B61FF)

class MainActivity : ComponentActivity() {

    private lateinit var engine: TorrentEngine
    private lateinit var db: AppDatabase
    private var incomingMagnet = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val msg = android.util.Log.getStackTraceString(throwable)
            runOnUiThread {
                val tv = android.widget.TextView(this).apply {
                    text = "CRASH:\n\n$msg"
                    setTextColor(android.graphics.Color.WHITE)
                    setBackgroundColor(android.graphics.Color.rgb(40, 10, 10))
                    setPadding(32, 64, 32, 32)
                    textSize = 12f
                    setTextIsSelectable(true)
                }
                setContentView(android.widget.ScrollView(this).apply { addView(tv) })
            }
            android.os.SystemClock.sleep(5000)
            defaultHandler?.uncaughtException(thread, throwable)
        }

        engine = TorrentEngine(this)
        db = AppDatabase.get(this)
        engine.start()
        handleIntent(intent)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = WibBg,
                    surface = WibSurface,
                    primary = WibAccent,
                    secondary = WibAccentAlt,
                    onPrimary = Color(0xFF051018),
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = WibBg) {
                    WibStreamApp(
                        engine = engine,
                        dao = db.libraryDao(),
                        incomingMagnet = incomingMagnet.value,
                        onMagnetConsumed = { incomingMagnet.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data?.toString()
        if (data != null && data.startsWith("magnet:?")) {
            incomingMagnet.value = data
        }
    }

    override fun onDestroy() {
        engine.stop()
        super.onDestroy()
    }
}

private enum class AppTab { HOME, SEARCH, MY_LIST, PLAYER }

@Composable
fun WibStreamApp(
    engine: TorrentEngine,
    dao: LibraryDao,
    incomingMagnet: String?,
    onMagnetConsumed: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val uiState by engine.state.collectAsState()
    val libraryItems by dao.getAll().collectAsState(initial = emptyList())

    var selectedTab by remember { mutableStateOf(AppTab.HOME) }
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(incomingMagnet) {
        if (incomingMagnet != null) {
            engine.startMagnet(incomingMagnet)
            dao.upsert(LibraryItem(magnetUri = incomingMagnet, title = "Loading torrent..."))
            selectedTab = AppTab.PLAYER
            onMagnetConsumed()
        }
    }

    LaunchedEffect(Unit) {
        var lastSavedProgress = -1f
        var lastSavedMagnet = ""
        while (true) {
            engine.refreshStats()
            val s = engine.state.value
            val changed = s.activeMagnet != lastSavedMagnet ||
                kotlin.math.abs(s.progress - lastSavedProgress) >= 0.01f
            if (s.activeMagnet.isNotEmpty() && s.activeTitle.isNotEmpty() && changed) {
                dao.upsert(
                    LibraryItem(
                        magnetUri = s.activeMagnet,
                        title = s.activeTitle,
                        progress = s.progress
                    )
                )
                lastSavedMagnet = s.activeMagnet
                lastSavedProgress = s.progress
            }
            delay(1500L)
        }
    }

    Scaffold(
        containerColor = WibBg,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0E111A)) {
                NavigationBarItem(
                    selected = selectedTab == AppTab.HOME,
                    onClick = { selectedTab = AppTab.HOME },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home") }
                )
                NavigationBarItem(
                    selected = selectedTab == AppTab.SEARCH,
                    onClick = { selectedTab = AppTab.SEARCH },
                    icon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                    label = { Text("Search") }
                )
                NavigationBarItem(
                    selected = selectedTab == AppTab.MY_LIST,
                    onClick = { selectedTab = AppTab.MY_LIST },
                    icon = { Icon(Icons.Default.Bookmark, contentDescription = "Library") },
                    label = { Text("Library") }
                )
                NavigationBarItem(
                    selected = selectedTab == AppTab.PLAYER,
                    onClick = { selectedTab = AppTab.PLAYER },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Player") },
                    label = { Text("Player") }
                )
            }
        },
        floatingActionButton = {
            if (selectedTab != AppTab.PLAYER) {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = WibAccent,
                    contentColor = Color(0xFF051018)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add Magnet")
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                AppTab.HOME -> HomeScreen(
                    items = libraryItems,
                    onPlayItem = { item ->
                        engine.startMagnet(item.magnetUri, item.title)
                        selectedTab = AppTab.PLAYER
                    },
                    onAddClick = { showAddDialog = true }
                )
                AppTab.SEARCH -> SearchScreen(
                    onStreamResult = { title, magnet ->
                        engine.startMagnet(magnet, title)
                        scope.launch {
                            dao.upsert(LibraryItem(magnetUri = magnet, title = title))
                        }
                        selectedTab = AppTab.PLAYER
                    }
                )
                AppTab.MY_LIST -> LibraryScreen(
                    items = libraryItems,
                    onPlayItem = { item ->
                        engine.startMagnet(item.magnetUri, item.title)
                        selectedTab = AppTab.PLAYER
                    },
                    onDeleteItem = { item ->
                        scope.launch { dao.delete(item) }
                    }
                )
                AppTab.PLAYER -> PlayerScreen(
                    uiState = uiState,
                    onSelectEpisode = { engine.selectFile(it) }
                )
            }
        }
    }

    if (showAddDialog) {
        AddMagnetDialog(
            onDismiss = { showAddDialog = false },
            onSubmit = { title, magnet ->
                val safeTitle = title.ifBlank { "Untitled Stream" }
                engine.startMagnet(magnet, safeTitle)
                scope.launch {
                    dao.upsert(LibraryItem(magnetUri = magnet, title = safeTitle))
                }
                showAddDialog = false
                selectedTab = AppTab.PLAYER
            }
        )
    }
}

@Composable
private fun HomeScreen(
    items: List<LibraryItem>,
    onPlayItem: (LibraryItem) -> Unit,
    onAddClick: () -> Unit
) {
    val featured = items.firstOrNull()
    val continueWatching = items.filter { it.progress in 0.01f..0.98f }
    val completed = items.filter { it.progress >= 0.99f }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF1A2340), Color(0xFF0E1324), WibBg)
                        )
                    )
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "WIBSTREAM",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Black,
                            color = WibAccent
                        )
                    )
                    AssistChip(
                        onClick = onAddClick,
                        label = { Text("+ Magnet") }
                    )
                }

                Column(modifier = Modifier.align(Alignment.BottomStart)) {
                    Text(
                        text = if (featured != null) "FEATURED STREAM" else "READY TO STREAM",
                        style = MaterialTheme.typography.labelSmall,
                        color = WibAccent
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = featured?.title ?: "Your Personal\nTorrent Theater",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { if (featured != null) onPlayItem(featured) else onAddClick() },
                            colors = ButtonDefaults.buttonColors(containerColor = WibAccent)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (featured != null) "Play Now" else "Add Link")
                        }
                        if (featured != null) {
                            OutlinedButton(onClick = onAddClick) {
                                Text("Add New")
                            }
                        }
                    }
                }
            }
        }

        if (continueWatching.isNotEmpty()) {
            item {
                CarouselRow(
                    title = "Continue Watching",
                    items = continueWatching,
                    onPlayItem = onPlayItem
                )
            }
        }

        if (items.isNotEmpty()) {
            item {
                CarouselRow(
                    title = "Recently Added",
                    items = items,
                    onPlayItem = onPlayItem
                )
            }
        }

        if (completed.isNotEmpty()) {
            item {
                CarouselRow(
                    title = "Downloaded & Ready",
                    items = completed,
                    onPlayItem = onPlayItem
                )
            }
        }

        if (items.isEmpty()) {
            item {
                Text(
                    text = "Tap Search to find anime or movies, or tap + Magnet above to add a link directly.",
                    color = Color.Gray,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun CarouselRow(
    title: String,
    items: List<LibraryItem>,
    onPlayItem: (LibraryItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items, key = { it.magnetUri }) { item ->
                Column(
                    modifier = Modifier
                        .width(140.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(WibCard)
                        .clickable { onPlayItem(item) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(175.dp)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF23304D), Color(0xFF141827))
                                )
                            )
                            .padding(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = WibAccent.copy(alpha = 0.85f),
                            modifier = Modifier.align(Alignment.Center).size(36.dp)
                        )
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart)
                        )
                    }
                    LinearProgressIndicator(
                        progress = { item.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = WibAccent,
                        trackColor = Color(0xFF262C3D)
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    onStreamResult: (title: String, magnet: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf(FeedClient.defaultSources) }
    var selectedSource by remember { mutableStateOf(FeedClient.defaultSources.first()) }
    var jackettHost by remember { mutableStateOf("127.0.0.1:9117") }
    var jackettApiKey by remember { mutableStateOf("") }
    var useJackettChip by remember { mutableStateOf(false) }
    var saveToHidden by remember { mutableStateOf(false) }
    var followedShows by remember { mutableStateOf(setOf<String>()) }
    var showManageSources by remember { mutableStateOf(false) }

    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val warmPillBg = Color(0xFFF0E8DC)
    val warmPillText = Color(0xFF14120E)
    val darkBarBg = Color(0xFF181410)
    val darkBorder = Color(0xFF332D26)
    val isFollowingCurrent = query.isNotBlank() && followedShows.contains(query.trim().lowercase())

    fun runSearch() {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            isLoading = true
            errorMessage = null
            FeedClient.search(selectedSource, trimmed)
                .onSuccess { list ->
                    results = list
                    if (list.isEmpty()) errorMessage = "No results found."
                }
                .onFailure { err ->
                    results = emptyList()
                    errorMessage = err.message ?: "Search failed."
                }
            isLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E0B08))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = Color(0xFF9A9288)
                )
            },
            placeholder = {
                Text(
                    "Search your sources: title, show + S01, year...",
                    color = Color(0xFF9A9288),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = darkBarBg,
                unfocusedContainerColor = darkBarBg,
                focusedBorderColor = warmPillBg.copy(alpha = 0.6f),
                unfocusedBorderColor = darkBorder,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            modifier = Modifier.fillMaxWidth()
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Surface(
                    shape = CircleShape,
                    color = if (!useJackettChip) warmPillBg else darkBarBg,
                    border = if (!useJackettChip) null else BorderStroke(1.dp, darkBorder),
                    modifier = Modifier.clickable {
                        useJackettChip = false
                        if (query.isNotBlank()) runSearch()
                    }
                ) {
                    Text(
                        text = selectedSource.name,
                        color = if (!useJackettChip) warmPillText else Color.White,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }

            item {
                Surface(
                    shape = CircleShape,
                    color = if (useJackettChip) warmPillBg else darkBarBg,
                    border = if (useJackettChip) null else BorderStroke(1.dp, darkBorder),
                    modifier = Modifier.clickable {
                        useJackettChip = true
                        showManageSources = true
                    }
                ) {
                    Text(
                        text = jackettHost,
                        color = if (useJackettChip) warmPillText else Color.White,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }

            item {
                Surface(
                    shape = CircleShape,
                    color = darkBarBg,
                    border = BorderStroke(1.dp, darkBorder),
                    modifier = Modifier.clickable { showManageSources = true }
                ) {
                    Text(
                        text = "Manage Sources",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }

            item {
                Surface(
                    shape = CircleShape,
                    color = if (isFollowingCurrent) warmPillBg else darkBarBg,
                    border = if (isFollowingCurrent) null else BorderStroke(1.dp, darkBorder),
                    modifier = Modifier.clickable {
                        val key = query.trim().lowercase()
                        if (key.isNotEmpty()) {
                            followedShows = if (followedShows.contains(key)) {
                                followedShows - key
                            } else {
                                followedShows + key
                            }
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = null,
                            tint = if (isFollowingCurrent) warmPillText else Color(0xFFD5CFC7),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isFollowingCurrent) "Following" else "Follow This Show",
                            color = if (isFollowingCurrent) warmPillText else Color.White,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Switch(
                checked = saveToHidden,
                onCheckedChange = { saveToHidden = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = warmPillBg,
                    checkedTrackColor = Color(0xFF4A4035),
                    uncheckedThumbColor = warmPillBg,
                    uncheckedTrackColor = Color(0xFF2B251F),
                    uncheckedBorderColor = Color.Transparent
                )
            )
            Text(
                text = "Save to Hidden",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        if (isLoading) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = warmPillBg)
            }
        } else if (errorMessage != null) {
            Text(
                text = errorMessage!!,
                color = Color(0xFFB3ABA1),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.magnetUri }) { item ->
                Surface(
                    color = darkBarBg,
                    border = BorderStroke(1.dp, darkBorder),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onStreamResult(item.title, item.magnetUri) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            val metaParts = mutableListOf<String>()
                            if (item.sizeText.isNotBlank()) metaParts.add(item.sizeText)
                            if (item.seeders.isNotBlank()) metaParts.add("Seeds: ${item.seeders}")
                            Text(
                                text = metaParts.joinToString("  •  "),
                                style = MaterialTheme.typography.bodySmall,
                                color = warmPillBg
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "Stream",
                            tint = warmPillBg
                        )
                    }
                }
            }
        }
    }

    if (showManageSources) {
        var newName by remember { mutableStateOf("") }
        var newUrl by remember { mutableStateOf("https://nyaa.si/?page=rss&c=1_2&f=0&q={query}") }
        var hostInput by remember { mutableStateOf(jackettHost) }
        var apiKeyInput by remember { mutableStateOf(jackettApiKey) }

        AlertDialog(
            onDismissRequest = { showManageSources = false },
            containerColor = Color(0xFF181410),
            title = { Text("Manage Sources", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Active Source", style = MaterialTheme.typography.labelMedium, color = warmPillBg)
                    sources.forEach { src ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (src.id == selectedSource.id) Color(0xFF2B241C) else Color.Transparent)
                                .clickable {
                                    selectedSource = src
                                    useJackettChip = false
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(src.name, color = Color.White, modifier = Modifier.weight(1f))
                            if (src.id == selectedSource.id) {
                                Text("Active", color = warmPillBg, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    HorizontalDivider(color = darkBorder)
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("Jackett / Host") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Jackett API Key") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Add Source Name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newUrl,
                        onValueChange = { newUrl = it },
                        label = { Text("RSS / Feed URL ({query})") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = warmPillBg,
                        contentColor = warmPillText
                    ),
                    onClick = {
                        if (hostInput.isNotBlank()) jackettHost = hostInput.trim()
                        jackettApiKey = apiKeyInput.trim()
                        val updatedJackett = FeedSource(
                            id = "jackett_all",
                            name = "Jackett (All Indexers)",
                            urlTemplate = FeedClient.buildJackettUrl(jackettHost, jackettApiKey)
                        )
                        sources = sources.map { if (it.id == "jackett_all") updatedJackett else it }
                        if (selectedSource.id == "jackett_all") selectedSource = updatedJackett
                        if (newName.isNotBlank() && newUrl.contains("{query}")) {
                            val added = FeedSource(
                                id = "custom_${System.currentTimeMillis()}",
                                name = newName.trim(),
                                urlTemplate = newUrl.trim()
                            )
                            sources = sources + added
                            selectedSource = added
                        }
                        showManageSources = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManageSources = false }) {
                    Text("Close", color = Color.LightGray)
                }
            }
        )
    }
}

@Composable
private fun LibraryScreen(
    items: List<LibraryItem>,
    onPlayItem: (LibraryItem) -> Unit,
    onDeleteItem: (LibraryItem) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "My Library",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
        )
        if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No saved streams yet.", color = Color.Gray)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items, key = { it.magnetUri }) { item ->
                    Surface(
                        color = WibCard,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onPlayItem(item) }
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { item.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(3.dp),
                                    color = WibAccent
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            IconButton(onClick = { onDeleteItem(item) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = Color.LightGray)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerScreen(
    uiState: StreamUiState,
    onSelectEpisode: (Int) -> Unit
) {
    val context = LocalContext.current
    val exoPlayer = remember {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_500, 3_000)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    LaunchedEffect(uiState.streamUrl) {
        val url = uiState.streamUrl ?: return@LaunchedEffect
        if (url.isBlank()) return@LaunchedEffect
        try {
            exoPlayer.stop()
            exoPlayer.setMediaItem(MediaItem.fromUri(url))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } catch (_: Exception) {
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                }
            },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
        )

        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = uiState.activeTitle.ifEmpty { "No active stream" },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            LinearProgressIndicator(
                progress = { uiState.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = WibAccent
            )
            Text(
                text = "${uiState.status}  •  ${uiState.downloadRateKbs} KB/s",
                style = MaterialTheme.typography.bodySmall,
                color = Color.LightGray
            )
        }

        if (uiState.files.size > 1) {
            Text(
                text = "Files / Episodes",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(uiState.files, key = { it.index }) { file ->
                    val isSelected = file.index == uiState.selectedIndex
                    Surface(
                        color = if (isSelected) Color(0xFF132D3B) else WibCard,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onSelectEpisode(file.index) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = file.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                color = if (isSelected) WibAccent else Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${file.sizeMb} MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerScreen(
    uiState: StreamUiState,
    onSelectEpisode: (Int) -> Unit
) {
    val context = LocalContext.current

    fun openInVlc(rawUrl: String) {
        try {
            val fileUri = Uri.parse(rawUrl)
            val contentUri = if (fileUri.scheme == "file" && fileUri.path != null) {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    File(fileUri.path!!)
                )
            } else {
                fileUri
            }

            val vlcIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "video/*")
                setPackage("org.videolan.vlc")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            try {
                context.startActivity(vlcIntent)
            } catch (_: Exception) {
                // Fallback: let Android open any installed video player
                val chooser = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "video/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(chooser, "Open video with"))
            }
        } catch (e: Exception) {
            Toast.makeText(
                context,
                "Could not open VLC: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            color = WibCard,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = uiState.activeTitle.ifEmpty { "No active stream" },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { uiState.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = WibAccent
                )
                Text(
                    text = "${uiState.status}  •  ${uiState.downloadRateKbs} KB/s",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                Button(
                    onClick = {
                        val url = uiState.streamUrl
                        if (url.isNullOrBlank()) {
                            Toast.makeText(
                                context,
                                "Waiting for metadata / download to start first...",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            openInVlc(url)
                        }
                    },
                    enabled = !uiState.streamUrl.isNullOrBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = WibAccent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (!uiState.streamUrl.isNullOrBlank()) {
                            "Open in VLC"
                        } else {
                            "Waiting for file..."
                        }
                    )
                }
            }
        }

        if (uiState.files.size > 1) {
            Text(
                text = "Files / Episodes",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(uiState.files, key = { it.index }) { file ->
                    val isSelected = file.index == uiState.selectedIndex
                    Surface(
                        color = if (isSelected) Color(0xFF132D3B) else WibCard,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectEpisode(file.index) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = file.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                color = if (isSelected) WibAccent else Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${file.sizeMb} MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray
                            )
                        }
                    }
                }
            }
        }
    }
}
