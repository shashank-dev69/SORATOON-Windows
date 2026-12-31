package com.soratoon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soratoon.desktop.data.StreamOption
import com.soratoon.desktop.data.WatchHistoryStore
import kotlinx.coroutines.delay
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.base.TrackDescription
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

private enum class AspectMode(val label: String, val ratio: String?, val crop: String?) {
    DEFAULT("Fit", null, null),
    R_16_9("16:9", "16:9", null),
    R_4_3("4:3", "4:3", null),
    R_21_9("21:9", "21:9", null),
    FILL("Fill", null, "16:9")
}

private enum class SidePanelTab(val title: String) {
    SOURCE("Sources / Quality"),
    AUDIO("Audio Languages"),
    SUBTITLES("Subtitles"),
    SPEED("Playback Speed")
}

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f)

@Composable
fun DesktopVideoPlayerOverlay(
    payload: DirectPlayPayload,
    onClose: () -> Unit
) {
    var currentIndex by remember { mutableIntStateOf(payload.initialIndex.coerceIn(0, (payload.streams.size - 1).coerceAtLeast(0))) }
    var triedIndices by remember { mutableStateOf(setOf<Int>()) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(payload.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var volume by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(AspectMode.DEFAULT) }
    var barsVisible by remember { mutableStateOf(true) }
    var controlsLocked by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var activePanel by remember { mutableStateOf<SidePanelTab?>(null) }

    var audioTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var currentAudioTrack by remember { mutableIntStateOf(-1) }
    var subTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var currentSubTrack by remember { mutableIntStateOf(-1) }
    var activeExtSubUrl by remember { mutableStateOf<String?>(null) }

    val currentStream: StreamOption? = payload.streams.getOrNull(currentIndex)

    fun showStatus(msg: String) {
        statusBanner = msg
    }

    LaunchedEffect(statusBanner) {
        if (statusBanner != null) {
            delay(2000)
            statusBanner = null
        }
    }

    val vlcState = remember {
        runCatching {
            val comp = EmbeddedMediaPlayerComponent()
            comp to null
        }.getOrElse { err ->
            null to (err.message ?: "VLC (libvlc) not found on this PC")
        }
    }
    val mediaComponent = vlcState.first
    val vlcMissingMsg = vlcState.second

    fun refreshTracks() {
        val mp = mediaComponent?.mediaPlayer() ?: return
        runCatching {
            audioTracks = mp.audio().trackDescriptions().orEmpty()
            currentAudioTrack = mp.audio().track()
            subTracks = mp.subpictures().trackDescriptions().orEmpty()
            currentSubTrack = mp.subpictures().track()
        }
    }

    fun applyAspect(mode: AspectMode) {
        aspectMode = mode
        val mp = mediaComponent?.mediaPlayer() ?: return
        runCatching {
            mp.video().setAspectRatio(mode.ratio)
            mp.video().setCropGeometry(mode.crop)
        }
        showStatus("Aspect: ${mode.label}")
    }

    fun cycleAspect() {
        val values = AspectMode.entries
        val next = values[(values.indexOf(aspectMode) + 1) % values.size]
        applyAspect(next)
    }

    fun applySpeed(rate: Float) {
        playbackSpeed = rate
        mediaComponent?.mediaPlayer()?.controls()?.setRate(rate)
        showStatus("Speed: ${if (rate % 1f == 0f) rate.toInt().toString() else rate}x")
    }

    fun togglePlayPause() {
        if (controlsLocked) return
        mediaComponent?.mediaPlayer()?.controls()?.let { if (isPlaying) it.pause() else it.play() }
    }

    fun persistProgress() {
        if (payload.data.isBlank()) return
        WatchHistoryStore.saveProgress(
            id = payload.watchId,
            title = payload.title,
            posterUrl = payload.posterUrl,
            data = payload.data,
            pageUrl = payload.pageUrl,
            mode = payload.mode,
            positionMs = currentPosMs,
            durationMs = durationMs
        )
    }

    fun playStream(index: Int, seekMs: Long = 0L, resetTried: Boolean = false) {
        val st = payload.streams.getOrNull(index) ?: return
        val mp = mediaComponent?.mediaPlayer() ?: return
        playerError = null
        isBuffering = true
        triedIndices = if (resetTried) setOf(index) else (triedIndices + index)

        val opts = buildList {
            if (!st.referer.isNullOrBlank()) add(":http-referrer=${st.referer}")
            val ua = st.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            if (!ua.isNullOrBlank()) add(":http-user-agent=$ua")
            if (seekMs > 1500L) add(":start-time=${seekMs / 1000.0}")
            add(":network-caching=1500")
        }.toTypedArray()

        mp.media().play(st.url, *opts)
    }

    fun nextStream() {
        if (payload.streams.size <= 1) {
            showStatus("No other sources")
            return
        }
        val next = (currentIndex + 1) % payload.streams.size
        currentIndex = next
        playStream(next, currentPosMs, resetTried = true)
        showStatus("Source: ${payload.streams[next].label}")
    }

    fun takeScreenshot() {
        val mp = mediaComponent?.mediaPlayer() ?: return
        runCatching {
            val dir = File(System.getProperty("user.home"), "Pictures/SORATOON").apply { mkdirs() }
            val safe = payload.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
            val file = File(dir, "${safe}_${System.currentTimeMillis()}.png")
            if (mp.snapshots().save(file)) {
                showStatus("Screenshot saved in Pictures/SORATOON")
            } else {
                showStatus("Screenshot failed")
            }
        }.onFailure { showStatus("Screenshot failed") }
    }

    fun openExternalPlayer() {
        val st = currentStream ?: return
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI(st.url))
            }
        }
    }

    fun loadLocalSubtitleFile() {
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                dialogTitle = "Select Subtitle File (.srt / .vtt / .ass)"
                fileFilter = FileNameExtensionFilter("Subtitles", "srt", "vtt", "ass", "ssa", "sub")
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                val ok = mediaComponent?.mediaPlayer()?.subpictures()?.setSubTitleFile(file) == true
                showStatus(if (ok) "Subtitle: ${file.name}" else "Failed to load subtitle")
                refreshTracks()
            }
        }
    }

    fun showVlcPopupMenu(e: MouseEvent) {
        refreshTracks()
        val popup = JPopupMenu()
        popup.add(JMenuItem(if (isPlaying) "Pause" else "Play").apply { addActionListener { togglePlayPause() } })
        popup.add(JMenuItem("Rewind 10s").apply { addActionListener { mediaComponent?.mediaPlayer()?.controls()?.skipTime(-10_000L) } })
        popup.add(JMenuItem("Forward 10s").apply { addActionListener { mediaComponent?.mediaPlayer()?.controls()?.skipTime(10_000L) } })
        popup.addSeparator()

        val audioMenu = JMenu("Audio Track")
        if (audioTracks.isEmpty()) {
            audioMenu.add(JMenuItem("No alternate audio tracks").apply { isEnabled = false })
        } else {
            audioTracks.forEach { td ->
                val prefix = if (td.id() == currentAudioTrack) "✓ " else ""
                audioMenu.add(JMenuItem("$prefix${td.description().ifBlank { "Track ${td.id()}" }}").apply {
                    addActionListener {
                        mediaComponent?.mediaPlayer()?.audio()?.setTrack(td.id())
                        currentAudioTrack = td.id()
                        showStatus("Audio: ${td.description()}")
                    }
                })
            }
        }
        popup.add(audioMenu)

        val subMenu = JMenu("Subtitles")
        subMenu.add(JMenuItem((if (currentSubTrack == -1 && activeExtSubUrl == null) "✓ " else "") + "Disable").apply {
            addActionListener {
                mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(-1)
                currentSubTrack = -1
                activeExtSubUrl = null
                showStatus("Subtitles Off")
            }
        })
        subTracks.filter { it.id() != -1 }.forEach { td ->
            val prefix = if (td.id() == currentSubTrack) "✓ " else ""
            subMenu.add(JMenuItem("$prefix${td.description().ifBlank { "Track ${td.id()}" }}").apply {
                addActionListener {
                    mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(td.id())
                    currentSubTrack = td.id()
                    activeExtSubUrl = null
                    showStatus("Subtitle: ${td.description()}")
                }
            })
        }
        if (payload.subtitles.isNotEmpty()) {
            subMenu.addSeparator()
            payload.subtitles.forEach { sub ->
                val prefix = if (activeExtSubUrl == sub.url) "✓ " else ""
                subMenu.add(JMenuItem("$prefix${sub.lang.ifBlank { "Online Sub" }}").apply {
                    addActionListener {
                        val ok = mediaComponent?.mediaPlayer()?.subpictures()?.setSubTitleUri(sub.url) == true
                        activeExtSubUrl = if (ok) sub.url else null
                        showStatus(if (ok) "Loaded: ${sub.lang}" else "Subtitle failed")
                    }
                })
            }
        }
        subMenu.addSeparator()
        subMenu.add(JMenuItem("Add Subtitle File...").apply { addActionListener { loadLocalSubtitleFile() } })
        popup.add(subMenu)

        val speedMenu = JMenu("Playback Speed")
        SPEED_OPTIONS.forEach { rate ->
            val prefix = if (rate == playbackSpeed) "✓ " else ""
            val lbl = "${if (rate % 1f == 0f) rate.toInt().toString() else rate}x"
            speedMenu.add(JMenuItem("$prefix$lbl").apply { addActionListener { applySpeed(rate) } })
        }
        popup.add(speedMenu)

        val aspectMenu = JMenu("Aspect Ratio")
        AspectMode.entries.forEach { mode ->
            val prefix = if (mode == aspectMode) "✓ " else ""
            aspectMenu.add(JMenuItem("$prefix${mode.label}").apply { addActionListener { applyAspect(mode) } })
        }
        popup.add(aspectMenu)

        val sourceMenu = JMenu("Source / Quality")
        payload.streams.forEachIndexed { idx, st ->
            val prefix = if (idx == currentIndex) "✓ " else ""
            sourceMenu.add(JMenuItem("$prefix${st.label}").apply {
                addActionListener {
                    currentIndex = idx
                    playStream(idx, currentPosMs, resetTried = true)
                }
            })
        }
        popup.add(sourceMenu)

        popup.addSeparator()
        popup.add(JMenuItem("Take Snapshot").apply { addActionListener { takeScreenshot() } })
        popup.add(JMenuItem(if (barsVisible) "Hide Control Bars" else "Show Control Bars").apply {
            addActionListener { barsVisible = !barsVisible }
        })
        popup.add(JMenuItem("Open in Browser / External").apply { addActionListener { openExternalPlayer() } })
        popup.add(JMenuItem("Close Player").apply { addActionListener { persistProgress(); onClose() } })
        popup.show(e.component, e.x, e.y)
    }

    DisposableEffect(mediaComponent) {
        val mp = mediaComponent?.mediaPlayer()
        val surface = mediaComponent?.videoSurfaceComponent()
        val mouseListener = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (e.isPopupTrigger) showVlcPopupMenu(e)
            }
            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) showVlcPopupMenu(e)
            }
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    if (e.clickCount == 2) {
                        barsVisible = !barsVisible
                    } else if (e.clickCount == 1) {
                        togglePlayPause()
                    }
                }
            }
        }
        surface?.addMouseListener(mouseListener)

        val listener = object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                isPlaying = true
                isBuffering = false
                playerError = null
                runCatching {
                    mediaPlayer.audio().setVolume(volume)
                    mediaPlayer.audio().setMute(isMuted)
                    mediaPlayer.controls().setRate(playbackSpeed)
                }
                refreshTracks()
            }

            override fun paused(mediaPlayer: MediaPlayer) {
                isPlaying = false
            }

            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) {
                isBuffering = newCache < 99f
            }

            override fun error(mediaPlayer: MediaPlayer) {
                val next = payload.streams.indices.firstOrNull { it !in triedIndices }
                if (next != null) {
                    currentIndex = next
                    playStream(next, 0L, resetTried = false)
                } else {
                    isBuffering = false
                    isPlaying = false
                    playerError = "Stream playback failed. Try another source or open externally."
                }
            }
        }
        mp?.events()?.addMediaPlayerEventListener(listener)
        onDispose {
            persistProgress()
            surface?.removeMouseListener(mouseListener)
            mp?.events()?.removeMediaPlayerEventListener(listener)
            runCatching { mp?.controls()?.stop() }
            runCatching { mediaComponent?.release() }
        }
    }

    LaunchedEffect(mediaComponent, payload.watchId) {
        val comp = mediaComponent ?: return@LaunchedEffect
        val surface = comp.videoSurfaceComponent()
        var waited = 0
        while (!surface.isDisplayable && waited < 5000) {
            delay(40)
            waited += 40
        }
        if (surface.isDisplayable && currentStream != null) {
            SwingUtilities.invokeLater {
                playStream(currentIndex, payload.startPositionMs, resetTried = true)
            }
        }
    }

    LaunchedEffect(mediaComponent) {
        var tick = 0
        while (true) {
            val mp = mediaComponent?.mediaPlayer()
            if (mp != null) {
                currentPosMs = mp.status().time().coerceAtLeast(0L)
                durationMs = mp.status().length().coerceAtLeast(0L)
                if (tick % 4 == 0 && isPlaying) refreshTracks()
            }
            tick++
            if (tick % 8 == 0) persistProgress()
            delay(400)
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    // IMPORTANT: Top Bar, Side Panel, and Bottom Bar live OUTSIDE the SwingPanel Box
    // so the heavyweight AWT VLC video Canvas can NEVER cover controls or menus!
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val mp = mediaComponent?.mediaPlayer()
                when (ev.key) {
                    Key.Escape -> {
                        if (activePanel != null) activePanel = null
                        else { persistProgress(); onClose() }
                        true
                    }
                    Key.Spacebar -> { togglePlayPause(); true }
                    Key.DirectionLeft -> {
                        if (!controlsLocked) { mp?.controls()?.skipTime(-10_000L); showStatus("⏪ -10s") }
                        true
                    }
                    Key.DirectionRight -> {
                        if (!controlsLocked) { mp?.controls()?.skipTime(10_000L); showStatus("+10s ⏩") }
                        true
                    }
                    Key.DirectionUp -> {
                        volume = (volume + 10).coerceAtMost(150)
                        isMuted = false
                        mp?.audio()?.setMute(false)
                        mp?.audio()?.setVolume(volume)
                        showStatus("Volume: $volume%")
                        true
                    }
                    Key.DirectionDown -> {
                        volume = (volume - 10).coerceAtLeast(0)
                        mp?.audio()?.setVolume(volume)
                        showStatus("Volume: $volume%")
                        true
                    }
                    Key.M -> {
                        isMuted = !isMuted
                        mp?.audio()?.setMute(isMuted)
                        showStatus(if (isMuted) "Muted" else "Unmuted")
                        true
                    }
                    Key.A -> { cycleAspect(); true }
                    Key.H -> { barsVisible = !barsVisible; true }
                    Key.L -> {
                        controlsLocked = !controlsLocked
                        showStatus(if (controlsLocked) "Controls Locked" else "Controls Unlocked")
                        true
                    }
                    Key.LeftBracket -> {
                        val idx = (SPEED_OPTIONS.indexOfFirst { it >= playbackSpeed } - 1).coerceAtLeast(0)
                        applySpeed(SPEED_OPTIONS[idx]); true
                    }
                    Key.RightBracket -> {
                        val idx = (SPEED_OPTIONS.indexOfFirst { it >= playbackSpeed } + 1).coerceAtMost(SPEED_OPTIONS.lastIndex)
                        applySpeed(SPEED_OPTIONS[idx]); true
                    }
                    Key.S -> { refreshTracks(); activePanel = if (activePanel == SidePanelTab.SUBTITLES) null else SidePanelTab.SUBTITLES; true }
                    Key.C -> { refreshTracks(); activePanel = if (activePanel == SidePanelTab.AUDIO) null else SidePanelTab.AUDIO; true }
                    else -> false
                }
            }
    ) {
        // 1. TOP BAR (Pure Compose — ALWAYS VISIBLE above video)
        if (barsVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF101218))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { persistProgress(); onClose() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(payload.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitleLine = statusBanner ?: currentStream?.label.orEmpty()
                    Text(subtitleLine, color = if (statusBanner != null) Color(0xFFF47521) else Color(0xFFA8B0C0), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!controlsLocked) {
                    TextButton(onClick = { cycleAspect() }) {
                        Icon(Icons.Default.AspectRatio, contentDescription = "Aspect", tint = Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(aspectMode.label, color = Color.White, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        refreshTracks()
                        activePanel = if (activePanel == SidePanelTab.AUDIO) null else SidePanelTab.AUDIO
                    }) {
                        Icon(Icons.Default.Audiotrack, contentDescription = "Audio", tint = if (activePanel == SidePanelTab.AUDIO) Color(0xFFF47521) else Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Audio", color = if (activePanel == SidePanelTab.AUDIO) Color(0xFFF47521) else Color.White, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        refreshTracks()
                        activePanel = if (activePanel == SidePanelTab.SUBTITLES) null else SidePanelTab.SUBTITLES
                    }) {
                        Icon(Icons.Default.Subtitles, contentDescription = "Subtitles", tint = if (activePanel == SidePanelTab.SUBTITLES) Color(0xFFF47521) else Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Subtitles", color = if (activePanel == SidePanelTab.SUBTITLES) Color(0xFFF47521) else Color.White, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        activePanel = if (activePanel == SidePanelTab.SPEED) null else SidePanelTab.SPEED
                    }) {
                        val spLabel = "${if (playbackSpeed % 1f == 0f) playbackSpeed.toInt().toString() else playbackSpeed}x"
                        Icon(Icons.Default.Speed, contentDescription = "Speed", tint = if (playbackSpeed != 1f || activePanel == SidePanelTab.SPEED) Color(0xFFF47521) else Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(spLabel, color = if (playbackSpeed != 1f || activePanel == SidePanelTab.SPEED) Color(0xFFF47521) else Color.White, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        activePanel = if (activePanel == SidePanelTab.SOURCE) null else SidePanelTab.SOURCE
                    }) {
                        Icon(Icons.Default.HighQuality, contentDescription = "Source", tint = if (activePanel == SidePanelTab.SOURCE) Color(0xFFF47521) else Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Source (${payload.streams.size})", color = if (activePanel == SidePanelTab.SOURCE) Color(0xFFF47521) else Color.White, fontSize = 12.sp)
                    }
                    IconButton(onClick = { takeScreenshot() }) {
                        Icon(Icons.Default.CameraAlt, contentDescription = "Screenshot", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { openExternalPlayer() }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open External", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = {
                    controlsLocked = !controlsLocked
                    if (controlsLocked) activePanel = null
                    showStatus(if (controlsLocked) "Controls Locked" else "Controls Unlocked")
                }) {
                    Icon(
                        if (controlsLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = "Lock",
                        tint = if (controlsLocked) Color(0xFFF47521) else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. CENTER AREA: Video (left) + Side Panel (right, NEVER overlapped by video!)
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight().background(Color.Black)) {
                if (mediaComponent != null && playerError == null) {
                    SwingPanel(
                        background = Color.Black,
                        modifier = Modifier.fillMaxSize(),
                        factory = {
                            JPanel(BorderLayout()).apply {
                                background = java.awt.Color.BLACK
                                add(mediaComponent, BorderLayout.CENTER)
                            }
                        }
                    )
                } else if (playerError != null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(playerError!!, color = Color(0xFFFF6B6B), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { playStream(currentIndex, currentPosMs, resetTried = true) }) { Text("Retry") }
                            OutlinedButton(onClick = { activePanel = SidePanelTab.SOURCE }) { Text("Switch Source") }
                            OutlinedButton(onClick = { openExternalPlayer() }) { Text("Open External") }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Install VLC Media Player (64-bit) for in-app playback", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(vlcMissingMsg ?: "libvlc not found", color = Color.Gray, fontSize = 13.sp)
                        if (currentStream != null) {
                            Button(
                                onClick = { openExternalPlayer() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))
                            ) { Text("Open Stream Externally") }
                        }
                    }
                }
            }

            // Right Side Panel (Pure Compose — sits BESIDE the video, 100% crisp & clickable!)
            if (activePanel != null && !controlsLocked) {
                Column(
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                        .background(Color(0xFF141822))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(activePanel!!.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { activePanel = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close Panel", tint = Color.LightGray)
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f), modifier = Modifier.padding(bottom = 10.dp))

                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when (activePanel) {
                            SidePanelTab.SOURCE -> {
                                payload.streams.forEachIndexed { idx, st ->
                                    val selected = idx == currentIndex
                                    Surface(
                                        color = if (selected) Color(0xFFE50914).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            currentIndex = idx
                                            playStream(idx, currentPosMs, resetTried = true)
                                            showStatus("Source: ${st.label}")
                                        }
                                    ) {
                                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = selected, onClick = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text(st.label, color = Color.White, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            SidePanelTab.AUDIO -> {
                                if (audioTracks.isEmpty()) {
                                    Text("No alternate audio tracks detected yet. Wait for video to start playing and click Refresh.", color = Color.Gray, fontSize = 12.sp)
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(onClick = { refreshTracks() }) { Text("Refresh Tracks") }
                                } else {
                                    audioTracks.forEach { td ->
                                        val selected = td.id() == currentAudioTrack
                                        Surface(
                                            color = if (selected) Color(0xFFF47521).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                mediaComponent?.mediaPlayer()?.audio()?.setTrack(td.id())
                                                currentAudioTrack = td.id()
                                                showStatus("Audio: ${td.description()}")
                                            }
                                        ) {
                                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                RadioButton(selected = selected, onClick = null)
                                                Spacer(Modifier.width(6.dp))
                                                Text(td.description().ifBlank { "Track ${td.id()}" }, color = Color.White, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            SidePanelTab.SUBTITLES -> {
                                Surface(
                                    color = if (currentSubTrack == -1 && activeExtSubUrl == null) Color(0xFFF47521).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(-1)
                                        currentSubTrack = -1
                                        activeExtSubUrl = null
                                        showStatus("Subtitles Off")
                                    }
                                ) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(selected = currentSubTrack == -1 && activeExtSubUrl == null, onClick = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Off / Disable", color = Color.White, fontSize = 13.sp)
                                    }
                                }
                                subTracks.filter { it.id() != -1 }.forEach { td ->
                                    val selected = td.id() == currentSubTrack
                                    Surface(
                                        color = if (selected) Color(0xFFF47521).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(td.id())
                                            currentSubTrack = td.id()
                                            activeExtSubUrl = null
                                            showStatus("Subtitle: ${td.description()}")
                                        }
                                    ) {
                                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = selected, onClick = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text(td.description().ifBlank { "Track ${td.id()}" }, color = Color.White, fontSize = 13.sp)
                                        }
                                    }
                                }
                                if (payload.subtitles.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("Online Subtitles", color = Color(0xFFF47521), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    payload.subtitles.forEach { sub ->
                                        val selected = activeExtSubUrl == sub.url
                                        Surface(
                                            color = if (selected) Color(0xFFF47521).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                val ok = mediaComponent?.mediaPlayer()?.subpictures()?.setSubTitleUri(sub.url) == true
                                                activeExtSubUrl = if (ok) sub.url else null
                                                showStatus(if (ok) "Loaded: ${sub.lang}" else "Subtitle failed")
                                            }
                                        ) {
                                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                RadioButton(selected = selected, onClick = null)
                                                Spacer(Modifier.width(6.dp))
                                                Text(sub.lang.ifBlank { "Subtitle" }, color = Color.White, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(onClick = { loadLocalSubtitleFile() }, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Load .SRT / .VTT / .ASS", fontSize = 12.sp)
                                }
                            }
                            SidePanelTab.SPEED -> {
                                SPEED_OPTIONS.forEach { rate ->
                                    val selected = rate == playbackSpeed
                                    val label = "${if (rate % 1f == 0f) rate.toInt().toString() else rate}x" + if (rate == 1.0f) " (Normal)" else ""
                                    Surface(
                                        color = if (selected) Color(0xFFF47521).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().clickable { applySpeed(rate) }
                                    ) {
                                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = selected, onClick = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text(label, color = Color.White, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                            null -> Unit
                        }
                    }
                }
            }
        }

        // 3. BOTTOM BAR (Pure Compose — ALWAYS VISIBLE below video)
        if (barsVisible && !controlsLocked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF101218))
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                if (durationMs > 0L) {
                    Slider(
                        value = (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * durationMs).toLong()
                            mediaComponent?.mediaPlayer()?.controls()?.setTime(target)
                            currentPosMs = target
                        },
                        modifier = Modifier.height(22.dp),
                        colors = SliderDefaults.colors(thumbColor = Color(0xFFE50914), activeTrackColor = Color(0xFFE50914))
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(-10_000L); showStatus("⏪ -10s") }) {
                        Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White)
                    }
                    IconButton(onClick = { togglePlayPause() }) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(10_000L); showStatus("+10s ⏩") }) {
                        Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White)
                    }
                    if (payload.streams.size > 1) {
                        IconButton(onClick = { nextStream() }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next Source", tint = Color.White)
                        }
                    }
                    Text("${formatTime(currentPosMs)} / ${formatTime(durationMs)}", color = Color.LightGray, fontSize = 12.sp)
                    if (isBuffering && playerError == null) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(color = Color(0xFFF47521), strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Right-click video for VLC Menu  •  Double-click: Hide bars", color = Color.Gray, fontSize = 11.sp)
                    Spacer(Modifier.width(12.dp))
                    IconButton(onClick = {
                        isMuted = !isMuted
                        mediaComponent?.mediaPlayer()?.audio()?.setMute(isMuted)
                    }) {
                        Icon(
                            when {
                                isMuted || volume == 0 -> Icons.AutoMirrored.Filled.VolumeOff
                                volume < 60 -> Icons.AutoMirrored.Filled.VolumeDown
                                else -> Icons.AutoMirrored.Filled.VolumeUp
                            },
                            contentDescription = "Mute",
                            tint = Color.White
                        )
                    }
                    Slider(
                        value = (if (isMuted) 0 else volume).toFloat(),
                        onValueChange = { v ->
                            volume = v.toInt().coerceIn(0, 150)
                            isMuted = false
                            mediaComponent?.mediaPlayer()?.audio()?.setMute(false)
                            mediaComponent?.mediaPlayer()?.audio()?.setVolume(volume)
                        },
                        valueRange = 0f..150f,
                        modifier = Modifier.width(120.dp),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFFF47521))
                    )
                    Text("${if (isMuted) 0 else volume}%", color = Color.LightGray, fontSize = 11.sp, modifier = Modifier.width(36.dp))
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
