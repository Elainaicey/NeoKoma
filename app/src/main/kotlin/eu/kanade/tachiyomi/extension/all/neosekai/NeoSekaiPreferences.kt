package eu.kanade.tachiyomi.extension.all.neosekai

import android.content.SharedPreferences
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen

data class NeoSekaiConfig(
    val webBaseUrl: String = MAIN_SITE_URL,
    val apiBaseUrl: String = "$MAIN_SITE_URL/api/v1",
    val apiToken: String = "",
    val imageQuality: String = MediaFallbackRegistry.QUALITY_ORIGINAL,
    val coverQuality: String = MediaFallbackRegistry.QUALITY_MEDIUM,
    val tagFormat: String = TAG_FORMAT_NAMESPACED,
    val popularSort: String = "hot",
) {
    val hasToken: Boolean get() = apiToken.isNotBlank()

    companion object {
        const val MAIN_SITE_URL = "https://neosek.ai"
        const val BACKUP_SITE_URL = "https://neosekai.net"

        const val TAG_FORMAT_NAMESPACED = "namespaced"
        const val TAG_FORMAT_PLAIN = "plain"
    }
}

object NeoSekaiPreferences {
    const val KEY_API_TOKEN = "pref_api_token"
    const val KEY_SITE_MIRROR = "pref_site_mirror"
    const val KEY_IMAGE_QUALITY = "pref_image_quality"
    const val KEY_COVER_QUALITY = "pref_cover_quality"
    const val KEY_TAG_FORMAT = "pref_tag_format"
    const val KEY_POPULAR_SORT = "pref_popular_sort"

    const val MIRROR_MAIN = "main"
    const val MIRROR_BACKUP = "backup"

    fun readConfig(prefs: SharedPreferences): NeoSekaiConfig {
        val token = prefs.getString(KEY_API_TOKEN, "").orEmpty().trim()
        val mirror = prefs.getString(KEY_SITE_MIRROR, MIRROR_MAIN) ?: MIRROR_MAIN
        val webBaseUrl = when (mirror) {
            MIRROR_BACKUP -> NeoSekaiConfig.BACKUP_SITE_URL
            else -> NeoSekaiConfig.MAIN_SITE_URL
        }

        return NeoSekaiConfig(
            webBaseUrl = webBaseUrl,
            apiBaseUrl = "$webBaseUrl/api/v1",
            apiToken = token,
            imageQuality = prefs.getString(KEY_IMAGE_QUALITY, MediaFallbackRegistry.QUALITY_ORIGINAL)
                ?: MediaFallbackRegistry.QUALITY_ORIGINAL,
            coverQuality = prefs.getString(KEY_COVER_QUALITY, MediaFallbackRegistry.QUALITY_MEDIUM)
                ?: MediaFallbackRegistry.QUALITY_MEDIUM,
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
            dialogMessage = "前往站点 /me/api-tokens 创建勾选「浏览」权限的 acgp_... 令牌并粘贴。\n\n留空时将自动使用游客模式；若已在 WebView 中登录当前站点线路，则自动复用 WebView Cookie。"
            setDefaultValue("")
            summary = formatTokenSummary(prefs.getString(KEY_API_TOKEN, "").orEmpty())
            setOnPreferenceChangeListener { pref, newValue ->
                val token = (newValue as? String).orEmpty().trim()
                pref.summary = formatTokenSummary(token)
                true
            }
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_SITE_MIRROR
            title = "站点线路"
            entries = arrayOf(
                "主站（neosek.ai）",
                "备用站（neosekai.net）",
            )
            entryValues = arrayOf(MIRROR_MAIN, MIRROR_BACKUP)
            setDefaultValue(MIRROR_MAIN)
            summary = "%s"
        }.let(screen::addPreference)

        ListPreference(context).apply {
            key = KEY_IMAGE_QUALITY
            title = "阅读图片画质"
            entries = arrayOf(
                "原图（原始图片，流量消耗最大）",
                "高清（宽度最高 1920 像素）",
                "省流（较小图片，节省流量）",
            )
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
            entries = arrayOf(
                "原图（原始封面，最清晰）",
                "高清（最高 1920 像素）",
                "省流（960 像素，推荐）",
            )
            entryValues = arrayOf(
                MediaFallbackRegistry.QUALITY_ORIGINAL,
                MediaFallbackRegistry.QUALITY_LARGE,
                MediaFallbackRegistry.QUALITY_MEDIUM,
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
