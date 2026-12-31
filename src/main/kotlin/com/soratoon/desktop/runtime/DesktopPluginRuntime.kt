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
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.net.URLClassLoader
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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

class DesktopPluginRuntime(private val appContext: Context = androidx.appcompat.app.AppCompatActivity()) {

    companion object {
        const val PHISHER_MOVIEBOX_NAME = "MovieBoxProvider"
        const val PHISHER_MOVIEBOX_VERSION = 56
        private const val PHISHER_MOVIEBOX_URL =
            "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/MovieBoxProvider.cs3"
        const val MOVIEBOX_API_HOST = "https://api5.aoneroom.com"
        private const val TOONSTREAM_URL =
            "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/Toonstream.cs3"
    }

    private fun configureMovieBoxHost() {
        val prefNames = listOf("MovieBoxProvider", "rebuild_preference", "Cloudstream3", "soratoon_preferences")
        for (name in prefNames) {
            runCatching {
                appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
                    .edit()
                    .putString("moviebox_host", MOVIEBOX_API_HOST)
                    .commit()
            }
        }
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
        CloudStreamApp.context = appContext
        CommonActivity.activity = appContext as? android.app.Activity ?: androidx.appcompat.app.AppCompatActivity()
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
            val toonUrl = cfg.animePluginUrl.ifBlank { TOONSTREAM_URL }
            val errors = mutableListOf<String>()

            // Pre-configure fastest MovieBox API host (api5.aoneroom.com)
            configureMovieBoxHost()

            // Load Phisher MovieBoxProvider (v56) + Toonstream (Anime) in parallel
            coroutineScope {
                val mbDef = async {
                    runCatching { ensureAndLoadPlugin(PHISHER_MOVIEBOX_NAME, PHISHER_MOVIEBOX_URL, PHISHER_MOVIEBOX_VERSION) }
                        .onFailure {
                            val msg = "MovieBox: ${it.javaClass.simpleName}: ${it.message}"
                            errors += msg
                            _status.value = msg
                        }
                }
                val toonDef = async {
                    runCatching { ensureAndLoadPlugin("Toonstream", toonUrl, cfg.animePluginVersion) }
                        .onFailure { errors += "Toonstream: ${it.javaClass.simpleName}: ${it.message}" }
                }
                mbDef.await()
                toonDef.await()
            }

            _providers.value = APIHolder.allProviders.toList()
            if (_providers.value.isEmpty() && errors.isNotEmpty()) {
                error(errors.joinToString(" | "))
            }
            _providers.value
        }
    }

    private fun ensureAndLoadPlugin(name: String, cs3Url: String, version: Int) {
        val cs3File = File(pluginsDir, "$name.cs3")
        val jarFile = File(jarDir, "${name}_v${version}_jvm2.jar")
        if (!cs3File.exists() || !jarFile.exists()) {
            if (!cs3File.exists()) {
                val bytes = http.newCall(Request.Builder().url(cs3Url).header("User-Agent", USER_AGENT).build())
                    .execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code} fetching $name")
                        resp.body?.bytes() ?: error("Empty $name plugin")
                    }
                cs3File.writeBytes(bytes)
            }

            // Convert classes.dex inside .cs3 to JVM .jar via dex2jar, then patch runBlockingK -> runBlocking
            val rawJar = File(jarDir, "${name}_v${version}_raw.jar")
            val dexBytes = ZipUtil.readDex(cs3File)
            val reader = DexFileReader(dexBytes)
            Dex2jar.from(reader).reUseReg(false).topoLogicalSort().to(rawJar.toPath())
            patchJarForJvm(rawJar, jarFile)
            rawJar.delete()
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
                    callback = { link ->
                        val u = link.url.trim()
                        if (u.isNotBlank() && (u.startsWith("http://", true) || u.startsWith("https://", true))) {
                            synchronized(links) { links.add(link) }
                        }
                    }
                )
                ExtractedMedia(links = links.toList(), subtitles = subs.toList())
            }
        }

    private fun patchJarForJvm(rawJar: File, outJar: File) {
        ZipFile(rawJar).use { zin ->
            ZipOutputStream(FileOutputStream(outJar)).use { zout ->
                val entries = zin.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val bytes = zin.getInputStream(entry).readBytes()
                    val outBytes = if (entry.name.endsWith(".class")) {
                        runCatching {
                            val cr = ClassReader(bytes)
                            val cw = ClassWriter(0)
                            val cv = object : ClassVisitor(Opcodes.ASM9, cw) {
                                override fun visitMethod(
                                    access: Int,
                                    name: String?,
                                    descriptor: String?,
                                    signature: String?,
                                    exceptions: Array<out String>?
                                ): MethodVisitor {
                                    val mv = super.visitMethod(access, name, descriptor, signature, exceptions)
                                    return object : MethodVisitor(Opcodes.ASM9, mv) {
                                        override fun visitMethodInsn(
                                            opcode: Int,
                                            owner: String?,
                                            mName: String?,
                                            mDesc: String?,
                                            isInterface: Boolean
                                        ) {
                                            val patchedName = if (owner == "kotlinx/coroutines/BuildersKt" && mName == "runBlockingK") {
                                                "runBlocking"
                                            } else {
                                                mName
                                            }
                                            super.visitMethodInsn(opcode, owner, patchedName, mDesc, isInterface)
                                        }
                                    }
                                }
                            }
                            cr.accept(cv, 0)
                            cw.toByteArray()
                        }.getOrDefault(bytes)
                    } else {
                        bytes
                    }
                    zout.putNextEntry(ZipEntry(entry.name))
                    zout.write(outBytes)
                    zout.closeEntry()
                }
            }
        }
    }
}
