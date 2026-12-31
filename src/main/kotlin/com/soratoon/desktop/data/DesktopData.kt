package com.soratoon.desktop.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

object CloudflareDns : Dns {
    private val bootstrapClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val doh by lazy {
        DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url("https://1.1.1.1/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("1.0.0.1")
            )
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        return runCatching { doh.lookup(hostname) }
            .getOrElse { Dns.SYSTEM.lookup(hostname) }
    }
}

val AppDataDir: File by lazy {
    File(System.getProperty("user.home"), ".soratoon-desktop").apply { mkdirs() }
}

val DefaultDownloadsDir: File by lazy {
    File(System.getProperty("user.home"), "Videos/SORATOON").apply { mkdirs() }
}

@Serializable
data class StreamOption(
    val url: String,
    val label: String,
    val quality: Int = 720,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val drmKid: String? = null,
    val drmKey: String? = null,
    val drmLicenseUrl: String? = null,
    val isDash: Boolean = false
)

@Serializable
data class SubtitleOption(
    val url: String,
    val lang: String
)

@Serializable
data class SoratoonRemoteConfig(
    val latestVersionCode: Int = 8,
    val latestVersionName: String = "1.0.10",
    val apkUrl: String = "",
    val windowsUrl: String = "",
    val changelog: String = "",
    val forceUpdate: Boolean = false,
    val maintenanceMode: Boolean = false,
    val announcement: String = "",
    val everythingRepoUrl: String = "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json",
    val everythingPluginUrl: String = "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/builds/CastleTvProvider.cs3",
    val everythingPluginVersion: Int = 48,
    val animeRepoUrl: String = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/repo.json",
    val animePluginUrl: String = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/Toonstream.cs3",
    val animePluginVersion: Int = 16,
    val liveM3uUrl: String = "https://premiumplugx.live/stb/playlist.php"
)

object RemoteConfigManager {
    private const val DEFAULT_RENTRY_URL = "https://rentry.co/o5uzn2br"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val http = OkHttpClient.Builder()
        .dns(CloudflareDns)
        .followRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _config = MutableStateFlow(SoratoonRemoteConfig())
    val config: StateFlow<SoratoonRemoteConfig> = _config.asStateFlow()

    suspend fun fetchRemoteConfig(): SoratoonRemoteConfig = withContext(Dispatchers.IO) {
        val rawUrl = if (DEFAULT_RENTRY_URL.contains("rentry.co", ignoreCase = true) && !DEFAULT_RENTRY_URL.endsWith("/raw")) {
            "${DEFAULT_RENTRY_URL.trimEnd('/')}/raw"
        } else {
            DEFAULT_RENTRY_URL
        }
        runCatching {
            val req = Request.Builder().url(rawUrl).header("User-Agent", USER_AGENT).build()
            val text = http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (text.isNotBlank()) {
                val parsed = json.decodeFromString<SoratoonRemoteConfig>(text.trim())
                _config.value = parsed
                parsed
            } else {
                _config.value
            }
        }.getOrDefault(_config.value)
    }
}

object AppSettings {
    private val _defaultQuality = MutableStateFlow("1080")
    val defaultQuality: StateFlow<String> = _defaultQuality.asStateFlow()

    private val _directPlay = MutableStateFlow(false)
    val directPlay: StateFlow<Boolean> = _directPlay.asStateFlow()

    fun setDefaultQuality(q: String) { _defaultQuality.value = q }
    fun setDirectPlay(v: Boolean) { _directPlay.value = v }
}

@Serializable
data class ContinueWatchingItem(
    val id: String,
    val title: String,
    val posterUrl: String? = null,
    val data: String,
    val pageUrl: String = "",
    val mode: String = "EVERYTHING",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0.1f
}

@Serializable
data class MyListItem(
    val url: String,
    val name: String,
    val posterUrl: String? = null,
    val mode: String = "EVERYTHING"
)

object WatchHistoryStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val cwFile = File(AppDataDir, "continue_watching.json")
    private val listFile = File(AppDataDir, "my_list.json")

    private val _continueWatching = MutableStateFlow<List<ContinueWatchingItem>>(emptyList())
    val continueWatching: StateFlow<List<ContinueWatchingItem>> = _continueWatching.asStateFlow()

    private val _myList = MutableStateFlow<List<MyListItem>>(emptyList())
    val myList: StateFlow<List<MyListItem>> = _myList.asStateFlow()

    init {
        runCatching {
            if (cwFile.exists()) {
                _continueWatching.value = json.decodeFromString(cwFile.readText())
            }
        }
        runCatching {
            if (listFile.exists()) {
                _myList.value = json.decodeFromString(listFile.readText())
            }
        }
    }

    fun saveProgress(
        id: String,
        title: String,
        posterUrl: String?,
        data: String,
        pageUrl: String,
        mode: String,
        positionMs: Long,
        durationMs: Long
    ) {
        val item = ContinueWatchingItem(
            id = id,
            title = title,
            posterUrl = posterUrl,
            data = data,
            pageUrl = pageUrl,
            mode = mode,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = System.currentTimeMillis()
        )
        _continueWatching.update { curr ->
            (listOf(item) + curr.filterNot { it.id == id }).take(40)
        }
        runCatching { cwFile.writeText(json.encodeToString(_continueWatching.value)) }
    }

    fun removeContinue(id: String) {
        _continueWatching.update { it.filterNot { item -> item.id == id } }
        runCatching { cwFile.writeText(json.encodeToString(_continueWatching.value)) }
    }

    fun getSavedPosition(id: String): Long =
        _continueWatching.value.firstOrNull { it.id == id }?.positionMs ?: 0L

    fun toggleMyList(item: MyListItem) {
        _myList.update { curr ->
            if (curr.any { it.url == item.url }) curr.filterNot { it.url == item.url }
            else listOf(item) + curr
        }
        runCatching { listFile.writeText(json.encodeToString(_myList.value)) }
    }
}

enum class DownloadStatus { QUEUED, DOWNLOADING, COMPLETED, FAILED, CANCELED }

@Serializable
data class DownloadItem(
    val id: String,
    val title: String,
    val quality: Int,
    val qualityLabel: String,
    val filePath: String,
    val posterUrl: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

object DesktopDownloadManager {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val dbFile = File(AppDataDir, "downloads.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val okHttp = OkHttpClient.Builder()
        .dns(CloudflareDns)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    init {
        runCatching {
            if (dbFile.exists()) {
                val loaded = json.decodeFromString<List<DownloadItem>>(dbFile.readText())
                _downloads.value = loaded.map {
                    if (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED) {
                        it.copy(status = DownloadStatus.FAILED, error = "Interrupted", speedBytesPerSec = 0L)
                    } else it
                }
            }
        }
    }

    private fun persist() {
        runCatching { dbFile.writeText(json.encodeToString(_downloads.value)) }
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _downloads.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun buildRequest(url: String, stream: StreamOption, rangeHeader: String? = null): Request {
        val builder = Request.Builder().url(url).header("User-Agent", USER_AGENT)
        var hasOrigin = false
        if (!stream.referer.isNullOrBlank()) builder.header("Referer", stream.referer)
        stream.headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && v.isNotBlank()) {
                if (k.equals("Origin", ignoreCase = true)) hasOrigin = true
                builder.header(k, v)
            }
        }
        if (!hasOrigin && !stream.referer.isNullOrBlank()) {
            runCatching {
                val u = URI(stream.referer)
                if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                    builder.header("Origin", "${u.scheme}://${u.host}")
                }
            }
        }
        if (rangeHeader != null) builder.header("Range", rangeHeader)
        return builder.build()
    }

    private fun isHlsUrl(url: String): Boolean = url.lowercase().contains(".m3u8") || url.lowercase().contains("m3u8")
    private fun isMpdUrl(url: String): Boolean = url.substringBefore('?').endsWith(".mpd", ignoreCase = true)

    private fun resolveMpdBaseUrl(stream: StreamOption): String? {
        if (!isMpdUrl(stream.url)) return null
        return runCatching {
            val xml = okHttp.newCall(buildRequest(stream.url, stream)).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return null
            if (xml.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true)) return null
            val candidate = Regex("""<BaseURL[^>]*>([^<]+)</BaseURL>""", RegexOption.IGNORE_CASE)
                .findAll(xml)
                .map { it.groupValues[1].trim() }
                .firstOrNull { it.isNotBlank() && !it.endsWith(".mpd", ignoreCase = true) }
                ?: return null
            URI(stream.url).resolve(candidate).toString()
        }.getOrNull()
    }

    fun probeFileSizeBytes(stream: StreamOption): Long {
        if (isHlsUrl(stream.url)) return -1L
        val targetUrl = if (isMpdUrl(stream.url)) resolveMpdBaseUrl(stream) ?: return -1L else stream.url
        val client = okHttp.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()
        val headSize = runCatching {
            client.newCall(buildRequest(targetUrl, stream).newBuilder().head().build()).execute().use { resp ->
                if (resp.isSuccessful) resp.header("Content-Length")?.toLongOrNull() ?: -1L else -1L
            }
        }.getOrDefault(-1L)
        if (headSize > 0L) return headSize
        return runCatching {
            client.newCall(buildRequest(targetUrl, stream, "bytes=0-0")).execute().use { resp ->
                if (!resp.isSuccessful) return@use -1L
                val cr = resp.header("Content-Range")
                cr?.substringAfter('/', "")?.trim()?.toLongOrNull()
                    ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
            }
        }.getOrDefault(-1L)
    }

    fun enqueueDownload(title: String, stream: StreamOption, posterUrl: String? = null): String {
        val safeTitle = title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "SORATOON_Video" }
        val ext = if (isHlsUrl(stream.url)) "ts" else "mp4"
        val outFile = File(DefaultDownloadsDir, "${safeTitle}_${stream.quality}p_${System.currentTimeMillis() % 10000}.$ext")
        val id = "${System.currentTimeMillis()}_${safeTitle.hashCode()}"
        val item = DownloadItem(
            id = id,
            title = title,
            quality = stream.quality,
            qualityLabel = "${stream.quality}p",
            filePath = outFile.absolutePath,
            posterUrl = posterUrl,
            status = DownloadStatus.QUEUED
        )
        _downloads.update { listOf(item) + it }
        persist()

        val job = scope.launch {
            try {
                updateItem(id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
                val effective = if (isMpdUrl(stream.url)) {
                    val resolved = resolveMpdBaseUrl(stream) ?: error("Protected/segmented DASH cannot be downloaded")
                    stream.copy(url = resolved, isDash = false)
                } else stream

                val size = if (isHlsUrl(effective.url)) {
                    downloadHls(id, effective, outFile)
                } else {
                    downloadDirect(id, effective, outFile)
                }
                updateItem(id) {
                    it.copy(status = DownloadStatus.COMPLETED, totalBytes = size, downloadedBytes = size, speedBytesPerSec = 0L)
                }
                persist()
            } catch (e: CancellationException) {
                updateItem(id) { it.copy(status = DownloadStatus.CANCELED, speedBytesPerSec = 0L) }
                persist()
            } catch (t: Throwable) {
                updateItem(id) { it.copy(status = DownloadStatus.FAILED, error = t.message ?: "Download failed", speedBytesPerSec = 0L) }
                persist()
            } finally {
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
        return id
    }

    private val turboHttp: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 24
        }
        okHttp.newBuilder()
            .dispatcher(dispatcher)
            .connectionPool(okhttp3.ConnectionPool(32, 2, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun downloadDirect(id: String, stream: StreamOption, outFile: File): Long = coroutineScope {
        val totalSize = probeFileSizeBytes(stream)
        val supportsRange = totalSize > 2L * 1024L * 1024L
        if (supportsRange) {
            updateItem(id) { it.copy(totalBytes = totalSize) }
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.setLength(totalSize)
                val channel = raf.channel
                val threads = 8
                val part = totalSize / threads
                val downloaded = AtomicLong(0L)
                val reporter = launch {
                    var last = 0L
                    var lastT = System.currentTimeMillis()
                    while (isActive) {
                        delay(500)
                        val now = System.currentTimeMillis()
                        val dt = (now - lastT).coerceAtLeast(1L)
                        val cur = downloaded.get()
                        val spd = (((cur - last) * 1000L) / dt).coerceAtLeast(0L)
                        last = cur
                        lastT = now
                        updateItem(id) { it.copy(downloadedBytes = cur, speedBytesPerSec = spd) }
                    }
                }
                (0 until threads).map { idx ->
                    val start = idx * part
                    val end = if (idx == threads - 1) totalSize - 1 else (start + part - 1)
                    async(Dispatchers.IO) {
                        downloadRange(stream, channel, start, end, downloaded)
                    }
                }.awaitAll()
                reporter.cancel()
            }
            totalSize
        } else {
            val req = buildRequest(stream.url, stream)
            var total = 0L
            turboHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val len = resp.body.contentLength()
                if (len > 0) updateItem(id) { it.copy(totalBytes = len) }
                val body = resp.body.byteStream()
                java.io.BufferedOutputStream(FileOutputStream(outFile), 256 * 1024).use { bos ->
                    val buf = ByteArray(256 * 1024)
                    var lastT = System.currentTimeMillis()
                    var lastB = 0L
                    while (true) {
                        val r = body.read(buf)
                        if (r == -1) break
                        bos.write(buf, 0, r)
                        total += r
                        val now = System.currentTimeMillis()
                        if (now - lastT >= 500) {
                            val spd = ((total - lastB) * 1000L / (now - lastT).coerceAtLeast(1L))
                            lastT = now; lastB = total
                            updateItem(id) { it.copy(downloadedBytes = total, speedBytesPerSec = spd) }
                        }
                    }
                    bos.flush()
                }
            }
            total
        }
    }

    private fun downloadRange(stream: StreamOption, channel: FileChannel, start: Long, end: Long, counter: AtomicLong) {
        var pos = start
        var attempts = 0
        while (pos <= end) {
            try {
                val req = buildRequest(stream.url, stream, "bytes=$pos-$end")
                turboHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bs = resp.body.byteStream()
                    val buf = ByteArray(256 * 1024)
                    while (pos <= end) {
                        val r = bs.read(buf)
                        if (r == -1) break
                        val bb = ByteBuffer.wrap(buf, 0, r)
                        var written = 0
                        synchronized(channel) {
                            while (bb.hasRemaining()) {
                                written += channel.write(bb, pos + written)
                            }
                        }
                        pos += r
                        counter.addAndGet(r.toLong())
                    }
                }
            } catch (t: Throwable) {
                attempts++
                if (attempts > 5) throw t
                Thread.sleep(500L * attempts)
            }
        }
    }

    private suspend fun downloadHls(id: String, stream: StreamOption, outFile: File): Long = coroutineScope {
        val m3u8Text = turboHttp.newCall(buildRequest(stream.url, stream)).execute().use { resp ->
            if (!resp.isSuccessful) error("HLS HTTP ${resp.code}")
            resp.body.string()
        }
        val baseUri = URI(stream.url)
        val lines = m3u8Text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val subUrl = if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            // Pick highest bandwidth variant playlist when master playlist is given
            var bestBw = -1L
            var bestUri: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(lines[i])?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val next = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
                    if (next != null && bw >= bestBw) {
                        bestBw = bw
                        bestUri = next
                    }
                }
            }
            val chosen = bestUri ?: lines.firstOrNull { !it.startsWith("#") }
            if (chosen != null) baseUri.resolve(chosen).toString() else stream.url
        } else stream.url

        val mediaText = if (subUrl != stream.url) {
            turboHttp.newCall(buildRequest(subUrl, stream)).execute().use { it.body.string() }
        } else m3u8Text

        val segBase = URI(subUrl)
        val segs = mediaText.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }
            .map { segBase.resolve(it).toString() }
        if (segs.isEmpty()) error("No HLS segments found")

        val tempDir = File(outFile.parentFile, ".hls_${id.take(12)}").apply { mkdirs() }
        val totalBytes = AtomicLong(0L)
        val doneCount = AtomicLong(0L)
        val sem = kotlinx.coroutines.sync.Semaphore(16)

        val reporter = launch {
            var lastBytes = 0L
            var lastT = System.currentTimeMillis()
            while (isActive) {
                delay(500)
                val now = System.currentTimeMillis()
                val dt = (now - lastT).coerceAtLeast(1L)
                val cur = totalBytes.get()
                val done = doneCount.get()
                val spd = (((cur - lastBytes) * 1000L) / dt).coerceAtLeast(0L)
                val est = if (done > 0L) (cur * segs.size) / done else cur
                lastBytes = cur
                lastT = now
                updateItem(id) { it.copy(downloadedBytes = cur, totalBytes = est, speedBytesPerSec = spd) }
            }
        }

        try {
            val segFiles = segs.mapIndexed { idx, segUrl ->
                async(Dispatchers.IO) {
                    sem.acquire()
                    try {
                        val f = File(tempDir, "%05d.seg".format(idx))
                        var attempts = 0
                        while (true) {
                            try {
                                val bytes = turboHttp.newCall(buildRequest(segUrl, stream)).execute().use { resp ->
                                    if (!resp.isSuccessful) error("SEG HTTP ${resp.code}")
                                    resp.body.bytes()
                                }
                                f.writeBytes(bytes)
                                totalBytes.addAndGet(bytes.size.toLong())
                                doneCount.incrementAndGet()
                                break
                            } catch (t: Throwable) {
                                attempts++
                                if (attempts > 4) throw t
                                delay(400L * attempts)
                            }
                        }
                        f
                    } finally {
                        sem.release()
                    }
                }
            }.awaitAll()

            reporter.cancel()

            // Merge segments in order with large buffered stream
            var merged = 0L
            java.io.BufferedOutputStream(FileOutputStream(outFile), 256 * 1024).use { bos ->
                val buf = ByteArray(256 * 1024)
                for (f in segFiles) {
                    f.inputStream().use { fis ->
                        while (true) {
                            val r = fis.read(buf)
                            if (r == -1) break
                            bos.write(buf, 0, r)
                            merged += r
                        }
                    }
                }
                bos.flush()
            }
            merged
        } finally {
            reporter.cancel()
            runCatching { tempDir.deleteRecursively() }
        }
    }

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        updateItem(id) { it.copy(status = DownloadStatus.CANCELED, speedBytesPerSec = 0L) }
        persist()
    }

    fun deleteDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        _downloads.value.firstOrNull { it.id == id }?.let { runCatching { File(it.filePath).delete() } }
        _downloads.update { it.filterNot { item -> item.id == id } }
        persist()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format("%.2f GB", gb)
            mb >= 1.0 -> String.format("%.1f MB", mb)
            else -> String.format("%.0f KB", kb)
        }
    }

    fun formatSpeed(bps: Long): String = if (bps <= 0) "" else "${formatBytes(bps)}/s"
}

data class M3uChannel(
    val name: String,
    val group: String,
    val logoUrl: String? = null,
    val streams: List<StreamOption>
)

data class M3uPlaylistResult(
    val categories: List<String>,
    val channelsByCategory: Map<String, List<M3uChannel>>,
    val allChannels: List<M3uChannel>
)

object M3uPlaylistLoader {
    private val http = OkHttpClient.Builder()
        .dns(CloudflareDns)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun loadPlaylist(url: String): Result<M3uPlaylistResult> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url.trim())
                .header("User-Agent", "TiviMate/4.7.0")
                .build()
            val body = http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} loading live channels")
                resp.body?.string().orEmpty()
            }
            parse(body)
        }
    }

    private fun extractAttr(line: String, attr: String): String? =
        Regex("""$attr="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)

    fun parse(content: String): M3uPlaylistResult {
        val grouped = LinkedHashMap<String, MutableList<M3uChannel>>()
        var pendingName = ""
        var pendingGroup = "General"
        var pendingLogo: String? = null
        var pendingUserAgent: String? = null
        var pendingReferer: String? = null
        var pendingHeaders = mutableMapOf<String, String>()
        var pendingDrmKey: String? = null

        fun reset() {
            pendingName = ""
            pendingGroup = "General"
            pendingLogo = null
            pendingUserAgent = null
            pendingReferer = null
            pendingHeaders = mutableMapOf()
            pendingDrmKey = null
        }

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#KODIPROP:", true) -> {
                    val prop = line.substringAfter(":")
                    val key = prop.substringBefore("=").trim()
                    val value = prop.substringAfter("=", "").trim()
                    when {
                        key.equals("inputstream.adaptive.license_key", true) -> pendingDrmKey = value
                        key.equals("inputstream.adaptive.stream_headers", true) -> {
                            value.split("&").forEach { pair ->
                                val hKey = pair.substringBefore("=").trim()
                                val hVal = pair.substringAfter("=", "").trim()
                                if (hKey.isNotBlank() && hVal.isNotBlank()) pendingHeaders[hKey] = hVal
                            }
                        }
                    }
                }
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val opt = line.substringAfter(":")
                    val key = opt.substringBefore("=").trim().lowercase()
                    val value = opt.substringAfter("=", "").trim()
                    when (key) {
                        "http-user-agent" -> if (value.isNotBlank()) pendingUserAgent = value
                        "http-referrer", "http-referer" -> if (value.isNotBlank()) pendingReferer = value
                    }
                }
                line.startsWith("#EXTINF:", true) -> {
                    val afterComma = line.substringAfterLast(",", "").trim()
                    val attrPart = line.substringBeforeLast(",", line)
                    pendingName = extractAttr(attrPart, "tvg-name")?.takeIf { it.isNotBlank() }
                        ?: afterComma.ifBlank { "Live Channel" }
                    pendingGroup = extractAttr(attrPart, "group-title")?.takeIf { it.isNotBlank() } ?: "General"
                    pendingLogo = extractAttr(attrPart, "tvg-logo")?.takeIf { it.isNotBlank() }
                }
                !line.startsWith("#") -> {
                    if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                        val isDash = line.contains(".mpd", true)
                        val headers = buildMap {
                            if (!pendingUserAgent.isNullOrBlank()) put("User-Agent", pendingUserAgent!!)
                            pendingHeaders.forEach { (k, v) ->
                                val norm = when (k.lowercase()) {
                                    "cookie" -> "Cookie"
                                    "user-agent" -> "User-Agent"
                                    "referer", "referrer" -> "Referer"
                                    else -> k
                                }
                                put(norm, v)
                            }
                        }
                        var drmKid: String? = null
                        var drmKey: String? = null
                        var drmLicenseUrl: String? = null
                        val rawLic = pendingDrmKey
                        if (!rawLic.isNullOrBlank()) {
                            if (rawLic.startsWith("http", true)) {
                                drmLicenseUrl = rawLic.trim()
                            } else if (rawLic.contains(":")) {
                                val firstPair = rawLic.substringBefore(",").split(":", limit = 2)
                                drmKid = firstPair.getOrNull(0)?.trim()
                                drmKey = firstPair.getOrNull(1)?.trim()
                            }
                        }
                        val opt = StreamOption(
                            url = line,
                            label = "$pendingName (${if (isDash) "DASH" else "HLS"})",
                            quality = if (isDash) 1080 else 720,
                            referer = pendingReferer,
                            headers = headers,
                            drmKid = drmKid,
                            drmKey = drmKey,
                            drmLicenseUrl = drmLicenseUrl,
                            isDash = isDash
                        )
                        val list = grouped.getOrPut(pendingGroup) { mutableListOf() }
                        list.add(M3uChannel(name = pendingName.ifBlank { "Live Channel" }, group = pendingGroup, logoUrl = pendingLogo, streams = listOf(opt)))
                    }
                    reset()
                }
            }
        }
        return M3uPlaylistResult(
            categories = grouped.keys.toList(),
            channelsByCategory = grouped,
            allChannels = grouped.values.flatten()
        )
    }
}

