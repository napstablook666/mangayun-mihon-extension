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
    private data class Search(val tab: String, val mangaTitle: String?, val siteIds: Set<String>?)

    private val mutex = Mutex()
    private var search: Search? = null
    private val pages = mutableListOf<MangaYunCommunityPage>()

    suspend fun getPage(page: Int, tab: String, mangaTitle: String?, siteIds: Set<String>?): MangaYunCommunityPage = mutex.withLock {
        if (page < 1 || siteIds?.isEmpty() == true) {
            return@withLock MangaYunCommunityPage(emptyList())
        }

        val currentSearch = Search(tab, mangaTitle, siteIds)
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
            // Chat posts and excluded or repeated cards must not end Mihon's pagination early.
            do {
                check(requestedCursors.add(cursor)) { "Community feed repeated pagination cursor" }
                val feed = fetchFeed(tab, mangaTitle, cursor)
                feed.items.flatMap { it.mangaCards }
                    .filter { it.title.isNotBlank() && it.detailUrl.isNotBlank() && it.siteId.isNotBlank() }
                    .filter { siteIds == null || it.siteId in siteIds }
                    .filter { seen.add(it.siteId to it.detailUrl) }
                    .mapTo(results) { it.toSearchResult() }
                cursor = feed.nextCursor?.takeIf(String::isNotBlank)
            } while (results.isEmpty() && cursor != null)
            pages.add(MangaYunCommunityPage(results, cursor))
        }

        pages[page - 1]
    }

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
}
