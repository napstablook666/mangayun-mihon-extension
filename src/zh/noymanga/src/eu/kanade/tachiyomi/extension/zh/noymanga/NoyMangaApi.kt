package eu.kanade.tachiyomi.extension.zh.noymanga

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

class NoyMangaAuthenticationException(message: String) : IOException(message)

class NoyMangaApiException(message: String) : IOException(message)

class NoyMangaApi(
    client: OkHttpClient,
    baseUrl: String = BASE_URL,
    imageBaseUrl: String = IMAGE_BASE_URL,
) {
    private val origin = baseUrl.toHttpUrl()
    private val imageOrigin = imageBaseUrl.toHttpUrl()
    private val cookies = SessionCookies(origin)
    private val client = client.newBuilder()
        .cookieJar(cookies)
        .cache(null)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    val hasSession: Boolean get() = cookies.hasSession()

    fun clearSession() = cookies.clear()

    suspend fun login(credentials: NoyMangaCredentials) {
        clearSession()
        try {
            post("/login", "user" to credentials.username, "pass" to credentials.password)
            if (!hasSession) throw NoyMangaAuthenticationException("登录未返回 NOY_SESSION，请检查来源设置中的账号和密码")
        } catch (e: Exception) {
            clearSession()
            throw e
        }
    }

    suspend fun bookList(page: Int, sort: String, finished: String = ""): NoyMangaListing {
        require(page > 0)
        require(sort in listOf("views", "new", "favorites", "rating"))
        require(finished in listOf("", "false", "true"))
        val response = json.decodeFromJsonElement<NoyMangaBookListResponse>(
            post("/b1/booklist", "page" to page.toString(), "sort" to sort, "finished" to finished),
        )
        return NoyMangaListing(response.info, page.toLong() * PAGE_SIZE < response.len)
    }

    suspend fun search(page: Int, query: String, mode: String = "default", sort: String = "", finished: String = ""): NoyMangaListing {
        require(page > 0)
        require(mode in listOf("default", "tag", "author"))
        require(sort in listOf("", "views", "favorites", "rating"))
        require(finished in listOf("", "false", "true"))
        val response = json.decodeFromJsonElement<NoyMangaSearchResponse>(
            post(
                "/v4/search/fetch",
                "value" to query,
                "mode" to mode,
                "sort" to sort,
                "type" to "book",
                "page" to page.toString(),
                "finished" to finished,
            ),
        )
        return NoyMangaListing(
            response.data.filter { it.source != "stream" && it.id > 0 }.map { it.toBook() },
            page.toLong() * PAGE_SIZE < response.count,
        )
    }

    suspend fun details(bookId: Long): NoyMangaDetails {
        require(bookId > 0)
        val response = json.decodeFromJsonElement<NoyMangaDetailResponse>(get("/v4/book/$bookId"))
        val book = response.book.info
        val chapters = when (book.mode) {
            0 -> listOf(NoyMangaChapter(0, "全本", book.count, 0.0, book.updatedAt))

            1 -> response.chapters.categories.flatMap { category ->
                response.chapters.data[category.id.toString()].orEmpty().map { it.copy(category = category.name) }
            }.distinctBy { it.id }.sortedByDescending { it.sort }

            else -> throw NoyMangaApiException("站点返回了未知的书籍模式")
        }
        return NoyMangaDetails(book, chapters)
    }

    suspend fun pageImages(bookId: Long, chapterId: Long): List<String> {
        require(bookId > 0 && chapterId >= 0)
        val response = json.decodeFromJsonElement<NoyMangaReaderResponse>(get("/v4/book/detail/$bookId/$chapterId"))
        val count = if (chapterId == 0L) response.data.count else response.chapter?.current?.count
        if (count == null || count <= 0) throw NoyMangaApiException("站点未返回章节页数，请刷新章节列表")
        val directory = if (chapterId == 0L) "$bookId" else "$bookId/$chapterId"
        return (1..count).map { imageOrigin.resolve("$directory/$it.webp")!!.toString() }
    }

    fun coverUrl(bookId: Long): String = imageOrigin.resolve("$bookId/m1.webp")!!.toString()

    suspend fun checkInRecord(): NoyMangaCheckInRecord = json.decodeFromJsonElement(post("/v4/signin/record"))

    suspend fun signIn() {
        post("/v4/signin/sign")
    }

    private suspend fun get(path: String): JsonObject = request(path, null)

    private suspend fun post(path: String, vararg fields: Pair<String, String>): JsonObject = request(
        path,
        FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build(),
    )

    private suspend fun request(path: String, form: FormBody?): JsonObject {
        val request = Request.Builder()
            .url(origin.resolve("/api$path")!!)
            .header("Accept", "application/json")
            .header("Referer", origin.toString())
            .header("Origin", origin.toString().trimEnd('/'))
            .header("allow-adult", "true")
            .header("Cache-Control", "no-store")
            .apply { if (form != null) post(form) }
            .build()
        return client.newCall(request).awaitResponse().use { response ->
            if (response.code == 401 || response.code == 403) throw authenticationError()
            if (!response.isSuccessful) throw NoyMangaApiException("站点请求失败：HTTP ${response.code}")
            val payload = json.parseToJsonElement(response.body.string()) as? JsonObject
                ?: throw NoyMangaApiException("站点响应格式发生变化")
            when ((payload["status"] as? JsonPrimitive)?.contentOrNull) {
                "ok", "200" -> payload
                "login" -> throw authenticationError()
                else -> throw NoyMangaApiException("站点返回业务错误，请稍后重试")
            }
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    private fun authenticationError() = NoyMangaAuthenticationException("登录已失效或账号信息有误，请检查来源设置中的账号和密码")

    private class SessionCookies(private val origin: HttpUrl) : CookieJar {
        private var session: Cookie? = null

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (isOrigin(url)) cookies.lastOrNull { it.name == SESSION_COOKIE }?.let { session = it }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> = listOfNotNull(
            session?.takeIf { isOrigin(url) && it.expiresAt > System.currentTimeMillis() && it.matches(url) },
        )

        @Synchronized
        fun hasSession(): Boolean = loadForRequest(origin.resolve("/api/")!!).isNotEmpty()

        @Synchronized
        fun clear() {
            session = null
        }

        private fun isOrigin(url: HttpUrl) = url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port
    }

    companion object {
        const val BASE_URL = "https://noymanga.com"
        const val IMAGE_BASE_URL = "https://img.noymanga.com"
        private const val SESSION_COOKIE = "NOY_SESSION"
        private const val PAGE_SIZE = 20
    }
}
