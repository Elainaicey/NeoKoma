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

    override val baseUrl: String = NeoSekaiConfig.DEFAULT_WEB_BASE_URL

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

    // Cursor caches keyed by feed stream to bridge Mihon's 1-based page index to API cursor pagination
    private val cursorLock = Any()
    private var popularNextCursor: String? = null
    private var latestNextCursor: String? = null
    private var searchNextCursor: String? = null
    private var lastSearchSignature: String? = null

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
        val cursor = synchronized(cursorLock) {
            if (page <= 1) {
                popularNextCursor = null
                null
            } else {
                popularNextCursor ?: return MangasPage(emptyList(), false)
            }
        }

        val url = NeoSekaiApi.buildPopularUrl(config, cursor)
        val data = fetchApi<WorkListData>(url, config)

        synchronized(cursorLock) {
            popularNextCursor = data.nextCursor
        }
        return MangasPage(
            mangas = data.items.map { it.toSManga(config) },
            hasNextPage = !data.nextCursor.isNullOrBlank(),
        )
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val config = currentConfig()
        val cursor = synchronized(cursorLock) {
            if (page <= 1) {
                latestNextCursor = null
                null
            } else {
                latestNextCursor ?: return MangasPage(emptyList(), false)
            }
        }

        val url = NeoSekaiApi.buildLatestUrl(config, cursor)
        val data = fetchApi<WorkListData>(url, config)

        synchronized(cursorLock) {
            latestNextCursor = data.nextCursor
        }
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

        val signature = "${query.trim()}|$filterState|${config.defaultLanguages}|${config.disableDefaultFilter}"
        val cursor = synchronized(cursorLock) {
            if (page <= 1 || signature != lastSearchSignature) {
                lastSearchSignature = signature
                searchNextCursor = null
                null
            } else {
                searchNextCursor ?: return MangasPage(emptyList(), false)
            }
        }

        val url = NeoSekaiApi.buildSearchOrFilterUrl(config, query, filterState, cursor)
        val data = fetchApi<WorkListData>(url, config)

        synchronized(cursorLock) {
            searchNextCursor = data.nextCursor
        }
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
        title = NeoSekaiApi.resolvePreferredTitle(
            defaultTitle = this@toSManga.title.ifBlank { "#$id" },
            titles = titles,
            preference = config.titlePreference,
        )
        thumbnail_url = mediaRegistry.selectAndRegister(cover, config.coverQuality)
        val (authorStr, artistStr) = NeoSekaiApi.formatAuthorsAndArtists(creators)
        author = authorStr
        artist = artistStr
        status = NeoSekaiApi.mapSerialStatus(serialStatus)
        genre = NeoSekaiApi.formatGenres(this@toSManga, config.tagFormat).joinToString(", ")
        description = NeoSekaiApi.formatDescription(this@toSManga)
        initialized = true
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
