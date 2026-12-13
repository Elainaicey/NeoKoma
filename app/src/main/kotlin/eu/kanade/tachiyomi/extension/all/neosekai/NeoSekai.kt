package eu.kanade.tachiyomi.extension.all.neosekai

import android.app.Application
import android.content.SharedPreferences
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

class NeoSekai : HttpSource(), ConfigurableSource {

    override val name: String = "NeoSekai"

    override val baseUrl: String
        get() = currentConfig().webBaseUrl

    override val lang: String = "all"

    override val supportsLatest: Boolean = true

    override fun getHomeUrl(): String = baseUrl

    private val preferences: SharedPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000)
    }

    private val mediaRegistry = MediaFallbackRegistry()

    private fun currentConfig(): NeoSekaiConfig = NeoSekaiPreferences.readConfig(preferences)

    override val client: OkHttpClient by lazy {
        network.client.newBuilder()
            .addInterceptor(AuthAndHeadersInterceptor(::currentConfig))
            .addInterceptor(
                SlidingWindowRateLimitInterceptor(
                    permits = 4,
                    periodMs = 1000L,
                    shouldLimit = { req ->
                        val apiHost = currentConfig().apiBaseUrl.toHttpUrlOrNull()?.host
                        apiHost != null && req.url.host.equals(apiHost, ignoreCase = true)
                    },
                ),
            )
            .addInterceptor(ApiRetryInterceptor(::currentConfig))
            .addInterceptor(ImageFallbackInterceptor(mediaRegistry, ::currentConfig))
            .build()
    }

    // Thread-safe page-indexed LRU cursor cache so concurrent searches / retries never collide
    private val cursorLock = Any()
    private val cursorCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CURSOR_CACHE_ENTRIES
        }
    }

    // Thread-safe LRU cache for resolved tag name -> tag ID
    private val tagCacheLock = Any()
    private val tagIdCache = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > MAX_TAG_CACHE_ENTRIES
        }
    }

    override fun getFilterList(): FilterList = NeoSekaiFilters.createFilterList()

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        NeoSekaiPreferences.setupPreferenceScreen(screen, preferences)
    }

    override fun getMangaUrl(manga: SManga): String {
        return if (manga.url.startsWith("http://") || manga.url.startsWith("https://")) {
            manga.url
        } else {
            "$baseUrl${manga.url}"
        }
    }

    override fun getChapterUrl(chapter: SChapter): String {
        return if (chapter.url.startsWith("http://") || chapter.url.startsWith("https://")) {
            chapter.url
        } else {
            "$baseUrl${chapter.url}"
        }
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        val config = currentConfig()
        val streamKey = "popular|${config.apiBaseUrl}|${config.popularSort}"
        val cursor = lookupCursorForPage(streamKey, page)
            ?: if (page > 1) return MangasPage(emptyList(), false) else null

        val url = NeoSekaiApi.buildPopularUrl(config, cursor)
        val data = fetchApi<WorkListData>(url, config)

        storeNextCursor(streamKey, page, data.nextCursor)
        return MangasPage(
            mangas = data.items.map { it.toSManga(config) },
            hasNextPage = !data.nextCursor.isNullOrBlank(),
        )
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val config = currentConfig()
        val streamKey = "latest|${config.apiBaseUrl}"
        val cursor = lookupCursorForPage(streamKey, page)
            ?: if (page > 1) return MangasPage(emptyList(), false) else null

        val url = NeoSekaiApi.buildLatestUrl(config, cursor)
        val data = fetchApi<WorkListData>(url, config)

        storeNextCursor(streamKey, page, data.nextCursor)
        return MangasPage(
            mangas = data.items.map { it.toSManga(config) },
            hasNextPage = !data.nextCursor.isNullOrBlank(),
        )
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage {
        val config = currentConfig()

        // Support direct lookup via "id:246790" or pasting a NeoSekai manga URL
        val directWorkId = NeoSekaiApi.extractDirectWorkId(query)
        if (directWorkId != null) {
            val detail = fetchApi<WorkDetailDto>(
                NeoSekaiApi.buildWorkDetailUrl(config, directWorkId),
                config,
            )
            return MangasPage(
                mangas = listOf(detail.toSManga(config)),
                hasNextPage = false,
            )
        }

        val filterState = NeoSekaiFilters.extractState(filters)

        // Rankings endpoint returns up to 100 items in a single unpaginated response
        if (filterState.mode == SearchFilterState.MODE_RANKING) {
            val url = NeoSekaiApi.buildRankingsUrl(config, filterState)
            val data = fetchApi<RankingListData>(url, config)
            return MangasPage(
                mangas = data.items.map { it.work.toSManga(config) },
                hasNextPage = false,
            )
        }

        val includeTagIds = resolveTagIds(filterState.includeTags, config)
        val excludeTagIds = resolveTagIds(filterState.excludeTags, config)

        val streamKey = "search|${config.apiBaseUrl}|${query.trim()}|$filterState|$includeTagIds|$excludeTagIds"
        val cursor = lookupCursorForPage(streamKey, page)
            ?: if (page > 1) return MangasPage(emptyList(), false) else null

        val url = NeoSekaiApi.buildSearchOrFilterUrl(
            config = config,
            query = query,
            filterState = filterState,
            cursor = cursor,
            includeTagIds = includeTagIds,
            excludeTagIds = excludeTagIds,
        )
        val data = fetchApi<WorkListData>(url, config)

        storeNextCursor(streamKey, page, data.nextCursor)
        return MangasPage(
            mangas = data.items.map { it.toSManga(config) },
            hasNextPage = !data.nextCursor.isNullOrBlank(),
        )
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val config = currentConfig()
        val workId = NeoSekaiApi.extractWorkIdFromMangaUrl(manga.url)

        val updatedManga = if (fetchDetails) {
            val detail = fetchApi<WorkDetailDto>(
                NeoSekaiApi.buildWorkDetailUrl(config, workId),
                config,
            )
            detail.toSManga(config)
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            val units = fetchApi<UnitListData>(
                NeoSekaiApi.buildWorkUnitsUrl(config, workId),
                config,
            ).items
            val totalUnits = units.size
            // API returns ascending (sort 0 -> N); Mihon expects newest-first (descending)
            units.sortedByDescending { it.sort }.map { unit ->
                SChapter.create().apply {
                    url = NeoSekaiApi.chapterPath(workId, unit.id)
                    name = NeoSekaiApi.formatChapterName(unit, totalUnits)
                    chapter_number = (unit.sort + 1).toFloat()
                    date_upload = NeoSekaiApi.parseIsoDateToEpochMillis(unit.publishedAt)
                }
            }
        } else {
            chapters
        }

        return SMangaUpdate(updatedManga, updatedChapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val config = currentConfig()
        val unitId = NeoSekaiApi.extractUnitIdFromChapterUrl(chapter.url)

        val allItems = mutableListOf<UnitItemDto>()
        var start = 0

        while (true) {
            val url = NeoSekaiApi.buildUnitItemsUrl(
                config = config,
                unitId = unitId,
                start = start,
                limit = NeoSekaiApi.DEFAULT_ITEMS_LIMIT,
            )
            val pageData = fetchApi<UnitItemsData>(url, config)
            allItems += pageData.items

            val next = pageData.nextStart
            if (next == null || next <= start || pageData.items.isEmpty()) {
                break
            }
            start = next
        }

        val imageItems = allItems
            .filter { it.kind == "image" && it.image != null }
            .sortedBy { it.index }

        if (imageItems.isEmpty()) {
            throw IOException("未找到可阅读的漫画图片页面")
        }

        // Check for login-restricted pages early so user receives a clear action message
        if (imageItems.any { it.image?.restricted == "login_required" }) {
            throw IOException(
                if (config.hasToken) {
                    "当前 API Token 缺少「浏览」权限或已失效，请在插件设置中更新"
                } else {
                    "该章节需要登录才能阅读，请在插件设置中填写 API Token 或在 WebView 中登录"
                },
            )
        }

        // Recover any temporarily empty image URLs (e.g. media node restart) via POST /media/urls
        val missingUids = imageItems
            .mapNotNull { it.image }
            .filter { MediaFallbackRegistry.selectImageFile(it, config.imageQuality) == null && it.uid.isNotBlank() }
            .map { it.uid }
            .distinct()

        val recoveredMap = if (missingUids.isNotEmpty()) {
            recoverMediaUrls(missingUids, config)
        } else {
            emptyMap()
        }

        val pages = imageItems.mapIndexedNotNull { idx, item ->
            val rawImage = item.image ?: return@mapIndexedNotNull null
            val effectiveImage = if (MediaFallbackRegistry.selectImageFile(rawImage, config.imageQuality) != null) {
                rawImage
            } else {
                recoveredMap[rawImage.uid] ?: rawImage
            }
            val imageUrl = mediaRegistry.selectAndRegister(effectiveImage, config.imageQuality)
                ?: return@mapIndexedNotNull null

            Page(index = idx, url = "", imageUrl = imageUrl)
        }

        if (pages.isEmpty()) {
            throw IOException("图床暂未返回有效图片地址，请稍后重试")
        }

        return pages
    }

    private fun lookupCursorForPage(streamKey: String, page: Int): String? {
        if (page <= 1) return null
        return synchronized(cursorLock) {
            cursorCache["$streamKey|p=$page"]
        }
    }

    private fun storeNextCursor(streamKey: String, currentPage: Int, nextCursor: String?) {
        val nextKey = "$streamKey|p=${currentPage + 1}"
        synchronized(cursorLock) {
            if (nextCursor.isNullOrBlank()) {
                cursorCache.remove(nextKey)
            } else {
                cursorCache[nextKey] = nextCursor
            }
        }
    }

    private suspend fun resolveTagIds(rawInput: String, config: NeoSekaiConfig): List<Long> {
        val tokens = NeoSekaiApi.parseTagTokens(rawInput)
        if (tokens.isEmpty()) return emptyList()

        return tokens.map { token ->
            token.directId?.let { return@map it }

            val cacheKey = "${config.apiBaseUrl}|${token.cacheKey}"
            synchronized(tagCacheLock) {
                tagIdCache[cacheKey]
            }?.let { return@map it }

            val resolvedId = resolveTagIdFromApi(token, config)
                ?: throw IOException("未找到标签「${token.raw}」，请检查拼写或加上命名空间（如 female:黑丝）")

            synchronized(tagCacheLock) {
                tagIdCache[cacheKey] = resolvedId
            }
            resolvedId
        }.distinct()
    }

    private suspend fun resolveTagIdFromApi(token: ParsedTagToken, config: NeoSekaiConfig): Long? {
        if (!token.namespace.isNullOrBlank()) {
            val lookupResult = runCatching {
                fetchApi<TagLookupData>(
                    NeoSekaiApi.buildTagLookupUrl(config, token.namespace, token.name),
                    config,
                )
            }
            lookupResult.getOrNull()?.let { return it.id }

            val err = lookupResult.exceptionOrNull()
            if (err is NeoSekaiApiException && err.code != 10004) {
                throw err
            }
        }

        val searchData = fetchApi<TagSearchData>(
            NeoSekaiApi.buildTagSearchUrl(
                config = config,
                query = token.name,
                namespace = token.namespace,
            ),
            config,
        )
        return NeoSekaiApi.pickBestTagMatch(searchData.items, token.name, token.namespace)?.id
    }

    private suspend fun recoverMediaUrls(
        uids: List<String>,
        config: NeoSekaiConfig,
    ): Map<String, MediaImageDto> {
        val recovered = mutableMapOf<String, MediaImageDto>()
        val endpoint = NeoSekaiApi.buildMediaUrlsEndpoint(config)

        uids.chunked(100).forEach { chunk ->
            val payload = NeoSekaiApi.json.encodeToString(MediaUrlsRequest(uids = chunk))
            val request = POST(
                url = endpoint.toString(),
                headers = headers,
                body = payload.toRequestBody(JSON_MEDIA_TYPE),
            )
            runCatching {
                client.newCall(request).await().use { response ->
                    if (response.isSuccessful) {
                        recovered += NeoSekaiApi.parseMediaUrlsResponse(
                            body = response.body.string(),
                            hasToken = config.hasToken,
                        )
                    }
                }
            }
        }
        return recovered
    }

    private suspend inline fun <reified T> fetchApi(url: HttpUrl, config: NeoSekaiConfig): T {
        val request = GET(url, headers)
        return client.newCall(request).await().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                if (body.isNotBlank()) {
                    throw NeoSekaiApi.buildApiExceptionOrFallback(
                        body = body,
                        hasToken = config.hasToken,
                        cause = IOException("HTTP ${response.code}"),
                    )
                }
                throw IOException("网络请求失败（HTTP ${response.code}）")
            }
            NeoSekaiApi.parseEnvelope(body, config.hasToken)
        }
    }

    private fun WorkListItemDto.toSManga(config: NeoSekaiConfig): SManga = SManga.create().apply {
        url = NeoSekaiApi.mangaPath(id)
        title = this@toSManga.title.ifBlank { "#$id" }
        thumbnail_url = mediaRegistry.selectAndRegister(cover, config.coverQuality)
        val (authorStr, artistStr) = NeoSekaiApi.formatAuthorsAndArtists(creators)
        author = authorStr
        artist = artistStr
        status = NeoSekaiApi.mapSerialStatus(serialStatus)
    }

    private fun WorkDetailDto.toSManga(config: NeoSekaiConfig): SManga = SManga.create().apply {
        url = NeoSekaiApi.mangaPath(id)
        title = this@toSManga.title.ifBlank { "#$id" }
        thumbnail_url = mediaRegistry.selectAndRegister(cover, config.coverQuality)
        val (authorStr, artistStr) = NeoSekaiApi.formatAuthorsAndArtists(creators)
        author = authorStr
        artist = artistStr
        status = NeoSekaiApi.mapSerialStatus(serialStatus)
        update_strategy = if (NeoSekaiApi.shouldFetchOnce(this@toSManga)) {
            UpdateStrategy.ONLY_FETCH_ONCE
        } else {
            UpdateStrategy.ALWAYS_UPDATE
        }
        genre = NeoSekaiApi.formatGenres(this@toSManga, config.tagFormat).joinToString(", ")
        description = NeoSekaiApi.formatDescription(this@toSManga)
        initialized = true
    }

    companion object {
        private const val MAX_CURSOR_CACHE_ENTRIES = 64
        private const val MAX_TAG_CACHE_ENTRIES = 256
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
