package com.soratoon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.awt.BorderLayout
import java.awt.Desktop
import java.net.URI
import javax.swing.JPanel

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
    var speed2x by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(100) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var showQualityDialog by remember { mutableStateOf(false) }

    val currentStream: StreamOption? = payload.streams.getOrNull(currentIndex)

    // Attempt to initialize VLCJ EmbeddedMediaPlayerComponent; falls back gracefully if libvlc isn't installed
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
        }.toTypedArray()

        mp.media().play(st.url, *opts)
    }

    DisposableEffect(mediaComponent) {
        val mp = mediaComponent?.mediaPlayer()
        val listener = object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                isPlaying = true
                isBuffering = false
                playerError = null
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
            javax.swing.SwingUtilities.invokeLater {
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
                        mp?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                        true
                    }
                    Key.DirectionLeft -> {
                        mp?.controls()?.skipTime(-10_000L)
                        true
                    }
                    Key.DirectionRight -> {
                        mp?.controls()?.skipTime(10_000L)
                        true
                    }
                    Key.DirectionUp -> {
                        volume = (volume + 10).coerceAtMost(150)
                        mp?.audio()?.setVolume(volume)
                        true
                    }
                    Key.DirectionDown -> {
                        volume = (volume - 10).coerceAtLeast(0)
                        mp?.audio()?.setVolume(volume)
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        mediaComponent?.mediaPlayer()?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                    },
                    onLongPress = {
                        speed2x = true
                        mediaComponent?.mediaPlayer()?.controls()?.setRate(2.0f)
                    },
                    onPress = {
                        try { tryAwaitRelease() } finally {
                            if (speed2x) {
                                speed2x = false
                                mediaComponent?.mediaPlayer()?.controls()?.setRate(1.0f)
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
            // Fallback UI when VLC isn't installed on Windows PC
            Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Install VLC Media Player (64-bit) for in-app playback", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(vlcMissingMsg ?: "libvlc not found", color = Color.Gray, fontSize = 13.sp)
                if (currentStream != null) {
                    Button(
                        onClick = {
                            runCatching {
                                if (Desktop.isDesktopSupported()) {
                                    Desktop.getDesktop().browse(URI(currentStream.url))
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))
                    ) { Text("Open Stream Externally") }
                }
            }
        }

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { persistProgress(); onClose() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(payload.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                currentStream?.let { Text(it.label, color = Color.LightGray, fontSize = 12.sp, maxLines = 1) }
            }
            if (speed2x) {
                Surface(color = Color(0xFFE50914), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(end = 10.dp)) {
                    Text("2x Speed ▸▸", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
            TextButton(onClick = {
                speed2x = !speed2x
                mediaComponent?.mediaPlayer()?.controls()?.setRate(if (speed2x) 2.0f else 1.0f)
            }) {
                Text(if (speed2x) "2x ON" else "1x", color = if (speed2x) Color(0xFFF47521) else Color.White, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = { showQualityDialog = true }) {
                Icon(Icons.Default.HighQuality, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Source (${payload.streams.size})", color = Color.White)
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
                    }
                }
            }
        }

        // Bottom Controls Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.65f))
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(-10_000L) }) {
                    Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White)
                }
                IconButton(onClick = {
                    mediaComponent?.mediaPlayer()?.controls()?.let { if (isPlaying) it.pause() else it.play() }
                }) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = { mediaComponent?.mediaPlayer()?.controls()?.skipTime(10_000L) }) {
                    Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White)
                }
                Text("${formatTime(currentPosMs)} / ${formatTime(durationMs)}", color = Color.LightGray, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text("Space: Play/Pause  •  ←/→: ±10s  •  Hold: 2x", color = Color.Gray, fontSize = 11.sp)
            }
        }
    }

    if (showQualityDialog) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("Choose Stream / Quality") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            Text(st.label, maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) { Text("Close") }
            }
        )
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}
