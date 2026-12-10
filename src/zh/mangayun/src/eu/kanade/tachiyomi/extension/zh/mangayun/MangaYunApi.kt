package eu.kanade.tachiyomi.extension.zh.mangayun

import keiyoushi.network.post
import keiyoushi.utils.JSON_MEDIA_TYPE
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonString
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class MangaYunApi(private val source: MangaYun) {

    suspend fun search(keyword: String): List<MangaYunSearch> {
        val normalizedKeyword = keyword.normalizeSearchText()
        return post<SearchRequest, MangaYunSearchResponse>("/api/search", SearchRequest(keyword))
            .data
            .flatMap { group -> group.results.map { it.copy(siteId = group.siteId, siteName = group.siteName) } }
            .sortedWith(
                compareBy<MangaYunSearch> { result ->
                    val title = result.title.normalizeSearchText()
                    when {
                        normalizedKeyword.isNotEmpty() && title == normalizedKeyword -> 0
                        normalizedKeyword.isNotEmpty() && title.contains(normalizedKeyword) -> 1
                        else -> 2
                    }
                }.thenBy { it.title.length },
            )
    }

    private fun String.normalizeSearchText(): String = lowercase().filterNot { it.isWhitespace() }

    suspend fun sites(): List<MangaYunSite> = get<MangaYunSitesResponse>("/api/sites").data

    suspend fun homeSections(): MangaYunHomeSections = get<MangaYunHomeSectionsResponse>("/api/home-sections").data

    suspend fun details(siteId: String, detailUrl: String): MangaYunDetails = post<DetailsRequest, MangaYunDetailsResponse>(
        "/api/details",
        DetailsRequest(siteId, detailUrl),
    ).data

    suspend fun chapterImages(siteId: String, chapterUrl: String): List<String> = post<ChapterImagesRequest, MangaYunChapterImagesResponse>(
        "/api/chapter-images",
        ChapterImagesRequest(siteId, chapterUrl),
    ).data.images

    suspend fun communityFeed(
        tab: String,
        mangaTitle: String? = null,
        cursor: String? = null,
        limit: Int = 24,
    ): MangaYunCommunityFeedResponse {
        val url = source.baseUrl.toHttpUrl().newBuilder()
            .addPathSegments("api/community/feed")
            .addQueryParameter("tab", tab)
            .apply {
                mangaTitle?.takeIf { it.isNotBlank() }?.let { addQueryParameter("mangaTitle", it) }
                cursor?.takeIf { it.isNotBlank() }?.let { addQueryParameter("cursor", it) }
            }
            .addQueryParameter("limit", limit.toString())
            .build()
        val response = source.client.newCall(
            Request.Builder()
                .url(url)
                .headers(source.headers)
                .get()
                .build(),
        ).execute()
        val feed = response.parseAs<MangaYunCommunityFeedResponse>()
        check(feed.ok) { "Community feed request failed" }
        return feed
    }

    private suspend inline fun <reified T : Any, reified R : Any> post(path: String, request: T): R {
        val body = request.toJsonString()
        val response = source.client.post(
            source.baseUrl + path,
            signedHeaders(path, body),
            body.toRequestBody(JSON_MEDIA_TYPE),
        )
        return response.parseAs()
    }

    private suspend inline fun <reified R : Any> get(path: String): R {
        val response = source.client.newCall(
            Request.Builder()
                .url(source.baseUrl + path)
                .headers(signedHeaders(path, ""))
                .get()
                .build(),
        ).execute()
        return response.parseAs()
    }

    private fun signedHeaders(path: String, body: String): Headers {
        val timestamp = System.currentTimeMillis().toString()
        val nonce = buildString(12) {
            repeat(12) { append(YM_POW_CHARS.random()) }
        }
        val challenge = ymPowChallenge(path, timestamp.toLong() / YM_POW_EPOCH_MS)
        val proof = ymSolveProof(challenge, timestamp, nonce)
        val bodyHash = ymBodyHash(body)
        val signature = ymSignature(path, bodyHash, timestamp, nonce, proof, challenge)

        return source.headers.newBuilder()
            .set("Content-Type", "application/json")
            .set("x-ym-ts", timestamp)
            .set("x-ym-nonce", nonce)
            .set("x-ym-pow", proof.toString())
            .set("x-ym-feat", YM_FEAT)
            .set("x-ym-sign", signature)
            .build()
    }
}
