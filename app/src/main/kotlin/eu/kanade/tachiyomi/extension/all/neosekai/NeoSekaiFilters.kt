package eu.kanade.tachiyomi.extension.all.neosekai

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

data class SearchFilterState(
    val mode: String = MODE_LIST,
    val rankingMetric: String = "views",
    val rankingPeriod: String = "day",
    val includeTags: String = "",
    val excludeTags: String = "",
    val sort: String? = null,
    val categoryId: Int? = null,
    val ratings: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val translationStatus: String? = null,
    val serialStatus: String? = null,
) {
    companion object {
        const val MODE_LIST = "list"
        const val MODE_RANKING = "ranking"
    }
}

object NeoSekaiFilters {

    private class NamedOption(val label: String, val value: String?) {
        override fun toString(): String = label
    }

    private class ModeFilter : Filter.Select<NamedOption>(
        name = "浏览模式",
        values = arrayOf(
            NamedOption("普通列表 / 搜索", SearchFilterState.MODE_LIST),
            NamedOption("排行榜（忽略关键词、标签与排序）", SearchFilterState.MODE_RANKING),
        ),
    )

    private class RankingMetricFilter : Filter.Select<NamedOption>(
        name = "榜单指标",
        values = arrayOf(
            NamedOption("浏览量", "views"),
            NamedOption("收藏数", "favorites"),
            NamedOption("点赞数", "likes"),
        ),
    )

    private class RankingPeriodFilter : Filter.Select<NamedOption>(
        name = "榜单周期",
        values = arrayOf(
            NamedOption("日榜", "day"),
            NamedOption("周榜", "week"),
            NamedOption("月榜", "month"),
            NamedOption("总榜", "all"),
        ),
    )

    private class IncludeTagsFilter : Filter.Text(
        name = "包含标签（逗号分隔，如 全彩, female:黑丝 或标签 ID）",
    )

    private class ExcludeTagsFilter : Filter.Text(
        name = "排除标签（逗号分隔，如 other:渣翻, 机翻 或标签 ID）",
    )

    private class SortFilter : Filter.Select<NamedOption>(
        name = "排序方式",
        values = arrayOf(
            NamedOption("默认（搜索按相关度 / 列表按最新）", null),
            NamedOption("最新发布", "latest"),
            NamedOption("最近更新", "updated"),
            NamedOption("热度", "hot"),
            NamedOption("发行日期", "released"),
            NamedOption("人气（浏览）", "views"),
            NamedOption("评分", "score"),
            NamedOption("收藏", "favorites"),
            NamedOption("点赞", "likes"),
            NamedOption("相关度（仅搜索有效）", "relevance"),
        ),
    )

    private class CategoryFilter : Filter.Select<NamedOption>(
        name = "作品分类",
        values = arrayOf(
            NamedOption("全部", null),
            NamedOption("同人志", "1"),
            NamedOption("商业漫画", "2"),
            NamedOption("画师 CG", "3"),
            NamedOption("游戏 CG", "4"),
            NamedOption("图集", "5"),
            NamedOption("Cosplay", "6"),
            NamedOption("欧美", "7"),
            NamedOption("韩漫", "25"),
            NamedOption("其他", "8"),
        ),
    )

    private class OptionCheckBox(name: String, val value: String) : Filter.CheckBox(name)

    private class RatingGroup : Filter.Group<OptionCheckBox>(
        name = "分级（不选则跟随站内默认过滤）",
        state = listOf(
            OptionCheckBox("全年龄", "all"),
            OptionCheckBox("R15", "r15"),
            OptionCheckBox("R18", "r18"),
            OptionCheckBox("R18G", "r18g"),
        ),
    )

    private class LanguageGroup : Filter.Group<OptionCheckBox>(
        name = "语言（不选则跟随站内默认过滤）",
        state = listOf(
            OptionCheckBox("中文", "zh"),
            OptionCheckBox("日语", "ja"),
            OptionCheckBox("英语", "en"),
            OptionCheckBox("韩语", "ko"),
            OptionCheckBox("其他", "other"),
        ),
    )

    private class TranslationStatusFilter : Filter.Select<NamedOption>(
        name = "翻译状态",
        values = arrayOf(
            NamedOption("全部", null),
            NamedOption("原版", "original"),
            NamedOption("人工翻译", "translated"),
            NamedOption("机翻", "machine"),
        ),
    )

    private class SerialStatusFilter : Filter.Select<NamedOption>(
        name = "连载状态",
        values = arrayOf(
            NamedOption("全部", null),
            NamedOption("未连载", "upcoming"),
            NamedOption("连载中", "ongoing"),
            NamedOption("已完结", "completed"),
        ),
    )

    fun createFilterList(): FilterList = FilterList(
        Filter.Header("支持高级语法：artist:画师 female:标签 -排除词 RJ01234567 或 id:作品ID"),
        ModeFilter(),
        RankingMetricFilter(),
        RankingPeriodFilter(),
        Filter.Separator(),
        IncludeTagsFilter(),
        ExcludeTagsFilter(),
        Filter.Separator(),
        SortFilter(),
        CategoryFilter(),
        TranslationStatusFilter(),
        SerialStatusFilter(),
        RatingGroup(),
        LanguageGroup(),
    )

    fun extractState(filters: FilterList): SearchFilterState {
        var mode = SearchFilterState.MODE_LIST
        var rankingMetric = "views"
        var rankingPeriod = "day"
        var includeTags = ""
        var excludeTags = ""
        var sort: String? = null
        var categoryId: Int? = null
        var ratings = emptyList<String>()
        var languages = emptyList<String>()
        var translationStatus: String? = null
        var serialStatus: String? = null

        filters.forEach { filter ->
            when (filter) {
                is ModeFilter -> mode = filter.values[filter.state].value ?: SearchFilterState.MODE_LIST
                is RankingMetricFilter -> rankingMetric = filter.values[filter.state].value ?: "views"
                is RankingPeriodFilter -> rankingPeriod = filter.values[filter.state].value ?: "day"
                is IncludeTagsFilter -> includeTags = filter.state
                is ExcludeTagsFilter -> excludeTags = filter.state
                is SortFilter -> sort = filter.values[filter.state].value
                is CategoryFilter -> categoryId = filter.values[filter.state].value?.toIntOrNull()
                is RatingGroup -> ratings = filter.state.filter { it.state }.map { it.value }
                is LanguageGroup -> languages = filter.state.filter { it.state }.map { it.value }
                is TranslationStatusFilter -> translationStatus = filter.values[filter.state].value
                is SerialStatusFilter -> serialStatus = filter.values[filter.state].value
                else -> Unit
            }
        }

        return SearchFilterState(
            mode = mode,
            rankingMetric = rankingMetric,
            rankingPeriod = rankingPeriod,
            includeTags = includeTags,
            excludeTags = excludeTags,
            sort = sort,
            categoryId = categoryId,
            ratings = ratings,
            languages = languages,
            translationStatus = translationStatus,
            serialStatus = serialStatus,
        )
    }
}
