package eu.kanade.tachiyomi.extension.zh.noymanga

import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.ACCOUNT
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.CATALOG_PATH
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.LOGIN
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.RECORD
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.SIGN
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** API1: production HTTP client and serializers, using sanitized consumption-shaped responses. */
class NoyMangaApiTest {
    @Test
    fun `login uses encoded form and source-local session without changing image client`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            server.catalog()
            server.enqueue("""{"status":"ok"}""")
            server.api.login(ACCOUNT)
            assertTrue(server.api.hasSession)
            assertEquals("协议样本", server.api.bookList(1, "views").books.single().title)
            server.client.newCall(Request.Builder().url(server.imageBaseUrl + "101/m1.webp").build()).execute().close()

            val login = server.requests[0]
            assertEquals(LOGIN, login.path)
            assertEquals("POST", login.method)
            assertEquals(mapOf("user" to ACCOUNT.username, "pass" to ACCOUNT.password), login.form())
            assertTrue(login.header("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
            assertTrue(login.body.contains("%26"))
            assertTrue(login.body.contains("%3D"))
            assertNull(login.header("Cookie"))
            val catalog = server.requests[1]
            assertEquals("NOY_SESSION=fixture-session", catalog.header("Cookie"))
            assertEquals("true", catalog.header("allow-adult"))
            assertEquals(server.baseUrl + "/", catalog.header("Referer"))
            assertEquals(server.baseUrl, catalog.header("Origin"))
            assertNull(server.requests[2].header("Cookie"))
            assertTrue(server.requests[2].body.isEmpty())
            assertFalse(NoyMangaApi(server.client, server.baseUrl).hasSession)
            server.api.clearSession()
            assertFalse(server.api.hasSession)
        }
    }

    @Test
    fun `login requires business success and expected cookie`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue("""{"status":"ok","SESSION":"not-a-cookie"}""")
            assertTrue(runCatching { server.api.login(ACCOUNT) }.exceptionOrNull() is NoyMangaAuthenticationException)
            assertFalse(server.api.hasSession)

            server.enqueue("""{"status":"login"}""", headers = mapOf("Set-Cookie" to "NOY_SESSION=discarded; Path=/"))
            assertTrue(runCatching { server.api.login(ACCOUNT) }.exceptionOrNull() is NoyMangaAuthenticationException)
            assertFalse(server.api.hasSession)

            server.enqueue("""{"status":"error"}""", headers = mapOf("Set-Cookie" to "NOY_SESSION=discarded; Path=/"))
            assertTrue(runCatching { server.api.login(ACCOUNT) }.exceptionOrNull() is NoyMangaApiException)
            assertFalse(server.api.hasSession)

            server.enqueue("""{"status":"ok"}""", headers = mapOf("Set-Cookie" to "OTHER_SESSION=wrong-cookie; Path=/"))
            assertTrue(runCatching { server.api.login(ACCOUNT) }.exceptionOrNull() is NoyMangaAuthenticationException)
            assertFalse(server.api.hasSession)
            assertEquals(4, server.count(LOGIN))
        }
    }

    @Test
    fun `HTTP success is insufficient and unknown business errors do not return empty catalogs`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue("""{"status":"login"}""")
            assertTrue(runCatching { server.api.bookList(1, "views") }.exceptionOrNull() is NoyMangaAuthenticationException)
            server.enqueue("""{"status":"error","info":[],"len":0}""")
            assertTrue(runCatching { server.api.bookList(1, "views") }.exceptionOrNull() is NoyMangaApiException)
            server.enqueue("""{"status":"ok","info":[],"len":0}""", code = 503)
            assertTrue(runCatching { server.api.bookList(1, "views") }.exceptionOrNull() is NoyMangaApiException)
            server.enqueue("""{"status":"ok"}""", code = 401)
            assertTrue(runCatching { server.api.bookList(1, "views") }.exceptionOrNull() is NoyMangaAuthenticationException)
            assertEquals(4, server.count(CATALOG_PATH))
        }
    }

    @Test
    fun `popular and latest use observed sort fields and total based twenty item pagination`() = runBlocking {
        NoyMangaTestServer().use { server ->
            repeat(3) { server.enqueue(NoyMangaTestServer.CATALOG.replace("\"len\":1", "\"len\":41")) }
            assertTrue(server.api.bookList(1, "views").hasNextPage)
            assertTrue(server.api.bookList(2, "new").hasNextPage)
            assertFalse(server.api.bookList(3, "views").hasNextPage)
            assertEquals(listOf("views", "new", "views"), server.requests.map { it.form()["sort"] })
            assertEquals(listOf("1", "2", "3"), server.requests.map { it.form()["page"] })
            assertTrue(server.requests.all { it.path == CATALOG_PATH && it.method == "POST" && it.form()["finished"] == "" })
        }
    }

    @Test
    fun `search sends manga fields and maps lowercase response without animation results`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val body = """{"status":"ok","count":21,"data":[{"id":101,"name":"样本 & 书","mode":1,"author":"样本作者","tags":["冒险","日常"],"source":"book","status":1,"time":1700000000},{"id":202,"name":"动画","mode":1,"source":"stream"}]}"""
            repeat(2) { server.enqueue(body) }
            val first = server.api.search(1, "样本 & 书")
            assertTrue(first.hasNextPage)
            assertEquals(101L, first.books.single().id)
            assertEquals("冒险 日常", first.books.single().tags)
            assertEquals(1, first.books.single().status)
            assertFalse(server.api.search(2, "样本 & 书").hasNextPage)
            assertEquals(
                mapOf("value" to "样本 & 书", "mode" to "default", "sort" to "", "type" to "book", "page" to "1", "finished" to ""),
                server.requests.first().form(),
            )
            assertTrue(server.requests.all { it.path == "/api/v4/search/fetch" && it.method == "POST" })
        }
    }

    @Test
    fun `catalog sends chosen completion and additional supported sorts`() = runBlocking {
        NoyMangaTestServer().use { server ->
            repeat(2) { server.catalog() }
            assertEquals(101L, server.api.bookList(2, "favorites", "false").books.single().id)
            assertEquals(101L, server.api.bookList(3, "rating", "true").books.single().id)
            assertEquals(
                listOf(
                    mapOf("page" to "2", "sort" to "favorites", "finished" to "false"),
                    mapOf("page" to "3", "sort" to "rating", "finished" to "true"),
                ),
                server.requests.map { it.form() },
            )
            assertTrue(server.requests.all { it.path == CATALOG_PATH && it.method == "POST" })
        }
    }

    @Test
    fun `keyword search sends selected mode sorting and completion to the server`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue("""{"status":"ok","count":1,"data":[{"id":101,"name":"作者样本","mode":1,"source":"book"}]}""")
            assertEquals(101L, server.api.search(2, "作者 & 标签", "author", "rating", "true").books.single().id)
            assertEquals(
                mapOf("value" to "作者 & 标签", "mode" to "author", "sort" to "rating", "type" to "book", "page" to "2", "finished" to "true"),
                server.requests.single().form(),
            )
            assertEquals("/api/v4/search/fetch", server.requests.single().path)
        }
    }

    @Test
    fun `serial detail preserves chapter names categories IDs and descending order`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue(
                """{"status":"ok","book":{"info":{"Bid":101,"Mode":1,"Bookname":"连载样本","Description":"简介","Author":"作者","Ptag":"冒险 日常","Status":0,"Len":2,"Time":1700000000}},"chapters":{"categories":[{"id":6,"name":"单行本"},{"id":5,"name":"单话"}],"data":{"5":[{"id":301,"name":"第01話 原名","count":39,"sort":0,"created_at":1700000000},{"id":302,"name":"第02話 原名","count":38,"sort":1,"created_at":1700000001}],"6":[{"id":401,"name":"第01卷 原名","count":192,"sort":2,"created_at":1700000002},{"id":401,"name":"重复记录","count":192,"sort":2,"created_at":1700000002}]}}}""",
            )
            val details = server.api.details(101)
            assertEquals("简介", details.book.description)
            assertEquals(listOf(401L, 302L, 301L), details.chapters.map { it.id })
            assertEquals(listOf("第01卷 原名", "第02話 原名", "第01話 原名"), details.chapters.map { it.name })
            assertEquals(listOf("单行本", "单话", "单话"), details.chapters.map { it.category })
            assertEquals(1700000002L, details.chapters.first().createdAt)
            assertEquals("GET", server.requests.single().method)
            assertEquals("/api/v4/book/101", server.requests.single().path)
        }
    }

    @Test
    fun `oneshot yields one complete book chapter without probing reader routes`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue("""{"status":"ok","book":{"info":{"Bid":102,"Mode":0,"Bookname":"短篇样本","Len":3,"Time":1700000000}},"chapters":{"categories":[],"data":{}}}""")
            val details = server.api.details(102)
            assertEquals(0L, details.chapters.single().id)
            assertEquals("全本", details.chapters.single().name)
            assertEquals(3, details.chapters.single().count)
            assertEquals(listOf("/api/v4/book/102"), server.requests.map { it.path })
        }
    }

    @Test
    fun `reader uses chapter count for serial and data count for oneshot with one based webp paths`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.enqueue("""{"status":"ok","data":{"count":1},"chapter":{"this":{"id":301,"name":"第01話","count":39,"sort":0,"created_at":1700000000}}}""")
            server.enqueue("""{"status":"ok","data":{"count":3},"chapter":null}""")
            val serial = server.api.pageImages(101, 301)
            assertEquals(39, serial.size)
            assertEquals(server.imageBaseUrl + "101/301/1.webp", serial.first())
            assertEquals(server.imageBaseUrl + "101/301/39.webp", serial.last())
            val oneshot = server.api.pageImages(102, 0)
            assertEquals(3, oneshot.size)
            assertEquals(server.imageBaseUrl + "102/1.webp", oneshot.first())
            assertEquals(server.imageBaseUrl + "102/3.webp", oneshot.last())
            assertEquals(server.imageBaseUrl + "102/m1.webp", server.api.coverUrl(102))
            assertEquals(listOf("/api/v4/book/detail/101/301", "/api/v4/book/detail/102/0"), server.requests.map { it.path })
        }
    }

    @Test
    fun `record and sign use empty forms and accept observed success status variants`() = runBlocking {
        NoyMangaTestServer().use { server ->
            for (status in listOf("200", "\"200\"", "\"ok\"")) {
                server.enqueue("""{"status":$status,"today":true,"continuous":2}""")
                assertTrue(server.api.checkInRecord().today)
            }
            server.sign()
            server.api.signIn()
            assertEquals(listOf(RECORD, RECORD, RECORD, SIGN), server.requests.map { it.path })
            assertTrue(server.requests.all { it.method == "POST" && it.form().isEmpty() })
        }
    }
}
