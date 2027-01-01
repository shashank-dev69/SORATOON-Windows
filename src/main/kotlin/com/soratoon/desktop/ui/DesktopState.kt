package com.soratoon.desktop.ui

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.soratoon.desktop.data.*
import com.soratoon.desktop.runtime.DesktopPluginRuntime
import com.soratoon.desktop.runtime.ExtractedMedia
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ContentMode(val label: String) {
    EVERYTHING("EVERYTHING"),
    ANIME("ANIME"),
    LIVE_CHANNELS("LIVE CHANNELS")
}

data class DetailState(
    val provider: MainAPI,
    val title: String,
    val loading: Boolean = true,
    val response: LoadResponse? = null,
    val error: String? = null
)

data class ExtractState(
    val title: String,
    val loading: Boolean = true,
    val error: String? = null
)

data class DownloadPickerState(
    val title: String,
    val posterUrl: String? = null,
    val loading: Boolean = true,
    val options: List<StreamOption> = emptyList(),
    val error: String? = null
)

data class DirectPlayPayload(
    val title: String,
    val streams: List<StreamOption>,
    val subtitles: List<SubtitleOption>,
    val initialIndex: Int,
    val watchId: String,
    val posterUrl: String?,
    val data: String,
    val pageUrl: String,
    val mode: String,
    val startPositionMs: Long
)

class SoratoonDesktopController {
    val runtime = DesktopPluginRuntime()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val providers: StateFlow<List<MainAPI>> = runtime.providers
    val continueWatching = WatchHistoryStore.continueWatching
    val myList = WatchHistoryStore.myList
    val downloads = DesktopDownloadManager.downloads
    val remoteConfig = RemoteConfigManager.config

    private val _contentMode = MutableStateFlow(ContentMode.EVERYTHING)
    val contentMode: StateFlow<ContentMode> = _contentMode.asStateFlow()

    private val _selectedProvider = MutableStateFlow<MainAPI?>(null)
    val selectedProvider: StateFlow<MainAPI?> = _selectedProvider.asStateFlow()

    private val _homeLists = MutableStateFlow<List<HomePageList>>(emptyList())
    val homeLists: StateFlow<List<HomePageList>> = _homeLists.asStateFlow()

    private val _homeLoading = MutableStateFlow(false)
    val homeLoading: StateFlow<Boolean> = _homeLoading.asStateFlow()

    private val _bootstrapping = MutableStateFlow(true)
    val bootstrapping: StateFlow<Boolean> = _bootstrapping.asStateFlow()

    private val _bootstrapError = MutableStateFlow<String?>(null)
    val bootstrapError: StateFlow<String?> = _bootstrapError.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Pair<MainAPI, SearchResponse>>>(emptyList())
    val searchResults: StateFlow<List<Pair<MainAPI, SearchResponse>>> = _searchResults.asStateFlow()

    private val _liveSearchResults = MutableStateFlow<List<M3uChannel>>(emptyList())
    val liveSearchResults: StateFlow<List<M3uChannel>> = _liveSearchResults.asStateFlow()

    private val _m3uPlaylist = MutableStateFlow<M3uPlaylistResult?>(null)
    val m3uPlaylist: StateFlow<M3uPlaylistResult?> = _m3uPlaylist.asStateFlow()

    private val _m3uLoading = MutableStateFlow(false)
    val m3uLoading: StateFlow<Boolean> = _m3uLoading.asStateFlow()

    private val _m3uError = MutableStateFlow<String?>(null)
    val m3uError: StateFlow<String?> = _m3uError.asStateFlow()

    private val _selectedLiveCategory = MutableStateFlow<String?>(null)
    val selectedLiveCategory: StateFlow<String?> = _selectedLiveCategory.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _detailState = MutableStateFlow<DetailState?>(null)
    val detailState: StateFlow<DetailState?> = _detailState.asStateFlow()

    private val _extractState = MutableStateFlow<ExtractState?>(null)
    val extractState: StateFlow<ExtractState?> = _extractState.asStateFlow()

    private val _downloadPickerState = MutableStateFlow<DownloadPickerState?>(null)
    val downloadPickerState: StateFlow<DownloadPickerState?> = _downloadPickerState.asStateFlow()

    private val _activePlayer = MutableStateFlow<DirectPlayPayload?>(null)
    val activePlayer: StateFlow<DirectPlayPayload?> = _activePlayer.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var homeJob: Job? = null
    private var searchJob: Job? = null

    init {
        scope.launch {
            providers.collect { list ->
                if (list.isNotEmpty()) {
                    val target = pickProviderForMode(_contentMode.value, list)
                    if (target != null && target !== _selectedProvider.value) {
                        selectProvider(target)
                    }
                }
            }
        }
        retryBootstrap()
    }

    fun retryBootstrap() {
        scope.launch {
            _bootstrapping.value = true
            _bootstrapError.value = null
            runtime.bootstrapPlugins()
                .onSuccess { list ->
                    if (list.isEmpty()) {
                        _bootstrapError.value = "No providers loaded. Check internet connection."
                    } else {
                        val target = pickProviderForMode(_contentMode.value, list)
                        if (target != null) selectProvider(target)
                    }
                }
                .onFailure { err ->
                    _bootstrapError.value = err.message ?: "Bootstrap failed"
                }
            _bootstrapping.value = false
        }
    }

    private fun isCineTvProvider(p: MainAPI): Boolean =
        p.javaClass.name.contains("CineTvProvider", ignoreCase = true) ||
            p.name.contains("cinetv", ignoreCase = true) ||
            (p.sourcePlugin?.contains("cinetv", ignoreCase = true) == true)

    private fun isCastleProvider(p: MainAPI): Boolean =
        p.javaClass.name.contains("CastleTvProvider", ignoreCase = true) ||
            p.name.contains("castle", ignoreCase = true) ||
            (p.sourcePlugin?.contains("castle", ignoreCase = true) == true)

    private fun isMovieBoxProvider(p: MainAPI): Boolean =
        p.javaClass.name.contains("MovieBoxProvider", ignoreCase = true) ||
            p.name.contains("moviebox", ignoreCase = true) ||
            (p.sourcePlugin?.contains("moviebox", ignoreCase = true) == true)

    private fun findSecondaryBackends(exclude: MainAPI? = null): List<MainAPI> {
        val list = providers.value
        val cine = list.firstOrNull { it !== exclude && isCineTvProvider(it) }
        val castle = list.firstOrNull { it !== exclude && isCastleProvider(it) }
        val mb = list.firstOrNull { it !== exclude && isMovieBoxProvider(it) }
        return listOfNotNull(cine, castle, mb).distinctBy { System.identityHashCode(it) }
    }

    private fun findSecondaryBackend(exclude: MainAPI? = null): MainAPI? =
        findSecondaryBackends(exclude).firstOrNull()

    private fun backendSourceTag(p: MainAPI): String = when {
        isCineTvProvider(p) -> "CineTV"
        isCastleProvider(p) -> "CastleTV"
        isMovieBoxProvider(p) -> "MovieBox"
        else -> p.name.ifBlank { "Backup" }
    }

    private fun pickProviderForMode(mode: ContentMode, list: List<MainAPI>): MainAPI? = when (mode) {
        ContentMode.ANIME -> list.firstOrNull {
            it.name.contains("toonstream", ignoreCase = true) ||
                (it.sourcePlugin?.contains("toonstream", ignoreCase = true) == true)
        }
        ContentMode.EVERYTHING -> list.firstOrNull { isMovieBoxProvider(it) }
        ContentMode.LIVE_CHANNELS -> null
    }

    fun setContentMode(mode: ContentMode) {
        if (_contentMode.value == mode) return
        homeJob?.cancel()
        searchJob?.cancel()
        _homeLoading.value = false
        _contentMode.value = mode
        _homeLists.value = emptyList()
        _searchResults.value = emptyList()
        _liveSearchResults.value = emptyList()
        _searching.value = false
        _selectedLiveCategory.value = null

        if (mode == ContentMode.LIVE_CHANNELS) {
            val url = RemoteConfigManager.config.value.liveM3uUrl
                .ifBlank { "https://premiumplugx.live/stb/playlist.php" }
            loadM3uPlaylist(url)
            return
        }

        val target = pickProviderForMode(mode, providers.value)
        if (target != null) selectProvider(target)
        else {
            _selectedProvider.value = null
            retryBootstrap()
        }
    }

    fun setSelectedLiveCategory(cat: String?) {
        _selectedLiveCategory.value = cat
    }

    fun loadM3uPlaylist(url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        scope.launch {
            _m3uLoading.value = true
            _m3uError.value = null
            M3uPlaylistLoader.loadPlaylist(clean)
                .onSuccess { res ->
                    if (res.allChannels.isEmpty()) _m3uError.value = "No live channels found."
                    _m3uPlaylist.value = res
                }
                .onFailure { err ->
                    _m3uError.value = err.message ?: "Failed to load live channels"
                }
            _m3uLoading.value = false
        }
    }

    fun playM3uChannel(ch: M3uChannel) {
        if (ch.streams.isEmpty()) return
        _activePlayer.value = DirectPlayPayload(
            title = ch.name,
            streams = ch.streams,
            subtitles = emptyList(),
            initialIndex = 0,
            watchId = "live_${ch.name}",
            posterUrl = ch.logoUrl,
            data = ch.streams.first().url,
            pageUrl = "",
            mode = ContentMode.LIVE_CHANNELS.name,
            startPositionMs = 0L
        )
    }

    fun selectProvider(provider: MainAPI) {
        _selectedProvider.value = provider
        loadHome(provider)
    }

    private fun isAdultSection(sectionName: String): Boolean {
        val n = sectionName.lowercase()
        val keys = listOf(
            "18+", "adult", "nsfw", "erotic", "erotica", "nudity", "nude", "naked",
            "xxx", "porn", "hentai", "ecchi", "uncut", "uncensored", "softcore",
            "steamy", "sensual", "seduct", "intimate", "hot scenes", "hot movies",
            "hot series", "hot web", "hot shows", "bold ", "b-grade", "vivamax", "vmx",
            "ullu", "kooku", "fliz", "primeshots", "voovi", "besharam", "nuefliks",
            "altbalaji", "altt", "hunters", "moodx", "boomex", "rabbit", "kangan",
            "hothit", "atrangii", "desi ", "midnight", "after dark", "mature only",
            "a-rated", "r18", "nc-17", "pinay", "bomba"
        )
        return keys.any { n.contains(it) }
    }

    private fun isPlayableCatalogItem(item: SearchResponse): Boolean {
        val name = item.name.trim()
        val url = item.url.trim()
        if (name.length < 2 || item.posterUrl.isNullOrBlank()) return false
        if (url.isBlank() || url == "#" || url.startsWith("javascript:", true) || url.equals("about:blank", true)) return false
        when (item.type) {
            TvType.Live, TvType.Audio, TvType.AudioBook, TvType.Podcast, TvType.Torrent, TvType.CustomMedia, TvType.NSFW -> return false
            else -> Unit
        }
        val lower = name.lowercase()
        val urlLower = url.lowercase()
        val adultKeys = listOf(
            "18+", "(18+)", "[18+]", "21+", "a-rated", "adult", "nsfw", "erotic", "erotica",
            "erotik", "nudity", "nude", "naked", "topless", "xxx", "porn", "porno",
            "hentai", "ecchi", "softcore", "hardcore", "uncut", "uncensored", "sexy",
            "steamy", "sensual", "seduct", "intimate", "bikini", "lingerie", "stripper",
            "strip ", "lap dance", "bedroom", "fetish", "bdsm", "kinky", "naughty",
            "bhabhi", "savita", "palang", "charmsukh", "gandii baat", "gandi baat",
            "mastram", "jalebi bai", "kavita bhabhi", "rita ", "lovely massage",
            "ullu", "kooku", "voovi", "fliz", "primeshots", "nuefliks", "altbalaji",
            "altt", "hunters", "moodx", "boomex", "rabbit movies", "kangan", "hothit",
            "atrangii", "besharam", "masti", "kamuk", "jism", "hawas", "wasna", "vaasna",
            "lust ", "lustful", "lust stories", "stepmom", "stepsis", "stepbro", "milf",
            "playboy", "penthouse", "hustler", "onlyfans", "camgirl", "escort", "brothel",
            "call girl", "massage parlor", "body massage", "threesome", "swingers",
            "one night stand", "friends with benefits", "dark desire", "sex/life",
            "ragini mms", "hate story", "50 shades", "fifty shades", "365 days",
            "nymphomaniac", "caligula", "emmanuelle", "blue is the warmest", "love (2015)",
            "vivamax", "vmx", "pinay", "bomba", "bold ", "hot girl", "hot wife",
            "hot aunt", "hot teacher", "hot neighbor", "hot maid", "desi girl", "desi hot"
        )
        if (adultKeys.any { lower.contains(it) || urlLower.contains(it) }) return false

        val adultRegex = Regex(
            """\b(sex|sexual|porn|xxx|nude|nudity|nsfw|18\+|21\+|r18|nc-17|av|jav|b-grade|vmx|bold|hot|desi|erotic)\b""",
            RegexOption.IGNORE_CASE
        )
        if (adultRegex.containsMatchIn(lower)) return false

        return true
    }

    fun loadHome(provider: MainAPI? = _selectedProvider.value) {
        val target = provider ?: return
        val expectedMode = _contentMode.value
        homeJob?.cancel()
        homeJob = scope.launch {
            _homeLoading.value = true
            runtime.fetchHomePage(target)
                .onSuccess { list ->
                    if (_contentMode.value == expectedMode && _selectedProvider.value?.name == target.name) {
                        val effective = if (expectedMode == ContentMode.EVERYTHING && list.isEmpty()) {
                            var fb: List<HomePageList> = emptyList()
                            for (bk in findSecondaryBackends(exclude = target)) {
                                val res = runtime.fetchHomePage(bk).getOrNull().orEmpty()
                                if (res.isNotEmpty()) { fb = res; break }
                            }
                            fb
                        } else list
                        _homeLists.value = effective
                            .filterNot { isAdultSection(it.name) }
                            .map { sec -> sec.copy(list = sec.list.filter { isPlayableCatalogItem(it) }) }
                            .filter { it.list.isNotEmpty() }
                    }
                }
                .onFailure { err ->
                    if (_contentMode.value == expectedMode) {
                        _statusMessage.value = "Error loading ${expectedMode.label}: ${err.message}"
                    }
                }
            if (_contentMode.value == expectedMode) _homeLoading.value = false
        }
    }

    fun search(query: String) {
        val q = query.trim()
        searchJob?.cancel()
        val mode = _contentMode.value
        if (mode == ContentMode.LIVE_CHANNELS) {
            _searchResults.value = emptyList()
            _searching.value = false
            if (q.isBlank()) {
                _liveSearchResults.value = emptyList()
                return
            }
            val all = _m3uPlaylist.value?.allChannels.orEmpty()
            _liveSearchResults.value = all.filter { ch ->
                ch.name.contains(q, true) || ch.group.contains(q, true)
            }.sortedWith(
                compareBy<M3uChannel>(
                    { !it.name.startsWith(q, true) },
                    { !it.name.contains(q, true) }
                )
            )
            return
        }
        _liveSearchResults.value = emptyList()
        if (q.isBlank()) {
            _searchResults.value = emptyList()
            _searching.value = false
            return
        }
        val modeProvider = pickProviderForMode(mode, providers.value) ?: return
        val targets = listOf(modeProvider)

        searchJob = scope.launch {
            _searching.value = true
            val aggregated = mutableListOf<Pair<MainAPI, SearchResponse>>()
            val seenUrls = hashSetOf<String>()
            val seenTitles = hashSetOf<String>()

            fun normKey(item: SearchResponse): String {
                val yr = Regex("""\b((?:19|20)\d{2})\b""").find(item.name)?.groupValues?.getOrNull(1).orEmpty()
                val base = item.name.lowercase().replace(Regex("""\s*\(\d{4}\).*$"""), "").replace(Regex("""[^a-z0-9]"""), "")
                return if (yr.isNotBlank()) "${base}_$yr" else base
            }

            val resultsPerProvider = coroutineScope {
                targets.map { p -> async { p to runtime.searchProvider(p, q).getOrNull().orEmpty() } }.awaitAll()
            }
            for ((p, list) in resultsPerProvider) {
                list.forEach { item ->
                    val tk = normKey(item)
                    if (seenUrls.add(item.url) && (tk.isBlank() || seenTitles.add(tk))) {
                        aggregated.add(p to item)
                    }
                }
            }
            val primary = targets.firstOrNull()
            if (primary != null) {
                _homeLists.value.flatMap { it.list }.filter { it.name.contains(q, true) }.forEach { item ->
                    val owner = providers.value.firstOrNull { item.apiName.isNotBlank() && it.name.equals(item.apiName, true) } ?: primary
                    val tk = normKey(item)
                    if (seenUrls.add(item.url) && (tk.isBlank() || seenTitles.add(tk))) {
                        aggregated.add(owner to item)
                    }
                }
            }
            _searchResults.value = aggregated.sortedWith(
                compareBy<Pair<MainAPI, SearchResponse>>(
                    { !it.second.name.startsWith(q, true) },
                    { !it.second.name.contains(q, true) }
                )
            )
            _searching.value = false
        }
    }

    fun openDetail(provider: MainAPI, item: SearchResponse, forceInfo: Boolean = false) {
        scope.launch {
            val resolved = providers.value.firstOrNull { item.apiName.isNotBlank() && it.name.equals(item.apiName, true) } ?: provider
            _detailState.value = DetailState(provider = resolved, title = item.name, loading = true)

            var activeProvider = resolved
            var detailRes = runtime.loadDetails(activeProvider, item.url)
            if ((detailRes.isFailure || detailRes.getOrNull() == null) && _contentMode.value == ContentMode.EVERYTHING) {
                val norm = item.name.lowercase().replace(Regex("""\s*\(\d{4}\).*$"""), "").replace(Regex("""[^a-z0-9]"""), "")
                for (backup in findSecondaryBackends(exclude = activeProvider)) {
                    val hits = runtime.searchProvider(backup, item.name).getOrNull().orEmpty()
                    val match = hits.firstOrNull {
                        it.name.lowercase().replace(Regex("""\s*\(\d{4}\).*$"""), "").replace(Regex("""[^a-z0-9]"""), "") == norm
                    } ?: hits.firstOrNull {
                        it.name.contains(item.name, ignoreCase = true)
                    }
                    if (match != null) {
                        val fb = runtime.loadDetails(backup, match.url)
                        if (fb.isSuccess && fb.getOrNull() != null) {
                            activeProvider = backup
                            detailRes = fb
                            break
                        }
                    }
                }
            }

            detailRes.onSuccess { resp ->
                if (!forceInfo && AppSettings.directPlay.value && resp is MovieLoadResponse) {
                    _detailState.value = null
                    extractStreams(activeProvider, resp.dataUrl, resp.name, resp.posterUrl ?: item.posterUrl, resp.url)
                } else {
                    _detailState.value = DetailState(activeProvider, resp?.name ?: item.name, loading = false, response = resp)
                }
            }.onFailure { err ->
                _detailState.value = DetailState(activeProvider, item.name, loading = false, error = err.message ?: "Failed to load details")
            }
        }
    }

    fun closeDetail() { _detailState.value = null }
    fun closeExtract() { _extractState.value = null }
    fun closeDownloadPicker() { _downloadPickerState.value = null }
    fun closePlayer() { _activePlayer.value = null }
    fun clearStatus() { _statusMessage.value = null }

    private suspend fun extractViaBackend(backend: MainAPI, rawTitle: String, rawData: String): Result<ExtractedMedia>? {
        val direct = runtime.extractLinks(backend, rawData)
        if (direct.isSuccess && !direct.getOrNull()?.links.isNullOrEmpty()) return direct

        val seMatch = Regex("""(?i)\bS(?:eason)?\s*(\d+)\s*[-:]?\s*E(?:p(?:isode)?)?\s*(\d+)\b""").find(rawTitle)
        val epOnly = if (seMatch == null) Regex("""(?i)\bE(?:p(?:isode)?)?\s*(\d+)\b""").find(rawTitle) else null
        val wantSeason = seMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        val wantEpisode = seMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: epOnly?.groupValues?.getOrNull(1)?.toIntOrNull()
        val isWantSeries = wantSeason != null || wantEpisode != null
        val yearRegex = Regex("""\b((?:19|20)\d{2})\b""")
        val wantYear = yearRegex.find(rawTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val animatedHints = listOf("animated", "animation", "anime", "cartoon", "legend of prince rama")
        val isWantAnimated = animatedHints.any { rawTitle.lowercase().contains(it) }

        fun stripNoise(s: String) = s
            .replace(Regex("""(?i)\s*-\s*S\d+.*$"""), "")
            .replace(Regex("""(?i)\s*\bS(?:eason)?\s*\d+\b.*$"""), "")
            .replace(Regex("""(?i)\s*\bE(?:p(?:isode)?)?\s*\d+\b.*$"""), "")
            .replace(Regex("""\s*\(\d{4}\).*$"""), "")
            .replace(Regex("""\s*\[.*?]"""), "").trim()

        val cleanedTitle = stripNoise(rawTitle)
        if (cleanedTitle.length < 2) return null
        val results = runtime.searchProvider(backend, cleanedTitle).getOrNull().orEmpty()
        fun norm(s: String) = stripNoise(s).lowercase().replace(Regex("""[^a-z0-9]"""), "")
        val nq = norm(cleanedTitle)
        val candidates = results.filter { cand ->
            if (norm(cand.name) != nq) return@filter false
            val cAnim = cand.type in listOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA) || animatedHints.any { cand.name.lowercase().contains(it) }
            if (cAnim != isWantAnimated) return@filter false
            if (isWantSeries && cand.type == TvType.Movie) return@filter false
            if (!isWantSeries && cand.type == TvType.TvSeries) return@filter false
            val cy = yearRegex.find(cand.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (wantYear != null && cy != null && cy != wantYear) return@filter false
            true
        }
        val best = candidates.firstOrNull { wantYear != null && yearRegex.find(it.name)?.groupValues?.getOrNull(1)?.toIntOrNull() == wantYear }
            ?: candidates.firstOrNull() ?: return null
        val details = runtime.loadDetails(backend, best.url).getOrNull() ?: return null
        if (wantYear != null && details.year != null && details.year != wantYear) return null

        val targetData = when (details) {
            is MovieLoadResponse -> if (isWantSeries) null else details.dataUrl
            is TvSeriesLoadResponse -> details.episodes.let { eps ->
                when {
                    wantSeason != null && wantEpisode != null -> eps.firstOrNull { (it.season ?: 1) == wantSeason && it.episode == wantEpisode }
                    wantEpisode != null -> eps.firstOrNull { it.episode == wantEpisode }
                    else -> eps.firstOrNull()
                }?.data
            }
            is AnimeLoadResponse -> details.episodes.values.flatten().let { eps ->
                when {
                    wantSeason != null && wantEpisode != null -> eps.firstOrNull { (it.season ?: 1) == wantSeason && it.episode == wantEpisode }
                    wantEpisode != null -> eps.firstOrNull { it.episode == wantEpisode }
                    else -> eps.firstOrNull()
                }?.data
            }
            is LiveStreamLoadResponse -> details.dataUrl
            else -> null
        } ?: return null

        val res = runtime.extractLinks(backend, targetData)
        return if (res.isSuccess && !res.getOrNull()?.links.isNullOrEmpty()) res else null
    }

    fun extractStreams(provider: MainAPI, data: String, title: String, posterUrl: String? = null, pageUrl: String = "", explicitMode: String? = null) {
        scope.launch {
            _extractState.value = ExtractState(title, loading = true)
            val mode = explicitMode ?: _contentMode.value.name
            val backups = if (mode == ContentMode.EVERYTHING.name) findSecondaryBackends(provider) else emptyList()

            val (pRes, bResults) = coroutineScope {
                val pDef = async { runtime.extractLinks(provider, data) }
                val bDefs = backups.map { bk ->
                    async {
                        bk to withTimeoutOrNull(8_000L) { runCatching { extractViaBackend(bk, title, data) }.getOrNull() }
                    }
                }
                pDef.await() to bDefs.awaitAll()
            }

            fun mapLinks(m: ExtractedMedia, tag: String? = null) = m.links.map { link ->
                val drm = link as? DrmExtractorLink
                val base = "${link.name} (${link.quality}p)"
                val lbl = if (!tag.isNullOrBlank() && !base.contains(tag, true)) "$tag • $base" else base
                StreamOption(link.url, lbl, link.quality, link.referer, link.headers, drm?.kid, drm?.key, drm?.licenseUrl, link.isDash)
            }

            val pMedia = pRes.getOrNull()
            val pTag = backendSourceTag(provider)
            val pOpts = pMedia?.let { mapLinks(it, pTag) }.orEmpty()
            val seen = hashSetOf<String>()
            // Playback priority in EVERYTHING mode: CineTV (1st) -> CastleTV (2nd) -> MovieBox (3rd)
            val allGroups = buildList {
                add(provider to pOpts)
                for ((bk, bRes) in bResults) {
                    val bMedia = bRes?.getOrNull() ?: continue
                    add(bk to mapLinks(bMedia, backendSourceTag(bk)))
                }
            }
            val orderedGroups = if (mode == ContentMode.EVERYTHING.name) {
                allGroups.sortedBy { (p, _) ->
                    when {
                        isCineTvProvider(p) -> 0
                        isCastleProvider(p) -> 1
                        isMovieBoxProvider(p) -> 2
                        else -> 3
                    }
                }
            } else allGroups
            val combined = buildList {
                for ((_, opts) in orderedGroups) {
                    opts.forEach { if (seen.add(it.url)) add(it) }
                }
            }
            if (combined.isEmpty()) {
                _extractState.value = ExtractState(title, loading = false, error = pRes.exceptionOrNull()?.message ?: "No playable streams found.")
            } else {
                val subs = buildList {
                    pMedia?.subtitles?.forEach { add(SubtitleOption(it.url, it.lang)) }
                    for ((_, bRes) in bResults) {
                        bRes?.getOrNull()?.subtitles?.forEach { s -> if (none { it.url == s.url }) add(SubtitleOption(s.url, s.lang)) }
                    }
                }
                val pref = AppSettings.defaultQuality.value.toIntOrNull()
                val idx = (if (pref != null) combined.indexOfFirst { it.quality == pref }.takeIf { it >= 0 } else null)
                    ?: (combined.indices.firstOrNull { combined[it].label.contains("CineTV", true) }
                        ?: combined.indices.maxByOrNull { combined[it].quality }
                        ?: 0)
                val watchId = data.ifBlank { title }
                _extractState.value = null
                _activePlayer.value = DirectPlayPayload(
                    title = title,
                    streams = combined,
                    subtitles = subs,
                    initialIndex = idx,
                    watchId = watchId,
                    posterUrl = posterUrl,
                    data = data,
                    pageUrl = pageUrl,
                    mode = mode,
                    startPositionMs = WatchHistoryStore.getSavedPosition(watchId)
                )
            }
        }
    }

    fun prepareDownload(provider: MainAPI, data: String, title: String, posterUrl: String? = null) {
        scope.launch {
            _downloadPickerState.value = DownloadPickerState(title, posterUrl, loading = true)

            suspend fun buildOpts(media: ExtractedMedia): List<StreamOption> {
                val nonDrm = media.links.filterNot {
                    val d = it as? DrmExtractorLink
                    d != null && (!d.licenseUrl.isNullOrBlank() || !d.kid.isNullOrBlank())
                }
                val direct = nonDrm.filterNot { it.url.substringBefore('?').endsWith(".mpd", true) }
                val chosen = (if (direct.isNotEmpty()) direct else nonDrm).sortedByDescending { it.quality }
                val base = chosen.map { link ->
                    val path = link.url.substringBefore('?').lowercase()
                    val tag = when {
                        link.url.contains("m3u8", true) -> "HLS"
                        path.endsWith(".mpd") -> "DASH"
                        else -> "MP4"
                    }
                    StreamOption(link.url, "${link.name} (${link.quality}p • $tag)", link.quality, link.referer, link.headers, isDash = path.endsWith(".mpd"))
                }
                if (base.isEmpty()) return emptyList()
                val probed = coroutineScope {
                    base.map { opt -> async(Dispatchers.IO) { DesktopDownloadManager.probeFileSizeBytes(opt) to opt } }.awaitAll()
                }
                val filtered = probed.mapNotNull { (sz, opt) ->
                    when {
                        sz in 1L until (1024L * 1024L) -> null
                        sz > 0L -> opt.copy(label = "${opt.label} • ${DesktopDownloadManager.formatBytes(sz)}")
                        else -> opt
                    }
                }
                return if (filtered.isNotEmpty()) filtered else base
            }

            val backups = if (_contentMode.value == ContentMode.EVERYTHING) findSecondaryBackends(provider) else emptyList()
            val pRes = runtime.extractLinks(provider, data)
            val pTag = backendSourceTag(provider)
            val pOpts = pRes.getOrNull()?.let { buildOpts(it) }?.map {
                if (!it.label.contains(pTag, true)) it.copy(label = "$pTag • ${it.label}") else it
            }.orEmpty()

            val bResults = coroutineScope {
                backups.map { bk ->
                    async {
                        bk to withTimeoutOrNull(if (pOpts.isEmpty()) 15_000L else 10_000L) {
                            runCatching { extractViaBackend(bk, title, data) }.getOrNull()
                        }
                    }
                }.awaitAll()
            }

            val seen = hashSetOf<String>()
            val allDownloadGroups = buildList {
                add(provider to pOpts)
                for ((bk, bRes) in bResults) {
                    val bTag = backendSourceTag(bk)
                    val opts = bRes?.getOrNull()?.let { buildOpts(it) }?.map {
                        if (!it.label.contains(bTag, true)) it.copy(label = "$bTag • ${it.label}") else it
                    }.orEmpty()
                    add(bk to opts)
                }
            }
            val sortedDownloadGroups = if (_contentMode.value == ContentMode.EVERYTHING) {
                allDownloadGroups.sortedBy { (p, _) ->
                    when {
                        isCineTvProvider(p) -> 0
                        isCastleProvider(p) -> 1
                        isMovieBoxProvider(p) -> 2
                        else -> 3
                    }
                }
            } else allDownloadGroups
            val finalOpts = buildList {
                for ((_, opts) in sortedDownloadGroups) {
                    opts.forEach { if (seen.add(it.url)) add(it) }
                }
            }
            if (finalOpts.isNotEmpty()) {
                _downloadPickerState.value = DownloadPickerState(title, posterUrl, loading = false, options = finalOpts)
            } else {
                _downloadPickerState.value = DownloadPickerState(title, posterUrl, loading = false, error = pRes.exceptionOrNull()?.message ?: "No downloadable streams found.")
            }
        }
    }

    fun startDownload(title: String, stream: StreamOption, posterUrl: String? = null) {
        _downloadPickerState.value = null
        DesktopDownloadManager.enqueueDownload(title, stream, posterUrl)
        _statusMessage.value = "Download started: $title (${stream.quality}p)"
    }

    fun resumeContinueItem(item: ContinueWatchingItem) {
        val mode = runCatching { ContentMode.valueOf(item.mode) }.getOrDefault(ContentMode.EVERYTHING)
        val provider = pickProviderForMode(mode, providers.value) ?: _selectedProvider.value ?: return
        extractStreams(provider, item.data, item.title, item.posterUrl, item.pageUrl, item.mode)
    }

    fun playOfflineDownload(item: DownloadItem) {
        val file = java.io.File(item.filePath)
        if (!file.exists()) {
            _statusMessage.value = "Downloaded file not found"
            return
        }
        _activePlayer.value = DirectPlayPayload(
            title = item.title,
            streams = listOf(StreamOption(file.toURI().toString(), "Offline (${item.qualityLabel})", item.quality)),
            subtitles = emptyList(),
            initialIndex = 0,
            watchId = "offline_${item.id}",
            posterUrl = item.posterUrl,
            data = "",
            pageUrl = "",
            mode = _contentMode.value.name,
            startPositionMs = 0L
        )
    }
}
