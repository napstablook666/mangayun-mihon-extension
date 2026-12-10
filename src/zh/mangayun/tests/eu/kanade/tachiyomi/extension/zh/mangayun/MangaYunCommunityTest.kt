package eu.kanade.tachiyomi.extension.zh.mangayun

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaYunCommunityTest {
    @Test
    fun `feed decodes public response and ignores unrelated post metadata`() {
        val feed = Json { ignoreUnknownKeys = true }.decodeFromString<MangaYunCommunityFeedResponse>(
            """{"ok":true,"items":[{"id":"post","mangaCards":[{"title":"漫画","siteId":"site","detailUrl":"https://example.com/comic#mid=id","rating":5}]},{"id":"chat"}],"nextCursor":"0|12.3|post"}""",
        )
        assertTrue(feed.ok)
        assertEquals("0|12.3|post", feed.nextCursor)
        assertEquals("https://example.com/comic#mid=id", feed.items.first().mangaCards.single().detailUrl)
        assertTrue(feed.items.last().mangaCards.isEmpty())
    }

    @Test
    fun `cards retain source identity and recommendation while invalid cards are skipped`() = runBlocking {
        val card = card("one").copy(
            coverUrl = "https://example.com/cover.jpg",
            siteName = "来源",
            vibeTag = " 标签 ",
            oneLiner = " 推荐语 ",
        )
        val pager = MangaYunCommunityPager { _, _, _ ->
            feed(card, card, card.copy(siteId = "other"), card.copy(siteId = ""), card.copy(title = " "), card.copy(detailUrl = ""))
        }
        val page = pager.getPage(1, "hot", null, null)
        assertEquals(listOf("site", "other"), page.manga.map { it.siteId })
        assertEquals(card.detailUrl, page.manga.first().detailUrl)
        assertEquals(card.coverUrl, page.manga.first().coverUrl)
        assertEquals("来源", page.manga.first().siteName)
        assertEquals("标签 · 推荐语", page.manga.first().description)
        assertNull(page.nextCursor)
    }

    @Test
    fun `cursor pages skip repeated cards and cache retries`() = runBlocking {
        val calls = mutableListOf<String?>()
        val pager = MangaYunCommunityPager { _, _, cursor ->
            calls.add(cursor)
            when (cursor) {
                null -> feed(card("one"), nextCursor = "duplicate")
                "duplicate" -> feed(card("one"), nextCursor = "next")
                "next" -> feed(card("two"))
                else -> error("Unexpected cursor: $cursor")
            }
        }
        assertEquals("one", pager.getPage(1, "hot", null, null).manga.single().title)
        val second = pager.getPage(2, "hot", null, null)
        assertEquals("two", second.manga.single().title)
        assertNull(second.nextCursor)
        assertEquals(second, pager.getPage(2, "hot", null, null))
        assertTrue(pager.getPage(3, "hot", null, null).manga.isEmpty())
        assertEquals(listOf(null, "duplicate", "next"), calls)
    }

    @Test
    fun `empty posts and excluded sources do not hide later matching cards`() = runBlocking {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val pager = MangaYunCommunityPager { tab, title, cursor ->
            calls.add(Triple(tab, title, cursor))
            when (cursor) {
                null -> feed(nextCursor = "excluded")
                "excluded" -> feed(card("hidden").copy(siteId = "other"), nextCursor = "matching")
                "matching" -> feed(card("found"), nextCursor = " ")
                else -> error("Unexpected cursor: $cursor")
            }
        }
        val result = pager.getPage(1, "review", "漫画 & 标题", setOf("site"))
        assertEquals("found", result.manga.single().title)
        assertNull(result.manga.single().description)
        assertNull(result.nextCursor)
        assertEquals(listOf(null, "excluded", "matching"), calls.map { it.third })
        assertTrue(calls.all { it.first == "review" && it.second == "漫画 & 标题" })
    }

    @Test
    fun `deselecting every source or using invalid page avoids network requests`() = runBlocking {
        val pager = MangaYunCommunityPager { _, _, _ -> error("No request expected") }
        assertTrue(pager.getPage(1, "hot", null, emptySet()).manga.isEmpty())
        assertTrue(pager.getPage(0, "hot", null, null).manga.isEmpty())
    }

    @Test
    fun `tab query and site changes rebuild the cursor chain`() = runBlocking {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val pager = MangaYunCommunityPager { tab, title, cursor ->
            calls.add(Triple(tab, title, cursor))
            if (cursor == null) feed(card("one"), nextCursor = "next") else feed(card("two"))
        }
        pager.getPage(1, "hot", null, null)
        pager.getPage(2, "latest", null, null)
        pager.getPage(2, "latest", "query", null)
        pager.getPage(2, "latest", "query", setOf("site"))
        assertEquals(7, calls.size)
        assertEquals(listOf(null, null, "next", null, "next", null, "next"), calls.map { it.third })
    }

    @Test
    fun `refresh discards old cursors and previously seen cards`() = runBlocking {
        var generation = 0
        val pager = MangaYunCommunityPager { _, _, cursor ->
            if (cursor == null) {
                generation++
                feed(card("one"), nextCursor = "next-$generation")
            } else {
                assertEquals("next-$generation", cursor)
                feed(card("two"))
            }
        }
        pager.getPage(1, "featured", null, null)
        pager.getPage(2, "featured", null, null)
        assertEquals("one", pager.getPage(1, "featured", null, null).manga.single().title)
        assertEquals("two", pager.getPage(2, "featured", null, null).manga.single().title)
        assertEquals(2, generation)
    }

    @Test(timeout = 1_000)
    fun `repeated empty cursor chain fails instead of looping`() = runBlocking {
        val calls = mutableListOf<String?>()
        val pager = MangaYunCommunityPager { _, _, cursor ->
            calls.add(cursor)
            feed(nextCursor = "same")
        }
        val failure = runCatching { pager.getPage(1, "hot", null, null) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(listOf(null, "same"), calls)
    }

    private fun card(title: String) = MangaYunCommunityCard(title = title, siteId = "site", detailUrl = "https://example.com/$title")

    private fun feed(vararg cards: MangaYunCommunityCard, nextCursor: String? = null) = MangaYunCommunityFeedResponse(
        ok = true,
        items = listOf(MangaYunCommunityPost(cards.toList())),
        nextCursor = nextCursor,
    )
}
