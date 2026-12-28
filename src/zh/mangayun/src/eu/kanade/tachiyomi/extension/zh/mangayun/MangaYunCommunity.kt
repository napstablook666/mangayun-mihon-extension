package eu.kanade.tachiyomi.extension.zh.mangayun

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class MangaYunCommunityPage(
    val manga: List<MangaYunSearch>,
    val nextCursor: String? = null,
)

internal class MangaYunCommunityPager(
    private val fetchFeed: suspend (String, String?, String?) -> MangaYunCommunityFeedResponse,
) {
    private data class Search(val tab: String, val mangaTitle: String?)

    private val mutex = Mutex()
    private var search: Search? = null
    private val pages = mutableListOf<MangaYunCommunityPage>()

    suspend fun getPage(page: Int, tab: String, mangaTitle: String? = null): MangaYunCommunityPage = mutex.withLock {
        if (page < 1) {
            return@withLock MangaYunCommunityPage(emptyList())
        }

        val currentSearch = Search(tab, mangaTitle)
        if (page == 1 || search != currentSearch) {
            search = currentSearch
            pages.clear()
        }

        while (pages.size < page) {
            var cursor = pages.lastOrNull()?.nextCursor
            if (pages.isNotEmpty() && cursor == null) {
                return@withLock MangaYunCommunityPage(emptyList())
            }

            val seen = pages.flatMap { it.manga }.map { it.siteId to it.detailUrl }.toMutableSet()
            val results = mutableListOf<MangaYunSearch>()
            val requestedCursors = mutableSetOf<String?>()
            // Chat posts and repeated cards must not end Mihon's pagination early.
            do {
                check(requestedCursors.add(cursor)) { "Community feed repeated pagination cursor" }
                val feed = fetchFeed(tab, mangaTitle, cursor)
                feed.validCards()
                    .filter { seen.add(it.siteId to it.detailUrl) }
                    .mapTo(results) { it.toSearchResult() }
                cursor = feed.nextCursor?.takeIf(String::isNotBlank)
            } while (results.isEmpty() && cursor != null)
            pages.add(MangaYunCommunityPage(results, cursor))
        }

        pages[page - 1]
    }
}

internal fun String.normalizeSearchText(): String = lowercase().filterNot { it.isWhitespace() }

// A title query matches whole posts. Only return matching cards, not the rest of a list.
internal suspend fun searchCommunityTitles(
    keyword: String,
    fetchFeed: suspend (String, String?) -> MangaYunCommunityFeedResponse,
): List<MangaYunSearch> {
    val title = keyword.trim()
    val normalized = title.normalizeSearchText()
    if (normalized.isEmpty()) return emptyList()

    val cursors = mutableSetOf<String?>()
    var cursor: String? = null
    // Search is single-page in Mihon. Bound the extra requests even for broad queries.
    while (cursors.size < 3 && cursors.add(cursor)) {
        val feed = fetchFeed(title, cursor)
        val matches = feed.validCards()
            .filter { it.title.normalizeSearchText().contains(normalized) }
            .distinctBy { it.siteId to it.detailUrl }
            .sortedBy { it.title.normalizeSearchText().length }
            .map { it.toSearchResult() }
            .toList()
        if (matches.isNotEmpty()) return matches
        cursor = feed.nextCursor?.takeIf(String::isNotBlank) ?: break
    }
    throw java.io.IOException("云漫全站搜索受限（HTTP 403），漫圈未找到匹配书名，请在网页端搜索")
}

private fun MangaYunCommunityFeedResponse.validCards() = items.asSequence()
    .flatMap { it.mangaCards }
    .filter { it.title.isNotBlank() && it.detailUrl.isNotBlank() && it.siteId.isNotBlank() }

private fun MangaYunCommunityCard.toSearchResult() = MangaYunSearch(
    title = title,
    detailUrl = detailUrl,
    coverUrl = coverUrl,
    description = listOfNotNull(vibeTag, oneLiner)
        .map { it.trim() }
        .filter(String::isNotEmpty)
        .joinToString(" · ")
        .ifEmpty { null },
    siteId = siteId,
    siteName = siteName,
)
