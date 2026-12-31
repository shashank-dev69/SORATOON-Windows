package com.soratoon.desktop.runtime

import android.content.Context
import com.googlecode.d2j.dex.Dex2jar
import com.googlecode.d2j.reader.DexFileReader
import com.googlecode.d2j.reader.zip.ZipUtil
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.soratoon.desktop.data.AppDataDir
import com.soratoon.desktop.data.CloudflareDns
import com.soratoon.desktop.data.RemoteConfigManager
import com.soratoon.desktop.data.USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

data class ExtractedMedia(
    val links: List<ExtractorLink>,
    val subtitles: List<SubtitleFile>
)

@Serializable
data class Cs3Manifest(
    val name: String = "",
    val pluginClassName: String? = null,
    val version: Int = 1,
    val requiresResources: Boolean = false
)

class DesktopPluginRuntime(private val appContext: Context = Context(AppDataDir)) {

    companion object {
        private const val CASTLE_URL =
            "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/builds/CastleTvProvider.cs3"
        private const val MOVIEBOX_URL =
            "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/builds/MovieBoxProvider.cs3"
        private const val TOONSTREAM_URL =
            "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/Toonstream.cs3"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val pluginsDir = File(AppDataDir, "plugins").apply { mkdirs() }
    private val jarDir = File(AppDataDir, "plugin_jars").apply { mkdirs() }

    private val http = OkHttpClient.Builder()
        .dns(CloudflareDns)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _providers = MutableStateFlow<List<MainAPI>>(emptyList())
    val providers: StateFlow<List<MainAPI>> = _providers.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private val loadedPlugins = mutableMapOf<String, BasePlugin>()

    init {
        runCatching {
            val mainKt = Class.forName("com.lagradost.cloudstream3.MainActivityKt")
            val csApp = mainKt.getDeclaredMethod("getApp").invoke(null)
            if (csApp != null) {
                val getClient = csApp.javaClass.getMethod("getBaseClient")
                val setClient = csApp.javaClass.getMethod("setBaseClient", OkHttpClient::class.java)
                val cur = getClient.invoke(csApp) as? OkHttpClient
                if (cur != null) {
                    setClient.invoke(csApp, cur.newBuilder().dns(CloudflareDns).build())
                }
            }
        }
    }

    suspend fun bootstrapPlugins(): Result<List<MainAPI>> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = RemoteConfigManager.fetchRemoteConfig()
            val castleUrl = cfg.everythingPluginUrl
                .takeIf { it.isNotBlank() && !it.contains("moviebox", ignoreCase = true) && !it.contains("phisher", ignoreCase = true) }
                ?: CASTLE_URL
            val toonUrl = cfg.animePluginUrl.ifBlank { TOONSTREAM_URL }

            // 1. Load CastleTV first as primary
            runCatching { ensureAndLoadPlugin("CastleTvProvider", castleUrl, cfg.everythingPluginVersion) }
                .onFailure { _status.value = "CastleTV load failed: ${it.message}" }

            // 2. Load MovieBox backend + Toonstream in parallel
            coroutineScope {
                val mbDef = async { runCatching { ensureAndLoadPlugin("MovieBoxProvider", MOVIEBOX_URL, 58) } }
                val toonDef = async { runCatching { ensureAndLoadPlugin("Toonstream", toonUrl, cfg.animePluginVersion) } }
                mbDef.await()
                toonDef.await()
            }

            _providers.value = APIHolder.allProviders.toList()
            _providers.value
        }
    }

    private fun ensureAndLoadPlugin(name: String, cs3Url: String, version: Int) {
        val cs3File = File(pluginsDir, "$name.cs3")
        val jarFile = File(jarDir, "${name}_v$version.jar")
        if (!cs3File.exists() || !jarFile.exists()) {
            val bytes = http.newCall(Request.Builder().url(cs3Url).header("User-Agent", USER_AGENT).build())
                .execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} fetching $name")
                    resp.body?.bytes() ?: error("Empty $name plugin")
                }
            cs3File.writeBytes(bytes)

            // Convert classes.dex inside .cs3 to JVM .jar via dex2jar
            val dexBytes = ZipUtil.readDex(cs3File)
            val reader = DexFileReader(dexBytes)
            Dex2jar.from(reader).reUseReg(false).topoLogicalSort().to(jarFile.toPath())
        }

        val manifest = ZipFile(cs3File).use { zip ->
            val entry = zip.getEntry("manifest.json") ?: error("manifest.json missing in $name")
            json.decodeFromString<Cs3Manifest>(zip.getInputStream(entry).bufferedReader().readText())
        }
        val className = manifest.pluginClassName ?: error("pluginClassName missing in $name")

        val loader = URLClassLoader(arrayOf<URL>(jarFile.toURI().toURL()), this::class.java.classLoader)
        val clazz = loader.loadClass(className)
        val instance = clazz.getDeclaredConstructor().newInstance() as BasePlugin
        instance.filename = cs3File.absolutePath

        if (instance is Plugin) {
            instance.load(appContext)
        } else {
            instance.load()
        }
        loadedPlugins[name] = instance
        _providers.value = APIHolder.allProviders.toList()
    }

    suspend fun fetchHomePage(provider: MainAPI, page: Int = 1): Result<List<HomePageList>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pages = provider.mainPage
                if (pages.isEmpty()) emptyList()
                else coroutineScope {
                    pages.map { mp ->
                        async {
                            runCatching {
                                provider.getMainPage(page, MainPageRequest(mp.name, mp.data, mp.horizontalImages))?.items.orEmpty()
                            }.getOrDefault(emptyList())
                        }
                    }.flatMap { it.await() }
                }
            }
        }

    suspend fun searchProvider(provider: MainAPI, query: String): Result<List<SearchResponse>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val direct = runCatching { provider.search(query)?.toList() }.getOrNull().orEmpty()
                if (direct.isNotEmpty()) direct
                else runCatching { provider.search(query, 1)?.items?.toList() }.getOrNull().orEmpty()
            }
        }

    suspend fun loadDetails(provider: MainAPI, url: String): Result<LoadResponse?> =
        withContext(Dispatchers.IO) {
            runCatching { provider.load(url) }
        }

    suspend fun extractLinks(provider: MainAPI, data: String): Result<ExtractedMedia> =
        withContext(Dispatchers.IO) {
            runCatching {
                val links = mutableListOf<ExtractorLink>()
                val subs = mutableListOf<SubtitleFile>()
                provider.loadLinks(
                    data = data,
                    isCasting = false,
                    subtitleCallback = { sub -> synchronized(subs) { subs.add(sub) } },
                    callback = { link -> synchronized(links) { links.add(link) } }
                )
                ExtractedMedia(links = links.toList(), subtitles = subs.toList())
            }
        }
}
