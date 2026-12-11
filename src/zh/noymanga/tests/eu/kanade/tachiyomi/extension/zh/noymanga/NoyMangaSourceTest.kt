package eu.kanade.tachiyomi.extension.zh.noymanga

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

    private class TestSource : NoyManga() {
        lateinit var server: NoyMangaTestServer
        var enabled: Boolean = true
        var now: () -> Long = { 1L }

        override val baseUrl: String get() = server.baseUrl
        override val name: String get() = "Loopback"
        override val lang: String get() = "zh"

        override fun createManga(): SManga = Proxy.newProxyInstance(
            SManga::class.java.classLoader,
            arrayOf(SManga::class.java),
        ) { _, _, _ -> null } as SManga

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
                source.javaClass.superclass.getDeclaredField("session\$delegate").apply { isAccessible = true }
                    .set(source, lazy { source.createSession() })
                return source
            }
        }
    }
}
