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
        val page = pager.getPage(1, "hot")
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
        assertEquals("one", pager.getPage(1, "hot").manga.single().title)
        val second = pager.getPage(2, "hot")
        assertEquals("two", second.manga.single().title)
        assertNull(second.nextCursor)
        assertEquals(second, pager.getPage(2, "hot"))
        assertTrue(pager.getPage(3, "hot").manga.isEmpty())
        assertEquals(listOf(null, "duplicate", "next"), calls)
    }

    @Test
    fun `empty posts do not hide later matching cards`() = runBlocking {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val pager = MangaYunCommunityPager { tab, title, cursor ->
            calls.add(Triple(tab, title, cursor))
            when (cursor) {
                null -> feed(nextCursor = "empty")
                "empty" -> feed(card("found"), nextCursor = " ")
                else -> error("Unexpected cursor: $cursor")
            }
        }
        val result = pager.getPage(1, "review", "漫画 & 标题")
        assertEquals("found", result.manga.single().title)
        assertNull(result.manga.single().description)
        assertNull(result.nextCursor)
        assertEquals(listOf(null, "empty"), calls.map { it.third })
        assertTrue(calls.all { it.first == "review" && it.second == "漫画 & 标题" })
    }

    @Test
    fun `invalid page avoids network requests`() = runBlocking {
        val pager = MangaYunCommunityPager { _, _, _ -> error("No request expected") }
        assertTrue(pager.getPage(0, "hot").manga.isEmpty())
    }

    @Test
    fun `tab and query changes rebuild the cursor chain`() = runBlocking {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val pager = MangaYunCommunityPager { tab, title, cursor ->
            calls.add(Triple(tab, title, cursor))
            if (cursor == null) feed(card("one"), nextCursor = "next") else feed(card("two"))
        }
        pager.getPage(1, "hot")
        pager.getPage(2, "latest")
        pager.getPage(2, "latest", "query")
        pager.getPage(2, "latest", "query")
        assertEquals(5, calls.size)
        assertEquals(listOf(null, null, "next", null, "next"), calls.map { it.third })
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
        pager.getPage(1, "featured")
        pager.getPage(2, "featured")
        assertEquals("one", pager.getPage(1, "featured").manga.single().title)
        assertEquals("two", pager.getPage(2, "featured").manga.single().title)
        assertEquals(2, generation)
    }

    @Test(timeout = 1_000)
    fun `repeated empty cursor chain fails instead of looping`() = runBlocking {
        val calls = mutableListOf<String?>()
        val pager = MangaYunCommunityPager { _, _, cursor ->
            calls.add(cursor)
            feed(nextCursor = "same")
        }
        val failure = runCatching { pager.getPage(1, "hot") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(listOf(null, "same"), calls)
    }

    @Test
    fun `restricted search skips unrelated cards and preserves distinct sources`() = runBlocking {
        val calls = mutableListOf<String?>()
        val exact = card("A 漫画")
        val results = searchCommunityTitles(" a漫画 ") { title, cursor ->
            assertEquals("a漫画", title)
            calls.add(cursor)
            when (cursor) {
                null -> feed(card("其他"), exact.copy(siteId = ""), nextCursor = "opaque")
                "opaque" -> feed(card("A漫画外传"), exact, exact, exact.copy(siteId = "other"), card("无关"), nextCursor = "unused")
                else -> error("Unexpected cursor: $cursor")
            }
        }
        assertEquals(listOf(null, "opaque"), calls)
        assertEquals(listOf("A 漫画", "A 漫画", "A漫画外传"), results.map { it.title })
        assertEquals(listOf("site", "other", "site"), results.map { it.siteId })
        assertEquals(exact.detailUrl, results.first().detailUrl)
    }

    @Test
    fun `restricted search reports 403 on no match and bounds cursor requests`() = runBlocking {
        for (expectedCalls in 1..3) {
            var calls = 0
            val failure = runCatching {
                searchCommunityTitles("漫画") { _, _ ->
                    calls++
                    val next = when (expectedCalls) {
                        1 -> " "
                        2 -> "same"
                        else -> "next-$calls"
                    }
                    feed(card("无关"), nextCursor = next)
                }
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException && failure.message.orEmpty().contains("403"))
            assertEquals(expectedCalls, calls)
        }
    }

    @Test
    fun `blank fallback does not request unfiltered feed`() = runBlocking {
        val results = searchCommunityTitles("  ") { _, _ -> error("No request expected") }
        assertTrue(results.isEmpty())
    }

    private fun card(title: String) = MangaYunCommunityCard(title = title, siteId = "site", detailUrl = "https://example.com/$title")

    private fun feed(vararg cards: MangaYunCommunityCard, nextCursor: String? = null) = MangaYunCommunityFeedResponse(
        ok = true,
        items = listOf(MangaYunCommunityPost(cards.toList())),
        nextCursor = nextCursor,
    )
}
