package com.soratoon.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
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
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

private enum class AspectMode(val label: String, val ratio: String?, val crop: String?) {
    DEFAULT("Fit", null, null),
    R_16_9("16:9", "16:9", null),
    R_4_3("4:3", "4:3", null),
    R_21_9("21:9", "21:9", null),
    FILL("Fill", null, "16:9")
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
    var speed2xHold by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(AspectMode.DEFAULT) }
    var controlsLocked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    var showQualityDialog by remember { mutableStateOf(false) }
    var showAudioDialog by remember { mutableStateOf(false) }
    var showSubtitleDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }

    var audioTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var currentAudioTrack by remember { mutableIntStateOf(-1) }
    var subTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var currentSubTrack by remember { mutableIntStateOf(-1) }
    var activeExtSubUrl by remember { mutableStateOf<String?>(null) }

    val currentStream: StreamOption? = payload.streams.getOrNull(currentIndex)

    fun showToast(msg: String) {
        toastMsg = msg
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(1800)
            toastMsg = null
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
        showToast("Aspect: ${mode.label}")
    }

    fun cycleAspect() {
        val values = AspectMode.entries
        val next = values[(values.indexOf(aspectMode) + 1) % values.size]
        applyAspect(next)
    }

    fun applySpeed(rate: Float) {
        playbackSpeed = rate
        mediaComponent?.mediaPlayer()?.controls()?.setRate(rate)
        showToast("Speed: ${if (rate % 1f == 0f) rate.toInt().toString() else rate}x")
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
            showToast("No other sources")
            return
        }
        val next = (currentIndex + 1) % payload.streams.size
        currentIndex = next
        playStream(next, currentPosMs, resetTried = true)
        showToast("Switched to ${payload.streams[next].label}")
    }

    fun takeScreenshot() {
        val mp = mediaComponent?.mediaPlayer() ?: return
        runCatching {
            val dir = File(System.getProperty("user.home"), "Pictures/SORATOON").apply { mkdirs() }
            val safe = payload.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
            val file = File(dir, "${safe}_${System.currentTimeMillis()}.png")
            if (mp.snapshots().save(file)) {
                showToast("Screenshot saved: Pictures/SORATOON")
            } else {
                showToast("Screenshot failed")
            }
        }.onFailure { showToast("Screenshot failed") }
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
                showToast(if (ok) "Loaded subtitle: ${file.name}" else "Failed to load subtitle")
                refreshTracks()
            }
        }
    }

    DisposableEffect(mediaComponent) {
        val mp = mediaComponent?.mediaPlayer()
        val listener = object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                isPlaying = true
                isBuffering = false
                playerError = null
                runCatching {
                    mediaPlayer.audio().setVolume(volume)
                    mediaPlayer.audio().setMute(isMuted)
                    mediaPlayer.controls().setRate(if (speed2xHold) 2.0f else playbackSpeed)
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
                if (tick % 5 == 0 && isPlaying) refreshTracks()
            }
            tick++
            if (tick % 8 == 0) persistProgress()
            delay(400)
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val mp = mediaComponent?.mediaPlayer()
                when (ev.key) {
                    Key.Escape -> { persistProgress(); onClose(); true }
                    Key.Spacebar -> {
                        if (!controlsLocked) mp?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                        true
                    }
                    Key.DirectionLeft -> {
                        if (!controlsLocked) {
                            mp?.controls()?.skipTime(-10_000L)
                            showToast("⏪ -10s")
                        }
                        true
                    }
                    Key.DirectionRight -> {
                        if (!controlsLocked) {
                            mp?.controls()?.skipTime(10_000L)
                            showToast("+10s ⏩")
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        volume = (volume + 10).coerceAtMost(150)
                        isMuted = false
                        mp?.audio()?.setMute(false)
                        mp?.audio()?.setVolume(volume)
                        showToast("Volume: $volume%")
                        true
                    }
                    Key.DirectionDown -> {
                        volume = (volume - 10).coerceAtLeast(0)
                        mp?.audio()?.setVolume(volume)
                        showToast("Volume: $volume%")
                        true
                    }
                    Key.M -> {
                        isMuted = !isMuted
                        mp?.audio()?.setMute(isMuted)
                        showToast(if (isMuted) "Muted" else "Unmuted")
                        true
                    }
                    Key.A -> { cycleAspect(); true }
                    Key.L -> {
                        controlsLocked = !controlsLocked
                        showToast(if (controlsLocked) "Controls Locked" else "Controls Unlocked")
                        true
                    }
                    Key.LeftBracket -> {
                        val idx = (SPEED_OPTIONS.indexOfFirst { it >= playbackSpeed } - 1).coerceAtLeast(0)
                        applySpeed(SPEED_OPTIONS[idx])
                        true
                    }
                    Key.RightBracket -> {
                        val idx = (SPEED_OPTIONS.indexOfFirst { it >= playbackSpeed } + 1).coerceAtMost(SPEED_OPTIONS.lastIndex)
                        applySpeed(SPEED_OPTIONS[idx])
                        true
                    }
                    Key.S -> { refreshTracks(); showSubtitleDialog = true; true }
                    Key.C -> { refreshTracks(); showAudioDialog = true; true }
                    else -> false
                }
            }
            .pointerInput(controlsLocked) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = {
                        if (!controlsLocked) {
                            mediaComponent?.mediaPlayer()?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                        }
                    },
                    onLongPress = {
                        if (!controlsLocked) {
                            speed2xHold = true
                            mediaComponent?.mediaPlayer()?.controls()?.setRate(2.0f)
                        }
                    },
                    onPress = {
                        try { tryAwaitRelease() } finally {
                            if (speed2xHold) {
                                speed2xHold = false
                                mediaComponent?.mediaPlayer()?.controls()?.setRate(playbackSpeed)
                            }
                        }
                    }
                )
            }
    ) {
        if (mediaComponent != null) {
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

        // Top Bar (hidden when locked)
        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { persistProgress(); onClose() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(payload.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    currentStream?.let { Text(it.label, color = Color.LightGray, fontSize = 12.sp, maxLines = 1) }
                }
                TextButton(onClick = { cycleAspect() }) {
                    Icon(Icons.Default.AspectRatio, contentDescription = "Aspect", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(aspectMode.label, color = Color.White, fontSize = 12.sp)
                }
                TextButton(onClick = { refreshTracks(); showAudioDialog = true }) {
                    Icon(Icons.Default.Audiotrack, contentDescription = "Audio", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Audio", color = Color.White, fontSize = 12.sp)
                }
                TextButton(onClick = { refreshTracks(); showSubtitleDialog = true }) {
                    Icon(Icons.Default.Subtitles, contentDescription = "Subtitles", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Subtitles", color = Color.White, fontSize = 12.sp)
                }
                TextButton(onClick = { showSpeedDialog = true }) {
                    Icon(Icons.Default.Speed, contentDescription = "Speed", tint = if (playbackSpeed != 1f) Color(0xFFF47521) else Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${if (playbackSpeed % 1f == 0f) playbackSpeed.toInt().toString() else playbackSpeed}x", color = if (playbackSpeed != 1f) Color(0xFFF47521) else Color.White, fontSize = 12.sp)
                }
                TextButton(onClick = { showQualityDialog = true }) {
                    Icon(Icons.Default.HighQuality, contentDescription = "Source", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Source (${payload.streams.size})", color = Color.White, fontSize = 12.sp)
                }
                IconButton(onClick = { takeScreenshot() }) {
                    Icon(Icons.Default.CameraAlt, contentDescription = "Screenshot", tint = Color.White, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { openExternalPlayer() }) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Open External", tint = Color.White, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { controlsLocked = true; showToast("Controls Locked") }) {
                    Icon(Icons.Default.LockOpen, contentDescription = "Lock", tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }
        }

        // Unlock Pill when locked
        if (controlsLocked) {
            Surface(
                color = Color.Black.copy(alpha = 0.7f),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(18.dp)
                    .clickable { controlsLocked = false; showToast("Controls Unlocked") }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "Unlock", tint = Color(0xFFF47521), modifier = Modifier.size(18.dp))
                    Text("Unlock", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // 2x Hold Badge
        if (speed2xHold) {
            Surface(
                color = Color(0xFFE50914),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
            ) {
                Text("2x Speed ▸▸", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }

        // Toast Feedback Pill
        AnimatedVisibility(
            visible = toastMsg != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 104.dp)
        ) {
            Surface(color = Color.Black.copy(alpha = 0.78f), shape = RoundedCornerShape(16.dp)) {
                Text(toastMsg.orEmpty(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }

        if (isBuffering && playerError == null && mediaComponent != null) {
            CircularProgressIndicator(color = Color(0xFFE50914), modifier = Modifier.align(Alignment.Center))
        }

        if (playerError != null) {
            Surface(
                color = Color(0xFF141824).copy(alpha = 0.94f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.align(Alignment.Center).padding(24.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(playerError!!, color = Color(0xFFFF6B6B))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { playStream(currentIndex, currentPosMs, resetTried = true) }) { Text("Retry") }
                        OutlinedButton(onClick = { showQualityDialog = true }) { Text("Switch Source") }
                        OutlinedButton(onClick = { openExternalPlayer() }) { Text("Open External") }
                    }
                }
            }
        }

        // Bottom Controls Bar (VLC style)
        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                if (durationMs > 0L) {
                    Slider(
                        value = (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * durationMs).toLong()
                            mediaComponent?.mediaPlayer()?.controls()?.setTime(target)
                            currentPosMs = target
                        },
                        colors = SliderDefaults.colors(thumbColor = Color(0xFFE50914), activeTrackColor = Color(0xFFE50914))
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(-10_000L); showToast("⏪ -10s") }) {
                        Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White)
                    }
                    IconButton(onClick = {
                        mediaComponent?.mediaPlayer()?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                    }) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(10_000L); showToast("+10s ⏩") }) {
                        Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White)
                    }
                    if (payload.streams.size > 1) {
                        IconButton(onClick = { nextStream() }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next Stream", tint = Color.White)
                        }
                    }
                    Text("${formatTime(currentPosMs)} / ${formatTime(durationMs)}", color = Color.LightGray, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))

                    // VLC Volume Slider (0% - 150% Boost)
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

    // Quality / Source Picker
    if (showQualityDialog) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("Choose Stream / Quality") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    payload.streams.forEachIndexed { idx, st ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    currentIndex = idx
                                    showQualityDialog = false
                                    playStream(idx, currentPosMs, resetTried = true)
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = idx == currentIndex, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(st.label, maxLines = 2)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showQualityDialog = false }) { Text("Close") } }
        )
    }

    // Audio Track Picker
    if (showAudioDialog) {
        AlertDialog(
            onDismissRequest = { showAudioDialog = false },
            title = { Text("Audio Track") },
            text = {
                Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (audioTracks.isEmpty()) {
                        Text("No alternate audio tracks detected yet. Try again once video starts playing.", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        audioTracks.forEach { td ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        mediaComponent?.mediaPlayer()?.audio()?.setTrack(td.id())
                                        currentAudioTrack = td.id()
                                        showToast("Audio: ${td.description()}")
                                        showAudioDialog = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = td.id() == currentAudioTrack, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(td.description().ifBlank { "Track ${td.id()}" })
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAudioDialog = false }) { Text("Close") } }
        )
    }

    // Subtitle Picker (Embedded + Stream URLs + Local File)
    if (showSubtitleDialog) {
        AlertDialog(
            onDismissRequest = { showSubtitleDialog = false },
            title = { Text("Subtitles") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(-1)
                                currentSubTrack = -1
                                activeExtSubUrl = null
                                showToast("Subtitles Off")
                                showSubtitleDialog = false
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = currentSubTrack == -1 && activeExtSubUrl == null, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Off / Disable")
                    }
                    subTracks.filter { it.id() != -1 }.forEach { td ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    mediaComponent?.mediaPlayer()?.subpictures()?.setTrack(td.id())
                                    currentSubTrack = td.id()
                                    activeExtSubUrl = null
                                    showToast("Subtitle: ${td.description()}")
                                    showSubtitleDialog = false
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = td.id() == currentSubTrack, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(td.description().ifBlank { "Track ${td.id()}" })
                        }
                    }
                    if (payload.subtitles.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        Text("Online Subtitles", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        payload.subtitles.forEach { sub ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val ok = mediaComponent?.mediaPlayer()?.subpictures()?.setSubTitleUri(sub.url) == true
                                        activeExtSubUrl = if (ok) sub.url else null
                                        showToast(if (ok) "Loaded: ${sub.lang}" else "Subtitle load failed")
                                        showSubtitleDialog = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = activeExtSubUrl == sub.url, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(sub.lang.ifBlank { "Subtitle" })
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    TextButton(onClick = { showSubtitleDialog = false; loadLocalSubtitleFile() }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Load Subtitle File (.srt / .vtt / .ass)")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSubtitleDialog = false }) { Text("Close") } }
        )
    }

    // Speed Picker
    if (showSpeedDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("Playback Speed") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SPEED_OPTIONS.forEach { rate ->
                        val label = "${if (rate % 1f == 0f) rate.toInt().toString() else rate}x" + if (rate == 1.0f) " (Normal)" else ""
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    applySpeed(rate)
                                    showSpeedDialog = false
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = rate == playbackSpeed, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSpeedDialog = false }) { Text("Close") } }
        )
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
