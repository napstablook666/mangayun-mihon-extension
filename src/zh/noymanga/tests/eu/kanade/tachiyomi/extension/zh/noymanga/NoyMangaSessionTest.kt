package eu.kanade.tachiyomi.extension.zh.noymanga

import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaSession.Companion.CHECK_IN_INTERVAL_MILLIS
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.ACCOUNT
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.CATALOG_PATH
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.LOGIN
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.RECORD
import eu.kanade.tachiyomi.extension.zh.noymanga.NoyMangaTestServer.Companion.SIGN
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** SESSION1: real HTTP/session/check-in work, with only credentials, settings and time supplied. */
class NoyMangaSessionTest {
    @Test
    fun `concurrent unsigned usage serializes login record and one sign for all callers`() = runBlocking {
        NoyMangaTestServer().use { server ->
            server.login()
            server.record(today = false)
            server.sign()
            repeat(12) { server.catalog() }
            val session = NoyMangaSession(server.api, { ACCOUNT })
            val start = CompletableDeferred<Unit>()
            val results = (1..12).map {
                async(Dispatchers.Default) {
                    start.await()
                    session.withSession { bookList(1, "views") }
                }
            }
            start.complete(Unit)
            assertTrue(results.awaitAll().all { it.books.single().id == 101L })
            assertEquals(1, server.count(LOGIN))
            assertEquals(1, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
            assertEquals(12, server.count(CATALOG_PATH))
            assertEquals(listOf(LOGIN, RECORD, SIGN), server.requests.take(3).map { it.path })
        }
    }

    @Test
    fun `already signed skips submission and every next window asks the server for its day`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var now = 0L
            val session = NoyMangaSession(server.api, { ACCOUNT }, clockMillis = { now })
            server.login()
            server.record(today = true)
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(0, server.count(SIGN))

            now = CHECK_IN_INTERVAL_MILLIS - 1
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(1, server.count(RECORD))

            now = CHECK_IN_INTERVAL_MILLIS
            server.record(today = false)
            server.sign()
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(2, server.count(RECORD))
            assertEquals(1, server.count(SIGN))

            now += CHECK_IN_INTERVAL_MILLIS
            server.record(today = true)
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(3, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
        }
    }

    @Test
    fun `disabled auto check-in makes zero record or sign requests and can be enabled`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var enabled = false
            val session = NoyMangaSession(server.api, { ACCOUNT }, autoCheckIn = { enabled })
            server.login()
            repeat(2) { server.catalog() }
            repeat(2) { session.withSession { bookList(1, "views") } }
            assertEquals(0, server.count(RECORD))
            assertEquals(0, server.count(SIGN))
            enabled = true
            server.record(today = false)
            server.sign()
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(1, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
        }
    }

    @Test
    fun `expired read logs in once then retries that read with the new cookie`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT }, autoCheckIn = { false })
            server.login("before-expiry")
            server.catalog()
            session.withSession { bookList(1, "views") }
            server.enqueue("""{"status":"login"}""")
            server.login("after-expiry")
            server.catalog()
            assertEquals(101L, session.withSession { bookList(1, "views") }.books.single().id)
            assertEquals(2, server.count(LOGIN))
            assertEquals(3, server.count(CATALOG_PATH))
            assertEquals("NOY_SESSION=before-expiry", server.requests[2].header("Cookie"))
            assertNull(server.requests[3].header("Cookie"))
            assertEquals("NOY_SESSION=after-expiry", server.requests[4].header("Cookie"))
        }
    }

    @Test
    fun `second authentication failure stops retries and clears the stale session`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT }, autoCheckIn = { false })
            server.login()
            server.enqueue("""{"status":"login"}""")
            server.login("retry-session")
            server.enqueue("""{"status":"login"}""")
            val failure = runCatching { session.withSession { bookList(1, "views") } }.exceptionOrNull()
            assertTrue(failure is NoyMangaAuthenticationException)
            assertTrue(failure!!.message!!.contains("来源设置"))
            assertEquals(2, server.count(LOGIN))
            assertEquals(2, server.count(CATALOG_PATH))
            assertFalse(server.api.hasSession)
        }
    }

    @Test
    fun `record authentication expiry retries only the record before one sign`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT })
            server.login()
            server.enqueue("""{"status":"login"}""")
            server.login("record-recovery")
            server.record(today = false)
            server.sign()
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(listOf(LOGIN, RECORD, LOGIN, RECORD, SIGN, CATALOG_PATH), server.requests.map { it.path })
        }
    }

    @Test
    fun `sign authentication failure is not resubmitted and browsing relogs in`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT })
            server.login()
            server.record(today = false)
            server.enqueue("""{"status":"login"}""")
            server.login("browse-recovery")
            server.catalog()
            server.catalog()
            repeat(2) { assertEquals(1, session.withSession { bookList(1, "views") }.books.size) }
            assertEquals(1, server.count(SIGN))
            assertEquals(1, server.count(RECORD))
            assertEquals(2, server.count(LOGIN))
            assertEquals("NOY_SESSION=browse-recovery", server.requests.last().header("Cookie"))
        }
    }

    @Test
    fun `credential change clears cookies and throttle even within the same window`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var account = ACCOUNT
            val session = NoyMangaSession(server.api, { account }, clockMillis = { 0 })
            server.login("first-account")
            server.record(today = true)
            server.catalog()
            session.withSession { bookList(1, "views") }
            account = NoyMangaCredentials("other-fixture@example.invalid", "other-loopback-value")
            server.login("second-account")
            server.record(today = false)
            server.sign()
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(2, server.count(LOGIN))
            assertEquals(2, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
            val secondLogin = server.requests.filter { it.path == LOGIN }[1]
            assertEquals(account.username, secondLogin.form()["user"])
            assertNull(secondLogin.header("Cookie"))
            assertEquals("NOY_SESSION=second-account", server.requests.last().header("Cookie"))
        }
    }

    @Test
    fun `clearing account returns actionable settings error without network calls`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { NoyMangaCredentials("", "") })
            val failure = runCatching { session.withSession { bookList(1, "views") } }.exceptionOrNull()
            assertTrue(failure is NoyMangaAuthenticationException)
            assertTrue(failure!!.message!!.contains("来源设置"))
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun `failed login stops after one request and does not attempt check-in or catalog`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT })
            server.enqueue("""{"status":"login"}""")
            assertTrue(runCatching { session.withSession { bookList(1, "views") } }.exceptionOrNull() is NoyMangaAuthenticationException)
            assertEquals(listOf(LOGIN), server.requests.map { it.path })
        }
    }

    @Test
    fun `sign business failure preserves browsing and recovers from a later server record`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var now = 0L
            val session = NoyMangaSession(server.api, { ACCOUNT }, clockMillis = { now })
            server.login()
            server.record(today = false)
            server.enqueue("""{"status":"error"}""")
            server.catalog()
            server.catalog()
            repeat(2) { assertEquals(1, session.withSession { bookList(1, "views") }.books.size) }
            assertEquals(1, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
            now += CHECK_IN_INTERVAL_MILLIS
            server.record(today = true)
            server.catalog()
            session.withSession { bookList(1, "views") }
            assertEquals(2, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
        }
    }

    @Test
    fun `record failure preserves browsing then later unsigned record permits a sign`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var now = 0L
            val session = NoyMangaSession(server.api, { ACCOUNT }, clockMillis = { now })
            server.login()
            server.enqueue("""{"status":"error"}""")
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(0, server.count(SIGN))
            now += CHECK_IN_INTERVAL_MILLIS
            server.record(today = false)
            server.sign()
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(2, server.count(RECORD))
            assertEquals(1, server.count(SIGN))
        }
    }

    @Test(timeout = 10_000)
    fun `timed out sign is not retried and browsing continues before record based recovery`() = runBlocking {
        NoyMangaTestServer().use { server ->
            var now = 0L
            val api = NoyMangaApi(server.client.newBuilder().readTimeout(150, TimeUnit.MILLISECONDS).build(), server.baseUrl, server.imageBaseUrl)
            val session = NoyMangaSession(api, { ACCOUNT }, clockMillis = { now })
            val release = CountDownLatch(1)
            server.login()
            server.record(today = false)
            server.enqueue("""{"status":200}""", release = release)
            server.catalog()
            try {
                assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            } finally {
                release.countDown()
            }
            assertEquals(1, server.count(SIGN))
            now += CHECK_IN_INTERVAL_MILLIS
            server.record(today = true)
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(1, server.count(SIGN))
            assertEquals(2, server.count(RECORD))
        }
    }

    @Test
    fun `cancellation during a session operation propagates and releases the mutex`() = runBlocking {
        NoyMangaTestServer().use { server ->
            val session = NoyMangaSession(server.api, { ACCOUNT }, autoCheckIn = { false })
            server.login()
            val started = CompletableDeferred<Unit>()
            val cancelled = async {
                session.withSession {
                    started.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
            withTimeout(5_000) { started.await() }
            cancelled.cancel()
            assertTrue(runCatching { cancelled.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            server.catalog()
            assertEquals(1, session.withSession { bookList(1, "views") }.books.size)
            assertEquals(1, server.count(LOGIN))
        }
    }
}
