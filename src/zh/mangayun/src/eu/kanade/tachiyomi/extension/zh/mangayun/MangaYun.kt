package eu.kanade.tachiyomi.extension.zh.mangayun

import android.util.Base64
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import keiyoushi.annotation.Source
import keiyoushi.lib.randomua.UserAgentType
import keiyoushi.lib.randomua.setRandomUserAgent
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.parseAs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

private val communityModes = arrayOf(
    "聚合搜索",
    "漫圈广场 · 热门",
    "漫圈广场 · 最新",
    "漫圈广场 · 精选",
    "漫圈广场 · 漫评",
    "漫圈广场 · 漫单",
)
private val communityTabs = arrayOf<String?>(null, "hot", "latest", "featured", "review", "list")

@Source
abstract class MangaYun : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = apply {
        connectTimeout(30, TimeUnit.SECONDS)
        readTimeout(30, TimeUnit.SECONDS)
        connectionPool(ConnectionPool(8, 60, TimeUnit.SECONDS))
        dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
        addInterceptor(ImageRetryInterceptor())
        rateLimit(permits = 30, period = 60.seconds, interval = 1.seconds) { it.host == "mangayun.com" }
    }

    override fun Headers.Builder.configureHeaders(): Headers.Builder = apply {
        setRandomUserAgent(userAgentType = UserAgentType.MOBILE)
    }

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    private class ImageRetryInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            var attempt = 0
            val maxAttempts = 3
            var lastException: IOException? = null

            while (attempt < maxAttempts) {
                if (attempt > 0) {
                    Thread.sleep(1000)
                }
                try {
                    val response = chain.proceed(request)
                    if (response.isSuccessful || attempt == maxAttempts - 1 || !isImageRequest(request)) {
                        return response
                    }
                    if (response.code in 500..599) {
                        response.close()
                        attempt++
                        continue
                    }
                    return response
                } catch (e: IOException) {
                    lastException = e
                    attempt++
                }
            }
            throw lastException ?: IOException("Request failed after $maxAttempts attempts")
        }

        private fun isImageRequest(request: Request): Boolean {
            val accept = request.header("Accept") ?: return false
            return accept.contains("image/")
        }
    }

    private val api = MangaYunApi(this)
    private val community = MangaYunCommunityPager { tab, mangaTitle, cursor ->
        api.communityFeed(tab, mangaTitle, cursor)
    }

    override val supportsLatest = true
    override val supportsFilterFetching: Boolean get() = true

    private class CommunityModeFilter : Filter.Select<String>("内容", communityModes, 0)
    private class SiteCheckBox(name: String, val siteId: String, state: Boolean = true) : Filter.CheckBox(name, state)
    override suspend fun fetchFilterData(): JsonElement {
        val sites = api.sites()
        return buildJsonArray {
            sites.forEach { site ->
                addJsonObject {
                    put("siteId", site.siteId)
                    site.siteName?.let { put("siteName", it) }
                }
            }
        }
    }

    override fun getFilterList(data: JsonElement?): FilterList {
        val arr = data?.takeUnless { it is JsonNull }?.jsonArray

        return FilterList(
            buildList {
                add(CommunityModeFilter())
                when {
                    arr == null -> add(Filter.Header("搜索后加载来源"))

                    arr.isEmpty() -> add(Filter.Header("暂无可用来源"))

                    else -> {
                        add(Filter.Header("来源 — 取消勾选以排除"))
                        arr.forEach { element ->
                            val obj = element.jsonObject
                            val siteId = obj["siteId"]!!.jsonPrimitive.content
                            val siteName = obj["siteName"]?.jsonPrimitive?.content ?: siteId
                            add(SiteCheckBox(siteName, siteId))
                        }
                    }
                }
            },
        )
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        if (page > 1) return MangasPage(emptyList(), false)
        return MangasPage(api.homeSections().popular.map { it.toSManga() }, false)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        if (page > 1) return MangasPage(emptyList(), false)
        return MangasPage(api.homeSections().recent.map { it.toSManga() }, false)
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val mode = filters.filterIsInstance<CommunityModeFilter>().firstOrNull()?.state ?: 0
        val communityTab = communityTabs.getOrNull(mode)

        if (communityTab != null) {
            return getCommunityManga(page, query, communityTab, filters)
        }

        if (page > 1 || query.isBlank()) return MangasPage(emptyList(), false)

        val results = api.search(query)
        val siteIds = filters.selectedSiteIds()
        val filteredResults = if (siteIds == null) results else results.filter { it.siteId in siteIds }
        return MangasPage(filteredResults.map { it.toSManga() }, false)
    }

    private suspend fun getCommunityManga(
        page: Int,
        query: String,
        tab: String,
        filters: FilterList,
    ): MangasPage {
        val result = community.getPage(page, tab, query.trim().takeIf(String::isNotEmpty), filters.selectedSiteIds())
        return MangasPage(result.manga.map { it.toSManga() }, result.nextCursor != null)
    }

    private fun FilterList.selectedSiteIds(): Set<String>? {
        val siteFilters = filterIsInstance<SiteCheckBox>()
        val checkedSiteIds = siteFilters.filter { it.state }.map { it.siteId }.toSet()
        return checkedSiteIds.takeIf { it.size < siteFilters.size }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val key = manga.url.decodeMangaKey()
        val details = if (fetchDetails || fetchChapters) {
            api.details(key.siteId, key.detailUrl)
        } else {
            null
        }
        val updatedManga = if (fetchDetails) details!!.toSManga(manga.url, key.siteId) else manga
        val updatedChapters = if (fetchChapters) {
            details!!.chapters
                .sortedByDescending { it.order }
                .map { it.toSChapter(key.siteId) }
        } else {
            chapters
        }
        return SMangaUpdate(updatedManga, updatedChapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val key = chapter.url.decodeChapterKey()
        return api.chapterImages(key.siteId, key.chapterUrl).mapIndexed { index, imageUrl ->
            Page(index, chapter.url, imageUrl)
        }
    }

    override fun imageRequest(page: Page): Request {
        val referer = runCatching {
            val host = page.imageUrl?.let { it.toHttpUrlOrNull()?.host }
            when {
                host == null -> baseUrl + "/"
                host == "cdndm5.com" || host.endsWith(".cdndm5.com") -> "https://www.dm5.com/"
                host == "hamreus.com" || host.endsWith(".hamreus.com") -> "https://www.manhuagui.com/"
                else -> "https://$host/"
            }
        }.getOrDefault(baseUrl + "/")

        return super.imageRequest(page).newBuilder()
            .header("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
            .header("Referer", referer)
            .cacheControl(okhttp3.CacheControl.Builder().maxAge(7, TimeUnit.DAYS).build())
            .build()
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host || url.pathSegments.firstOrNull() !in setOf("m", "manga")) return null
        val key = url.pathSegments.getOrNull(1)?.let {
            try {
                it.decodeMangaKey()
            } catch (_: IllegalArgumentException) {
                null
            }
        } ?: return null
        return api.details(key.siteId, key.detailUrl).toSManga(url.encodedPath, key.siteId)
    }

    private fun MangaYunSearch.toSManga() = SManga.create().apply {
        url = mangaUrl(siteId, detailUrl)
        val sourceLabel = this@toSManga.siteName
            ?.takeIf { it.isNotBlank() }
            ?: this@toSManga.siteId.takeIf { it.isNotBlank() }
        title = sourceLabel?.let { "${this@toSManga.title} [$it]" } ?: this@toSManga.title
        description = this@toSManga.description
        thumbnail_url = normalizeCoverUrl(coverUrl, siteId)
    }

    private fun MangaYunHomeSection.toSManga() = SManga.create().apply {
        url = mangaUrl(this@toSManga.siteId, this@toSManga.detailUrl)
        val sourceLabel = this@toSManga.siteName?.takeIf { it.isNotBlank() }
            ?: this@toSManga.siteId.takeIf { it.isNotBlank() }
        title = sourceLabel?.let { "${this@toSManga.title} [$it]" } ?: this@toSManga.title
        thumbnail_url = normalizeCoverUrl(this@toSManga.coverUrl, this@toSManga.siteId)
    }

    private fun normalizeCoverUrl(coverUrl: String?, siteId: String): String? {
        if (coverUrl == null) return null
        val url = coverUrl.toHttpUrlOrNull() ?: return coverUrl
        if (url.encodedPath == "/api/image") return coverUrl

        val whitelistedHosts = setOf("hamreus.com", "cdndm5.com", "ccavbox.com", "bgm.tv", "tuku.cc")
        if (whitelistedHosts.any { url.host == it || url.host.endsWith(".$it") }) return coverUrl

        return baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("api")
            .addPathSegment("image")
            .addQueryParameter("url", coverUrl)
            .addQueryParameter("siteId", siteId)
            .build()
            .toString()
    }

    private fun MangaYunDetails.toSManga(url: String, siteId: String) = SManga.create().apply {
        this.url = url
        title = this@toSManga.title
        author = this@toSManga.author
        description = this@toSManga.description
        genre = this@toSManga.categories?.joinToString()
        thumbnail_url = normalizeCoverUrl(this@toSManga.coverUrl, siteId)
        status = when (this@toSManga.status?.trim()) {
            "完结", "已完结" -> SManga.COMPLETED
            "连载", "更新中" -> SManga.ONGOING
            "未知" -> SManga.UNKNOWN
            else -> SManga.UNKNOWN
        }
        initialized = true
    }

    private fun MangaYunChapter.toSChapter(siteId: String) = SChapter.create().apply {
        url = chapterUrl(siteId, this@toSChapter.url)
        name = this@toSChapter.name
        chapter_number = order.toFloat() + 1
    }

    private data class MangaKey(val siteId: String, val detailUrl: String)

    private data class ChapterKey(val siteId: String, val chapterUrl: String)

    private fun mangaUrl(siteId: String, detailUrl: String) = "/m/${encodeMangaKey(siteId, detailUrl)}"

    private fun encodeMangaKey(siteId: String, url: String): String = Base64.encodeToString(
        buildJsonArray {
            add(siteId)
            add(url)
        }.toString().toByteArray(Charsets.UTF_8),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )

    private fun chapterUrl(siteId: String, chapterUrl: String) = "/chapter/${encodeKey(siteId, chapterUrl)}"

    private fun encodeKey(siteId: String, url: String): String = Base64.encodeToString("$siteId\n$url".toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun String.decodeMangaKey(): MangaKey {
        val (siteId, detailUrl) = decodeKey()
        return MangaKey(siteId, detailUrl)
    }

    private fun String.decodeChapterKey(): ChapterKey {
        val (siteId, chapterUrl) = decodeKey()
        return ChapterKey(siteId, chapterUrl)
    }

    private fun String.decodeKey(): Pair<String, String> {
        val decoded = Base64.decode(substringAfterLast('/'), Base64.URL_SAFE).toString(Charsets.UTF_8)
        if (decoded.startsWith('[')) {
            val values = decoded.parseAs<JsonArray>()
            require(values.size == 2) { "Invalid MangaYun source URL" }
            return values[0].jsonPrimitive.content to values[1].jsonPrimitive.content
        }
        val separator = decoded.indexOf('\n')
        require(separator > 0) { "Invalid MangaYun source URL" }
        return decoded.substring(0, separator) to decoded.substring(separator + 1)
    }
}
