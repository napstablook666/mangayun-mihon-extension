package eu.kanade.tachiyomi.extension.zh.noymanga

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga

import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SOURCE1: exercises real adapter entry points over the loopback HTTP fixture. */
class NoyMangaSourceTest {

    private fun chapter(): SChapter = Proxy.newProxyInstance(
        SChapter::class.java.classLoader,
        arrayOf(SChapter::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUrl" -> "/reader/101/0"
            "getName", "getScanlator" -> ""
            "getChapter_number" -> 0f
            "getDate_upload" -> 0L
            "getMemo" -> null
            else -> null
        }
    } as SChapter
    @Test
    fun `popular and reader entry points sign once per usage window`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            server.record(today = false)
            server.sign()
            server.catalog()
            server.enqueue("""{"status":"ok","data":{"count":2}}""")
            server.catalog()
            server.enqueue("""{"status":"ok","data":{"count":2}}""")
            var clock = 1L
            val source = TestSource.create(server, enabled = true, now = { clock })

            val popular = source.getPopularManga(1)
            assertTrue(popular.mangas.isNotEmpty())
            val pages = source.getPageList(chapter())
            
            assertEquals(2, pages.size)
            assertEquals(1, server.count(NoyMangaTestServer.RECORD))
            assertEquals(1, server.count(NoyMangaTestServer.SIGN))

            clock += 1_000
            server.catalog()
            server.enqueue("""{"status":"ok","data":{"count":2}}""")
            source.getPopularManga(1)
            source.getPageList(chapter())
            assertEquals(1, server.count(NoyMangaTestServer.RECORD))
            assertEquals(1, server.count(NoyMangaTestServer.SIGN))
        }
    }

    @Test
    fun `disabled check-in skips record and sign while source operations succeed`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            server.catalog()
            server.enqueue("""{"status":"ok","data":{"count":1}}""")
            val source = TestSource.create(server, enabled = false, now = { 1L })

            assertTrue(source.getPopularManga(1).mangas.isNotEmpty())
            assertEquals(1, source.getPageList(chapter()).size)
            assertEquals(0, server.count(NoyMangaTestServer.RECORD))
            assertEquals(0, server.count(NoyMangaTestServer.SIGN))
        }
    }

    @Test
    fun `sign failure does not prevent manga or page results`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            server.record(today = false)
            server.enqueue("""{"status":"error"}""")
            server.catalog()
            server.enqueue("""{"status":"ok","data":{"count":1}}""")
            val source = TestSource.create(server, enabled = true, now = { 1L })

            assertTrue(source.getPopularManga(1).mangas.isNotEmpty())
            assertEquals(1, source.getPageList(chapter()).size)
            assertEquals(1, server.count(NoyMangaTestServer.RECORD))
            assertEquals(1, server.count(NoyMangaTestServer.SIGN))
        }
    }

    @Test
    fun `filter menu and default source entry points preserve working browsing`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            repeat(4) { server.catalog() }
            server.enqueue(SEARCH_RESULTS)
            val source = TestSource.create(server, enabled = false, now = { 1L })
            val filters = source.getFilterList()
            assertEquals(listOf("完结状态", "浏览排序", "搜索方式", "搜索排序"), filters.filterIsInstance<Filter.Select<*>>().map { it.name })
            assertTrue(source.supportsLatest)
            assertEquals("协议样本", source.getPopularManga(1).mangas.single().title)
            assertEquals("协议样本", source.getLatestUpdates(1).mangas.single().title)
            assertEquals("协议样本", source.getSearchManga(1, "", filters).mangas.single().title)
            assertEquals("协议样本", source.getSearchManga(1, " \t", FilterList()).mangas.single().title)
            assertEquals("筛选样本", source.getSearchManga(1, "关键词", FilterList()).mangas.single().title)
            assertEquals(listOf("views", "new", "views", "views"), server.requests.filter { it.path == NoyMangaTestServer.CATALOG_PATH }.map { it.form()["sort"] })
            assertEquals(
                mapOf("value" to "关键词", "mode" to "default", "sort" to "", "type" to "book", "page" to "1", "finished" to ""),
                server.requests.last().form(),
            )
            assertEquals(1, server.count(NoyMangaTestServer.LOGIN))
        }
    }

    @Test
    fun `blank search applies every catalog sort and completion on later pages`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            val source = TestSource.create(server, enabled = false, now = { 1L })
            val filters = source.getFilterList()
            val sort = filters.filterIsInstance<BrowseSortFilter>().single()
            val completion = filters.filterIsInstance<CompletionFilter>().single()
            assertEquals(listOf("最多浏览", "最新更新", "最多收藏", "最高评分"), sort.values.toList())
            assertEquals(listOf("全部", "连载中", "已完结"), completion.values.toList())
            filters.filterIsInstance<SearchModeFilter>().single().state = 2
            filters.filterIsInstance<SearchSortFilter>().single().state = 3
            listOf("views", "new", "favorites", "rating").forEachIndexed { sortIndex, sortValue ->
                sort.state = sortIndex
                listOf("", "false", "true").forEachIndexed { completionIndex, completionValue ->
                    completion.state = completionIndex
                    server.enqueue(NoyMangaTestServer.CATALOG.replace("\"len\":1", "\"len\":41"))
                    val result = source.getSearchManga(2, "", filters)
                    assertEquals("协议样本", result.mangas.single().title)
                    assertTrue(result.hasNextPage)
                    assertEquals(NoyMangaTestServer.CATALOG_PATH, server.requests.last().path)
                    assertEquals(mapOf("page" to "2", "sort" to sortValue, "finished" to completionValue), server.requests.last().form())
                }
            }
            server.enqueue(NoyMangaTestServer.CATALOG.replace("\"len\":1", "\"len\":41"))
            assertTrue(!source.getSearchManga(3, "", filters).hasNextPage)
            assertEquals(mapOf("page" to "3", "sort" to "rating", "finished" to "true"), server.requests.last().form())
            assertEquals(1, server.count(NoyMangaTestServer.LOGIN))
        }
    }

    @Test
    fun `keyword search applies every mode sort and completion and keeps manga only`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            val source = TestSource.create(server, enabled = false, now = { 1L })
            val filters = source.getFilterList()
            val mode = filters.filterIsInstance<SearchModeFilter>().single()
            val sort = filters.filterIsInstance<SearchSortFilter>().single()
            val completion = filters.filterIsInstance<CompletionFilter>().single()
            assertEquals(listOf("名称", "标签", "作者"), mode.values.toList())
            assertEquals(listOf("默认", "最多浏览", "最多收藏", "最高评分"), sort.values.toList())
            filters.filterIsInstance<BrowseSortFilter>().single().state = 1
            listOf("default", "tag", "author").forEachIndexed { modeIndex, modeValue ->
                mode.state = modeIndex
                listOf("", "views", "favorites", "rating").forEachIndexed { sortIndex, sortValue ->
                    sort.state = sortIndex
                    listOf("", "false", "true").forEachIndexed { completionIndex, completionValue ->
                        completion.state = completionIndex
                        server.enqueue(SEARCH_RESULTS)
                        val result = source.getSearchManga(2, "冒险 & 作者", filters)
                        assertEquals("筛选样本", result.mangas.single().title)
                        assertTrue(result.hasNextPage)
                        assertEquals("/api/v4/search/fetch", server.requests.last().path)
                        assertEquals(
                            mapOf("value" to "冒险 & 作者", "mode" to modeValue, "sort" to sortValue, "type" to "book", "page" to "2", "finished" to completionValue),
                            server.requests.last().form(),
                        )
                    }
                }
            }
            server.enqueue(SEARCH_RESULTS)
            assertTrue(!source.getSearchManga(3, "冒险 & 作者", filters).hasNextPage)
            assertEquals("3", server.requests.last().form()["page"])
            assertEquals(1, server.count(NoyMangaTestServer.LOGIN))
            assertEquals(0, server.count(NoyMangaTestServer.RECORD))
            assertEquals(0, server.count(NoyMangaTestServer.SIGN))
        }
    }

    @Test
    fun `resetting filters restores defaults without retaining previous selections`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            repeat(2) { server.catalog() }
            val source = TestSource.create(server, enabled = false, now = { 1L })
            val previous = source.getFilterList()
            previous.filterIsInstance<Filter.Select<*>>().forEach { it.state = it.values.lastIndex }
            source.getSearchManga(1, "", previous)
            assertEquals(mapOf("page" to "1", "sort" to "rating", "finished" to "true"), server.requests.last().form())
            val reset = source.getFilterList()
            assertTrue(reset.filterIsInstance<Filter.Select<*>>().all { it.state == 0 })
            source.getSearchManga(1, "", reset)
            assertEquals(mapOf("page" to "1", "sort" to "views", "finished" to ""), server.requests.last().form())
            assertTrue(previous.filterIsInstance<Filter.Select<*>>().all { it.state == it.values.lastIndex })
        }
    }

    private companion object {
        const val SEARCH_RESULTS = """{"status":"ok","count":41,"data":[{"id":101,"name":"筛选样本","mode":1,"source":"book"},{"id":202,"name":"动画样本","mode":1,"source":"stream"}]}"""
    }

    private class TestSource : NoyManga() {
        lateinit var server: NoyMangaTestServer
        var enabled: Boolean = true
        var now: () -> Long = { 1L }

        override val baseUrl: String get() = server.baseUrl
        override val name: String get() = "Loopback"
        override val lang: String get() = "zh"

        override fun createManga(): SManga {
            val fields = mutableMapOf<String, Any?>()
            return Proxy.newProxyInstance(
                SManga::class.java.classLoader,
                arrayOf(SManga::class.java),
            ) { _, method, args ->
                when {
                    method.name.startsWith("set") -> {
                        fields[method.name.removePrefix("set")] = args!!.single()
                        null
                    }
                    method.name.startsWith("get") -> fields[method.name.removePrefix("get")]
                    else -> null
                }
            } as SManga
        }

        override fun createSession(): NoyMangaSession = NoyMangaSession(
            NoyMangaApi(server.client, server.baseUrl, server.imageBaseUrl),
            credentials = { NoyMangaTestServer.ACCOUNT },
            autoCheckIn = { enabled },
            clockMillis = now,
        )

        companion object {
            fun create(server: NoyMangaTestServer, enabled: Boolean, now: () -> Long): TestSource {
                val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
                val unsafe = unsafeField.get(null) as sun.misc.Unsafe
                val source = (unsafe.allocateInstance(TestSource::class.java) as TestSource).apply {
                    this.server = server
                    this.enabled = enabled
                    this.now = now
                }
                requireNotNull(source.javaClass.superclass).getDeclaredField("session\$delegate").apply { isAccessible = true }
                    .set(source, lazy { source.createSession() })
                return source
            }
        }
    }
}
