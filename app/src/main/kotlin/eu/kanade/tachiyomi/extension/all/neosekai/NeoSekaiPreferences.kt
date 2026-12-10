package eu.kanade.tachiyomi.extension.all.neosekai

import android.content.SharedPreferences
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat

data class NeoSekaiConfig(
    val apiBaseUrl: String = DEFAULT_MAIN_API_URL,
    val webBaseUrl: String = DEFAULT_WEB_BASE_URL,
    val apiToken: String = "",
    val imageQuality: String = MediaFallbackRegistry.QUALITY_ORIGINAL,
    val coverQuality: String = MediaFallbackRegistry.QUALITY_MEDIUM,
    val titlePreference: String = TITLE_PREF_ZH,
    val disableDefaultFilter: Boolean = false,
    val defaultLanguages: Set<String> = emptySet(),
    val tagFormat: String = TAG_FORMAT_NAMESPACED,
    val popularSort: String = "hot",
) {
    val hasToken: Boolean get() = apiToken.isNotBlank()

    companion object {
        const val DEFAULT_WEB_BASE_URL = "https://neosek.ai"
        const val DEFAULT_MAIN_API_URL = "https://neosek.ai/api/v1"
        const val OFFICIAL_API_URL = "https://api.neosek.ai/api/v1"

        const val TITLE_PREF_ZH = "zh"
        const val TITLE_PREF_ORIGINAL = "original"
        const val TITLE_PREF_DEFAULT = "default"

        const val TAG_FORMAT_NAMESPACED = "namespaced"
        const val TAG_FORMAT_PLAIN = "plain"
    }
}

object NeoSekaiPreferences {
    const val KEY_API_TOKEN = "pref_api_token"
    const val KEY_API_LINE = "pref_api_line"
    const val KEY_CUSTOM_API_URL = "pref_custom_api_url"
    const val KEY_IMAGE_QUALITY = "pref_image_quality"
    const val KEY_COVER_QUALITY = "pref_cover_quality"
    const val KEY_TITLE_PREFERENCE = "pref_title_preference"
    const val KEY_DISABLE_DEFAULT_FILTER = "pref_disable_default_filter"
    const val KEY_DEFAULT_LANGUAGES = "pref_default_languages"
    const val KEY_TAG_FORMAT = "pref_tag_format"
    const val KEY_POPULAR_SORT = "pref_popular_sort"

    private const val LINE_MAIN = "main"
    private const val LINE_OFFICIAL_API = "api"
    private const val LINE_CUSTOM = "custom"

    fun readConfig(prefs: SharedPreferences): NeoSekaiConfig {
        val token = prefs.getString(KEY_API_TOKEN, "").orEmpty().trim()
        val line = prefs.getString(KEY_API_LINE, LINE_MAIN) ?: LINE_MAIN
        val customUrl = prefs.getString(KEY_CUSTOM_API_URL, "").orEmpty().trim().trimEnd('/')

        val normalizedCustomUrl = customUrl
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?.let { raw ->
                val withoutScheme = raw.substringAfter("://")
                if (!withoutScheme.contains("/")) "$raw/api/v1" else raw
            }

        val apiBaseUrl = when (line) {
            LINE_OFFICIAL_API -> NeoSekaiConfig.OFFICIAL_API_URL
            LINE_CUSTOM -> normalizedCustomUrl ?: NeoSekaiConfig.DEFAULT_MAIN_API_URL
            else -> NeoSekaiConfig.DEFAULT_MAIN_API_URL
        }

        return NeoSekaiConfig(
            apiBaseUrl = apiBaseUrl,
            webBaseUrl = NeoSekaiConfig.DEFAULT_WEB_BASE_URL,
            apiToken = token,
            imageQuality = prefs.getString(KEY_IMAGE_QUALITY, MediaFallbackRegistry.QUALITY_ORIGINAL)
                ?: MediaFallbackRegistry.QUALITY_ORIGINAL,
            coverQuality = prefs.getString(KEY_COVER_QUALITY, MediaFallbackRegistry.QUALITY_MEDIUM)
                ?: MediaFallbackRegistry.QUALITY_MEDIUM,
            titlePreference = prefs.getString(KEY_TITLE_PREFERENCE, NeoSekaiConfig.TITLE_PREF_ZH)
                ?: NeoSekaiConfig.TITLE_PREF_ZH,
            disableDefaultFilter = prefs.getBoolean(KEY_DISABLE_DEFAULT_FILTER, false),
            defaultLanguages = prefs.getStringSet(KEY_DEFAULT_LANGUAGES, emptySet()).orEmpty(),
            tagFormat = prefs.getString(KEY_TAG_FORMAT, NeoSekaiConfig.TAG_FORMAT_NAMESPACED)
                ?: NeoSekaiConfig.TAG_FORMAT_NAMESPACED,
            popularSort = prefs.getString(KEY_POPULAR_SORT, "hot") ?: "hot",
        )
    }

    fun setupPreferenceScreen(screen: PreferenceScreen, prefs: SharedPreferences) {
        val context = screen.context

        EditTextPreference(context).apply {
            key = KEY_API_TOKEN
            title = "API Token（推荐登录方式）"
            dialogTitle = "填写 NeoSekai API Token"
            dialogMessage = "前往 https://neosek.ai/me/api-tokens 创建勾选「浏览」权限的 acgp_... 令牌并粘贴。\n\n留空时将自动使用游客模式；若走主站线路且已在 WebView 中登录，则自动复用 WebView Cookie。"
            setDefaultValue("")
            summary = formatTokenSummary(prefs.getString(KEY_API_TOKEN, "").orEmpty())
            setOnPreferenceChangeListener { pref, newValue ->
                val token = (newValue as? String).orEmpty().trim()
                pref.summary = formatTokenSummary(token)
                true
            }
        }.let(screen::addPreference)

        SwitchPreferenceCompat(context).apply {
            key = KEY_DISABLE_DEFAULT_FILTER
            title = "关闭默认内容过滤（filter=off）"
            summary = "需已登录（API Token 或 WebView Cookie）才生效，开启后列表与搜索将展示全部内容（含 R18G 及默认隐藏标签）"
            setDefaultValue(false)
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_IMAGE_QUALITY
            title = "阅读图片画质"
            entries = arrayOf("原图（Original，最清晰）", "大图（Large）", "中图（Medium，省流）")
            entryValues = arrayOf(
                MediaFallbackRegistry.QUALITY_ORIGINAL,
                MediaFallbackRegistry.QUALITY_LARGE,
                MediaFallbackRegistry.QUALITY_MEDIUM,
            )
            setDefaultValue(MediaFallbackRegistry.QUALITY_ORIGINAL)
            summary = "%s"
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_COVER_QUALITY
            title = "列表封面画质"
            entries = arrayOf("中图（Medium，推荐）", "大图（Large）", "缩略图（Thumb，极省流）")
            entryValues = arrayOf(
                MediaFallbackRegistry.QUALITY_MEDIUM,
                MediaFallbackRegistry.QUALITY_LARGE,
                MediaFallbackRegistry.QUALITY_THUMB,
            )
            setDefaultValue(MediaFallbackRegistry.QUALITY_MEDIUM)
            summary = "%s"
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_POPULAR_SORT
            title = "「热门」列表排序方式"
            entries = arrayOf("热度（hot）", "人气 / 浏览（views）", "收藏数（favorites）", "评分（score）")
            entryValues = arrayOf("hot", "views", "favorites", "score")
            setDefaultValue("hot")
            summary = "%s"
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_TITLE_PREFERENCE
            title = "标题显示偏好"
            entries = arrayOf("优先中文译名", "优先原始标题", "跟随站点默认")
            entryValues = arrayOf(
                NeoSekaiConfig.TITLE_PREF_ZH,
                NeoSekaiConfig.TITLE_PREF_ORIGINAL,
                NeoSekaiConfig.TITLE_PREF_DEFAULT,
            )
            setDefaultValue(NeoSekaiConfig.TITLE_PREF_ZH)
            summary = "%s"
        }.let(screen::addPreference)

        MultiSelectListPreference(context).apply {
            key = KEY_DEFAULT_LANGUAGES
            title = "默认语言筛选"
            summary = "筛选面板未手动勾选语言时生效，全不选表示显示全部语言"
            entries = arrayOf("中文 (zh)", "日语 (ja)", "英语 (en)", "韩语 (ko)", "其他 (other)")
            entryValues = arrayOf("zh", "ja", "en", "ko", "other")
            setDefaultValue(emptySet<String>())
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_TAG_FORMAT
            title = "标签显示格式"
            entries = arrayOf("带命名空间（如 female:xxx，点击搜索更精准）", "仅标签名（如 xxx，显示更简洁）")
            entryValues = arrayOf(
                NeoSekaiConfig.TAG_FORMAT_NAMESPACED,
                NeoSekaiConfig.TAG_FORMAT_PLAIN,
            )
            setDefaultValue(NeoSekaiConfig.TAG_FORMAT_NAMESPACED)
            summary = "%s"
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_API_LINE
            title = "API 线路"
            entries = arrayOf(
                "主站线路（neosek.ai/api/v1，兼容 WebView 登录）",
                "官方独立 API（api.neosek.ai/api/v1，推荐配合 Token）",
                "自定义 API 地址",
            )
            entryValues = arrayOf(LINE_MAIN, LINE_OFFICIAL_API, LINE_CUSTOM)
            setDefaultValue(LINE_MAIN)
            summary = "%s"
        }.let(screen::addPreference)

        EditTextPreference(context).apply {
            key = KEY_CUSTOM_API_URL
            title = "自定义 API 地址"
            dialogTitle = "输入自定义 API 基址"
            dialogMessage = "需将上方「API 线路」切换为「自定义 API 地址」后生效，例如：https://api.neosek.ai/api/v1"
            setDefaultValue(NeoSekaiConfig.OFFICIAL_API_URL)
            summary = prefs.getString(KEY_CUSTOM_API_URL, NeoSekaiConfig.OFFICIAL_API_URL)
            setOnPreferenceChangeListener { pref, newValue ->
                val value = (newValue as? String).orEmpty().trim().trimEnd('/')
                pref.summary = value.ifBlank { NeoSekaiConfig.OFFICIAL_API_URL }
                true
            }
        }.let(screen::addPreference)
    }

    private fun formatTokenSummary(token: String): String {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            return "未设置（当前为游客或 WebView Cookie 模式）"
        }
        val prefix = trimmed.take(9)
        return "已设置（${prefix}***）"
    }
}
