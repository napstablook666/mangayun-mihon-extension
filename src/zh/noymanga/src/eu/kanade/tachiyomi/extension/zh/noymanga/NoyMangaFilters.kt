package eu.kanade.tachiyomi.extension.zh.noymanga

import eu.kanade.tachiyomi.source.model.Filter

internal abstract class NoyMangaSelect(name: String, private vararg val options: Pair<String, String>) : Filter.Select<String>(name, options.map { it.first }.toTypedArray()) {
    val value: String get() = options[state].second
}

internal class CompletionFilter :
    NoyMangaSelect(
        "完结状态",
        "全部" to "",
        "连载中" to "false",
        "已完结" to "true",
    )

internal class BrowseSortFilter :
    NoyMangaSelect(
        "浏览排序",
        "最多浏览" to "views",
        "最新更新" to "new",
        "最多收藏" to "favorites",
        "最高评分" to "rating",
    )

internal class SearchModeFilter :
    NoyMangaSelect(
        "搜索方式",
        "名称" to "default",
        "标签" to "tag",
        "作者" to "author",
    )

internal class SearchSortFilter :
    NoyMangaSelect(
        "搜索排序",
        "默认" to "",
        "最多浏览" to "views",
        "最多收藏" to "favorites",
        "最高评分" to "rating",
    )
