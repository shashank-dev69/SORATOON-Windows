package com.soratoon.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lagradost.cloudstream3.*
import com.soratoon.desktop.data.*
import com.soratoon.desktop.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private val NetflixRed = Color(0xFFE50914)
private val CrunchyrollOrange = Color(0xFFF47521)

private val imageClient = OkHttpClient.Builder()
    .dns(CloudflareDns)
    .followRedirects(true)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

private val bitmapCache = ConcurrentHashMap<String, ImageBitmap>()
private val landscapeCache = ConcurrentHashMap<String, Boolean>()

@Composable
fun RemoteImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    onRatioDetected: ((Boolean) -> Unit)? = null
) {
    var bmp by remember(url) { mutableStateOf(url?.let { bitmapCache[it] }) }

    LaunchedEffect(url) {
        if (url.isNullOrBlank()) return@LaunchedEffect
        val cached = bitmapCache[url]
        if (cached != null) {
            bmp = cached
            onRatioDetected?.invoke(cached.width > cached.height * 1.15f)
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", com.soratoon.desktop.data.USER_AGENT).build()
                val bytes = imageClient.newCall(req).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
                    ?: return@runCatching null
                SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull()
        }
        if (loaded != null) {
            if (bitmapCache.size > 350) bitmapCache.clear()
            bitmapCache[url] = loaded
            val isLand = loaded.width > loaded.height * 1.15f
            landscapeCache[url] = isLand
            bmp = loaded
            onRatioDetected?.invoke(isLand)
        }
    }

    if (bmp != null) {
        Image(
            bitmap = bmp!!,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier.background(Color(0xFF16161E)), contentAlignment = Alignment.Center) {
            if (!contentDescription.isNullOrBlank()) {
                Text(contentDescription.take(2).uppercase(), color = Color.Gray, fontWeight = FontWeight.Bold)
            }
        }
    }
}

fun main() = application {
    val controller = remember { SoratoonDesktopController() }
    val contentMode by controller.contentMode.collectAsState()
    val isAnime = contentMode == ContentMode.ANIME
    val primaryAccent = if (isAnime) CrunchyrollOrange else NetflixRed

    Window(
        onCloseRequest = ::exitApplication,
        title = "SORATOON Desktop",
        icon = painterResource("kakashi_logo.png"),
        state = rememberWindowState(width = 1280.dp, height = 820.dp)
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = primaryAccent,
                background = Color(0xFF0A0A0D),
                surface = Color(0xFF121218),
                onBackground = Color.White,
                onSurface = Color.White
            )
        ) {
            SoratoonDesktopApp(controller)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoratoonDesktopApp(vm: SoratoonDesktopController) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val contentMode by vm.contentMode.collectAsState()
    val detailState by vm.detailState.collectAsState()
    val extractState by vm.extractState.collectAsState()
    val downloadPicker by vm.downloadPickerState.collectAsState()
    val activePlayer by vm.activePlayer.collectAsState()
    val statusMessage by vm.statusMessage.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var modeMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        if (!statusMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(statusMessage!!)
            vm.clearStatus()
        }
    }

    val accent = when (contentMode) {
        ContentMode.ANIME -> CrunchyrollOrange
        ContentMode.LIVE_CHANNELS -> Color(0xFF38BDF8)
        ContentMode.EVERYTHING -> NetflixRed
    }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0A0A0D))) {
        Scaffold(
            containerColor = Color(0xFF0A0A0D),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0E0E13)),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource("kakashi_logo.png"),
                                contentDescription = "SORATOON",
                                modifier = Modifier.size(34.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("SORATOON", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Surface(color = accent.copy(alpha = 0.2f), shape = RoundedCornerShape(4.dp)) {
                                Text("WINDOWS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accent, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    },
                    actions = {
                        Box {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Color(0xFF1E1E28),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.85f)),
                                modifier = Modifier.padding(end = 8.dp).clickable { modeMenuExpanded = true }
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(contentMode.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                }
                            }
                            DropdownMenu(expanded = modeMenuExpanded, onDismissRequest = { modeMenuExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("ANIME", fontWeight = FontWeight.Bold, color = if (contentMode == ContentMode.ANIME) CrunchyrollOrange else Color.White) },
                                    onClick = { vm.setContentMode(ContentMode.ANIME); modeMenuExpanded = false }
                                )
                                DropdownMenuItem(
                                    text = { Text("EVERYTHING", fontWeight = FontWeight.Bold, color = if (contentMode == ContentMode.EVERYTHING) NetflixRed else Color.White) },
                                    onClick = { vm.setContentMode(ContentMode.EVERYTHING); modeMenuExpanded = false }
                                )
                                DropdownMenuItem(
                                    text = { Text("LIVE CHANNELS", fontWeight = FontWeight.Bold, color = if (contentMode == ContentMode.LIVE_CHANNELS) Color(0xFF38BDF8) else Color.White) },
                                    onClick = { vm.setContentMode(ContentMode.LIVE_CHANNELS); modeMenuExpanded = false }
                                )
                            }
                        }
                        if (selectedTab == 0) {
                            IconButton(onClick = { vm.loadHome() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White)
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Row(modifier = Modifier.fillMaxSize().padding(padding)) {
                NavigationRail(containerColor = Color(0xFF0E0E13), modifier = Modifier.fillMaxHeight()) {
                    val railColors = NavigationRailItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = Color.White,
                        indicatorColor = accent.copy(alpha = 0.18f),
                        unselectedIconColor = Color(0xFF9090A0),
                        unselectedTextColor = Color(0xFF9090A0)
                    )
                    Spacer(Modifier.height(16.dp))
                    NavigationRailItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Home") }, colors = railColors)
                    Spacer(Modifier.height(8.dp))
                    NavigationRailItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.Search, null) }, label = { Text("Search") }, colors = railColors)
                    Spacer(Modifier.height(8.dp))
                    NavigationRailItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.Download, null) }, label = { Text("Downloads") }, colors = railColors)
                    Spacer(Modifier.height(8.dp))
                    NavigationRailItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") }, colors = railColors)
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 16.dp)) {
                    when (selectedTab) {
                        0 -> DesktopHomeTab(vm)
                        1 -> DesktopSearchTab(vm)
                        2 -> DesktopDownloadsTab(vm)
                        3 -> DesktopSettingsTab(vm)
                    }
                }
            }
        }

        detailState?.let { ds ->
            DesktopDetailOverlay(
                state = ds,
                accent = accent,
                onDismiss = { vm.closeDetail() },
                onWatch = { data, title -> vm.extractStreams(ds.provider, data, title, ds.response?.posterUrl, ds.response?.url.orEmpty()) },
                onDownload = { data, title -> vm.prepareDownload(ds.provider, data, title, ds.response?.posterUrl) }
            )
        }

        extractState?.let { es ->
            AlertDialog(
                onDismissRequest = { vm.closeExtract() },
                title = { Text(es.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                text = {
                    if (es.loading) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                            Text("Fetching playable streams...")
                        }
                    } else {
                        Text(es.error ?: "No streams found", color = Color(0xFFFF6B6B))
                    }
                },
                confirmButton = { TextButton(onClick = { vm.closeExtract() }) { Text("Close") } }
            )
        }

        downloadPicker?.let { dp ->
            AlertDialog(
                onDismissRequest = { vm.closeDownloadPicker() },
                title = { Text("Choose Download Quality") },
                text = {
                    when {
                        dp.loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                            Text("Extracting download links...")
                        }
                        dp.error != null -> Text(dp.error, color = Color(0xFFFF6B6B))
                        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            dp.options.forEach { opt ->
                                OutlinedButton(
                                    onClick = { vm.startDownload(dp.title, opt, dp.posterUrl) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(opt.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { vm.closeDownloadPicker() }) { Text("Close") } }
            )
        }

        activePlayer?.let { payload ->
            DesktopVideoPlayerOverlay(payload = payload, onClose = { vm.closePlayer() })
        }
    }
}

@Composable
fun DesktopHomeTab(vm: SoratoonDesktopController) {
    val selected by vm.selectedProvider.collectAsState()
    val homeLists by vm.homeLists.collectAsState()
    val loading by vm.homeLoading.collectAsState()
    val bootstrapping by vm.bootstrapping.collectAsState()
    val bootstrapError by vm.bootstrapError.collectAsState()
    val contentMode by vm.contentMode.collectAsState()
    val continueList by vm.continueWatching.collectAsState()
    val m3uPlaylist by vm.m3uPlaylist.collectAsState()
    val m3uLoading by vm.m3uLoading.collectAsState()
    val m3uError by vm.m3uError.collectAsState()
    val selectedCat by vm.selectedLiveCategory.collectAsState()
    val accent = when (contentMode) {
        ContentMode.ANIME -> CrunchyrollOrange
        ContentMode.LIVE_CHANNELS -> Color(0xFF38BDF8)
        ContentMode.EVERYTHING -> NetflixRed
    }

    if (contentMode == ContentMode.LIVE_CHANNELS) {
        Column(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
            val categories = m3uPlaylist?.categories.orEmpty()
            if (categories.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedCat == null,
                            onClick = { vm.setSelectedLiveCategory(null) },
                            label = { Text("All (${categories.size})") }
                        )
                    }
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCat == cat,
                            onClick = { vm.setSelectedLiveCategory(if (selectedCat == cat) null else cat) },
                            label = { Text(cat) }
                        )
                    }
                }
            }
            when {
                m3uLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent)
                }
                m3uError != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(m3uError!!, color = Color(0xFFFF6B6B))
                        Button(onClick = { vm.setContentMode(ContentMode.LIVE_CHANNELS) }) { Text("Retry") }
                    }
                }
                else -> {
                    val channels = if (selectedCat != null) m3uPlaylist?.channelsByCategory?.get(selectedCat).orEmpty()
                    else m3uPlaylist?.allChannels.orEmpty()
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 140.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(channels, key = { "${it.group}_${it.name}_${it.streams.firstOrNull()?.url.orEmpty()}" }) { ch ->
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF14141B)).clickable { vm.playM3uChannel(ch) }.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                RemoteImage(ch.logoUrl, ch.name, modifier = Modifier.size(68.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
                                Spacer(Modifier.height(6.dp))
                                Text(ch.name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (selected == null || bootstrapping || (loading && homeLists.isEmpty())) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (bootstrapError != null) {
                    Text(bootstrapError!!, color = Color(0xFFFF6B6B))
                    Button(onClick = { vm.retryBootstrap() }) { Text("Retry") }
                } else {
                    CircularProgressIndicator(color = accent)
                    Text("Loading ${contentMode.label}...", color = Color.LightGray)
                }
            }
        }
        return
    }

    val heroItem = remember(homeLists) {
        homeLists.firstOrNull()?.list?.firstOrNull { !it.posterUrl.isNullOrBlank() }
    }
    val modeContinue = remember(continueList, contentMode) {
        continueList.filter { it.mode == contentMode.name }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        heroItem?.let { feat ->
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { selected?.let { vm.openDetail(it, feat) } }
                ) {
                    RemoteImage(feat.posterUrl, feat.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(
                        modifier = Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(listOf(Color.Black.copy(0.88f), Color.Black.copy(0.35f), Color.Transparent))
                        )
                    )
                    Column(
                        modifier = Modifier.align(Alignment.BottomStart).padding(28.dp).widthIn(max = 520.dp)
                    ) {
                        Text(feat.name, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 2)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { selected?.let { vm.openDetail(it, feat) } },
                                colors = ButtonDefaults.buttonColors(containerColor = accent)
                            ) {
                                Icon(Icons.Default.PlayArrow, null)
                                Spacer(Modifier.width(4.dp))
                                Text("Watch Now", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(onClick = { selected?.let { vm.openDetail(it, feat, forceInfo = true) } }) {
                                Icon(Icons.Default.Info, null, tint = Color.White)
                                Spacer(Modifier.width(4.dp))
                                Text("Details", color = Color.White)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        if (modeContinue.isNotEmpty()) {
            item {
                Text("Continue Watching", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(bottom = 10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(modeContinue, key = { it.id }) { cw ->
                        Column(modifier = Modifier.width(200.dp)) {
                            Box(
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                                    .clickable { vm.resumeContinueItem(cw) }
                            ) {
                                RemoteImage(cw.posterUrl, cw.title, modifier = Modifier.fillMaxSize())
                                IconButton(
                                    onClick = { WatchHistoryStore.removeContinue(cw.id) },
                                    modifier = Modifier.align(Alignment.TopEnd).size(28.dp).background(Color.Black.copy(0.6f), CircleShape)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                                Box(modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(0.25f))) {
                                    Box(modifier = Modifier.fillMaxWidth(cw.progressFraction.coerceAtLeast(0.05f)).height(4.dp).background(accent))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(cw.title, fontSize = 12.sp, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        items(homeLists, key = { it.name }) { section ->
            Text(section.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(vertical = 8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(section.list) { item ->
                    DesktopMediaCard(item = item) {
                        selected?.let { vm.openDetail(it, item) }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
fun DesktopMediaCard(item: SearchResponse, fillWidth: Boolean = false, onClick: () -> Unit) {
    var isLand by remember(item.posterUrl) { mutableStateOf(item.posterUrl?.let { landscapeCache[it] } ?: false) }
    Column(
        modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(if (isLand) 210.dp else 135.dp))
            .clickable(onClick = onClick)
    ) {
        Card(
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF14141C)),
            modifier = Modifier.fillMaxWidth().aspectRatio(if (isLand) 16f / 9f else 2f / 3f)
        ) {
            RemoteImage(item.posterUrl, item.name, modifier = Modifier.fillMaxSize()) { isLand = it }
        }
        Spacer(Modifier.height(6.dp))
        Text(item.name, fontSize = 12.sp, color = Color(0xFFE5E5E5), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun DesktopSearchTab(vm: SoratoonDesktopController) {
    val contentMode by vm.contentMode.collectAsState()
    var query by remember(contentMode) { mutableStateOf("") }
    val results by vm.searchResults.collectAsState()
    val liveResults by vm.liveSearchResults.collectAsState()
    val m3uPlaylist by vm.m3uPlaylist.collectAsState()
    val searching by vm.searching.collectAsState()
    val accent = when (contentMode) {
        ContentMode.ANIME -> CrunchyrollOrange
        ContentMode.LIVE_CHANNELS -> Color(0xFF38BDF8)
        ContentMode.EVERYTHING -> NetflixRed
    }

    LaunchedEffect(query, contentMode) {
        val q = query.trim()
        if (contentMode == ContentMode.LIVE_CHANNELS) {
            vm.search(q)
        } else if (q.length >= 3) {
            delay(350)
            vm.search(q)
        } else if (q.isEmpty()) {
            vm.search("")
        }
    }

    val placeholder = when (contentMode) {
        ContentMode.ANIME -> "Search anime..."
        ContentMode.LIVE_CHANNELS -> "Search live channels..."
        ContentMode.EVERYTHING -> "Search movies & series..."
    }

    Column(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.weight(1f).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) {
                        vm.search(query); true
                    } else false
                }
            )
            Button(
                onClick = { vm.search(query) },
                colors = ButtonDefaults.buttonColors(containerColor = accent),
                modifier = Modifier.height(54.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search")
            }
        }
        Spacer(Modifier.height(14.dp))
        if (contentMode == ContentMode.LIVE_CHANNELS) {
            val channels = if (query.isBlank()) m3uPlaylist?.allChannels.orEmpty() else liveResults
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 140.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(channels, key = { "${it.group}_${it.name}_${it.streams.firstOrNull()?.url.orEmpty()}" }) { ch ->
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF14141B)).clickable { vm.playM3uChannel(ch) }.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        RemoteImage(ch.logoUrl, ch.name, modifier = Modifier.size(68.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
                        Spacer(Modifier.height(6.dp))
                        Text(ch.name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    }
                }
            }
        } else if (searching) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = accent) }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 150.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(results) { (provider, item) ->
                    DesktopMediaCard(item = item, fillWidth = true) { vm.openDetail(provider, item) }
                }
            }
        }
    }
}

@Composable
fun DesktopDetailOverlay(
    state: DetailState,
    accent: Color,
    onDismiss: () -> Unit,
    onWatch: (data: String, title: String) -> Unit,
    onDownload: (data: String, title: String) -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0A0A0D)) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = accent) }
                state.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(state.error, color = Color(0xFFFF6B6B)) }
                state.response != null -> {
                    val resp = state.response
                    val episodes: List<Episode> = when (resp) {
                        is TvSeriesLoadResponse -> resp.episodes
                        is AnimeLoadResponse -> resp.episodes.values.flatten()
                        else -> emptyList()
                    }
                    val seasons = remember(episodes) { episodes.map { it.season ?: 1 }.distinct().sorted() }
                    var selectedSeason by remember(seasons) { mutableIntStateOf(seasons.firstOrNull() ?: 1) }
                    val seasonEps = remember(episodes, selectedSeason) { episodes.filter { (it.season ?: 1) == selectedSeason } }

                    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth().height(340.dp)) {
                                RemoteImage(resp.posterUrl, resp.name, modifier = Modifier.fillMaxSize())
                                Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(0.35f), Color(0xFF0A0A0D)))))
                                Column(modifier = Modifier.align(Alignment.BottomStart).padding(28.dp)) {
                                    Text(resp.name, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                    resp.plot?.takeIf { it.isNotBlank() }?.let {
                                        Spacer(Modifier.height(6.dp))
                                        Text(it, color = Color.LightGray, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 720.dp))
                                    }
                                    if (resp is MovieLoadResponse) {
                                        Spacer(Modifier.height(14.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Button(onClick = { onWatch(resp.dataUrl, resp.name) }, colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                                                Icon(Icons.Default.PlayArrow, null)
                                                Spacer(Modifier.width(4.dp))
                                                Text("Play Movie", fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(onClick = { onDownload(resp.dataUrl, resp.name) }) {
                                                Icon(Icons.Default.Download, null, tint = Color.White)
                                                Spacer(Modifier.width(4.dp))
                                                Text("Download", color = Color.White)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (seasons.size > 1) {
                            item {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(seasons) { s ->
                                        FilterChip(
                                            selected = s == selectedSeason,
                                            onClick = { selectedSeason = s },
                                            label = { Text("Season $s") }
                                        )
                                    }
                                }
                            }
                        }

                        items(seasonEps) { ep ->
                            val epLabel = "S${ep.season ?: 1} E${ep.episode ?: 1} ${ep.name ?: ""}".trim()
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF14141C)),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
                                    .clickable { onWatch(ep.data, "${resp.name} - $epLabel") }
                            ) {
                                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.PlayArrow, null, tint = accent)
                                    Spacer(Modifier.width(12.dp))
                                    Text(epLabel, color = Color.White, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { onDownload(ep.data, "${resp.name} - $epLabel") }) {
                                        Icon(Icons.Default.Download, contentDescription = "Download", tint = Color.LightGray)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp).background(Color.Black.copy(0.6f), CircleShape)
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
        }
    }
}

@Composable
fun DesktopDownloadsTab(vm: SoratoonDesktopController) {
    val downloads by vm.downloads.collectAsState()
    Column(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) {
        Text("Downloads (${DefaultDownloadsDir.absolutePath})", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(12.dp))
        if (downloads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No downloads yet", color = Color.Gray)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(downloads, key = { it.id }) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14141C)), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.Bold, color = Color.White)
                                val sub = when (item.status) {
                                    DownloadStatus.DOWNLOADING -> "${DesktopDownloadManager.formatBytes(item.downloadedBytes)} / ${DesktopDownloadManager.formatBytes(item.totalBytes)} • ${DesktopDownloadManager.formatSpeed(item.speedBytesPerSec)}"
                                    DownloadStatus.COMPLETED -> "${DesktopDownloadManager.formatBytes(item.totalBytes)} • Ready"
                                    else -> item.error ?: item.status.name
                                }
                                Text(sub, fontSize = 12.sp, color = Color.LightGray)
                                if (item.status == DownloadStatus.DOWNLOADING) {
                                    Spacer(Modifier.height(6.dp))
                                    LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            if (item.status == DownloadStatus.COMPLETED) {
                                TextButton(onClick = { vm.playOfflineDownload(item) }) { Text("Play") }
                            }
                            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                                IconButton(onClick = { DesktopDownloadManager.cancelDownload(item.id) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Color.White)
                                }
                            } else {
                                IconButton(onClick = { DesktopDownloadManager.deleteDownload(item.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFFF6B6B))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DesktopSettingsTab(vm: SoratoonDesktopController) {
    val defaultQ by AppSettings.defaultQuality.collectAsState()
    val directPlay by AppSettings.directPlay.collectAsState()
    val cfg by vm.remoteConfig.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14141C)), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Default Stream Quality", fontWeight = FontWeight.Bold, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("1080", "720", "480", "360").forEach { q ->
                        FilterChip(selected = defaultQ == q, onClick = { AppSettings.setDefaultQuality(q) }, label = { Text("${q}p") })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Direct Play Movies (Skip Details)", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = directPlay, onCheckedChange = { AppSettings.setDirectPlay(it) })
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14141C)), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SORATOON Desktop v1.0.10", fontWeight = FontWeight.Bold, color = Color.White)
                Text("Remote Config Latest: v${cfg.latestVersionName}", color = Color.LightGray, fontSize = 13.sp)
                Text("Downloads Folder: ${DefaultDownloadsDir.absolutePath}", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}
