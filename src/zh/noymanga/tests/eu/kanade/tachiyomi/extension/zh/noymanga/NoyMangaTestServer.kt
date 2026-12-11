package eu.kanade.tachiyomi.extension.zh.noymanga

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLDecoder
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Sanitized protocol fixtures. Every request stays on loopback. */
internal class NoyMangaTestServer : AutoCloseable {
    private val responses = LinkedBlockingQueue<FixtureResponse>()
    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        this.executor = this@NoyMangaTestServer.executor
        createContext("/") { exchange ->
            val request = FixtureRequest(
                exchange.requestMethod,
                exchange.requestURI.path,
                exchange.requestHeaders.mapKeys { it.key.lowercase() },
                exchange.requestBody.bufferedReader().use { it.readText() },
            )
            requests.add(request)
            val response = responses.poll() ?: FixtureResponse("""{"status":"unexpected-request"}""", code = 500)
            try {
                response.release?.await(5, TimeUnit.SECONDS)
                response.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
                exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
                val bytes = response.body.toByteArray(UTF_8)
                exchange.sendResponseHeaders(response.code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } finally {
                exchange.close()
            }
        }
        start()
    }
    val requests = CopyOnWriteArrayList<FixtureRequest>()
    val baseUrl = "http://127.0.0.1:${server.address.port}"
    val imageBaseUrl = "$baseUrl/images/"
    val client: OkHttpClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
    val api = NoyMangaApi(client, baseUrl, imageBaseUrl)

    fun enqueue(body: String, code: Int = 200, headers: Map<String, String> = emptyMap(), release: CountDownLatch? = null) {
        responses.add(FixtureResponse(body, code, headers, release))
    }

    fun login(session: String = "fixture-session") = enqueue(
        """{"status":"ok","SESSION":"unused-body-field"}""",
        headers = mapOf("Set-Cookie" to "NOY_SESSION=$session; Path=/; HttpOnly; SameSite=Lax"),
    )

    fun record(today: Boolean) = enqueue("""{"status":200,"today":$today,"continuous":1}""")

    fun sign() = enqueue("""{"status":200}""")

    fun catalog() = enqueue(CATALOG)

    fun count(path: String) = requests.count { it.path == path }

    override fun close() {
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
        server.stop(0)
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    companion object {
        val ACCOUNT = NoyMangaCredentials("fixture+reader@example.invalid", "loopback & =值")
        const val LOGIN = "/api/login"
        const val RECORD = "/api/v4/signin/record"
        const val SIGN = "/api/v4/signin/sign"
        const val CATALOG_PATH = "/api/b1/booklist"
        const val CATALOG = """{"status":"ok","len":1,"info":[{"Bid":101,"Mode":1,"Bookname":"协议样本","Author":"样本作者","Ptag":"冒险 日常","Len":2,"Status":0}]}"""
    }
}

internal data class FixtureRequest(val method: String, val path: String, val headers: Map<String, List<String>>, val body: String) {
    fun header(name: String): String? = headers[name.lowercase()]?.joinToString("; ")

    fun form(): Map<String, String> = body.split('&').filter { it.isNotEmpty() }.associate { field ->
        val pair = field.split('=', limit = 2)
        URLDecoder.decode(pair[0], UTF_8) to URLDecoder.decode(pair.getOrElse(1) { "" }, UTF_8)
    }
}

private data class FixtureResponse(
    val body: String,
    val code: Int,
    val headers: Map<String, String> = emptyMap(),
    val release: CountDownLatch? = null,
)
