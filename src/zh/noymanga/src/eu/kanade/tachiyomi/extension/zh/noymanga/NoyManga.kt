package eu.kanade.tachiyomi.extension.zh.noymanga

import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import keiyoushi.annotation.Source
import keiyoushi.source.KeiSource
import keiyoushi.utils.getPreferencesLazy
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

@Source
abstract class NoyManga :
    KeiSource(),
    ConfigurableSource {
    private val preferences by getPreferencesLazy()
    private val session by lazy { createSession() }

    private fun username(): String = preferences.getString(PREF_USERNAME, "") ?: ""
    private fun password(): String = preferences.getString(PREF_PASSWORD, "") ?: ""
    private fun autoCheckIn(): Boolean = preferences.getBoolean(PREF_AUTO_CHECK_IN, true)

    protected open fun createManga(): SManga = SManga.create()

    protected open fun mapManga(book: NoyMangaBook, api: NoyMangaApi): SManga = book.toSManga(api.coverUrl(book.id))

    /** One seam for real loopback-backed API/session construction in integration tests. */
    protected open fun createSession(): NoyMangaSession = NoyMangaSession(
        NoyMangaApi(client, baseUrl),
        credentials = { NoyMangaCredentials(username(), password()) },
        autoCheckIn = ::autoCheckIn,
        clockMillis = { System.nanoTime() / 1_000_000 },
    )

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = PREF_USERNAME
            title = "账号 / 邮箱"
            dialogTitle = title
            setDefaultValue("")
            summary = "${preferences.getString(PREF_USERNAME, "")?.takeIf(String::isNotBlank) ?: "未设置"}"
            setOnPreferenceChangeListener { _, value ->
                summary = (value as? String)?.takeIf(String::isNotBlank) ?: "未设置"
                true
            }
        }.also(screen::addPreference)
        EditTextPreference(screen.context).apply {
            key = PREF_PASSWORD
            title = "密码"
            dialogTitle = title
            setDefaultValue("")
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            summary = if (password().isBlank()) "未设置" else "••••••••"
            setOnPreferenceChangeListener { _, value ->
                summary = if ((value as? String).isNullOrBlank()) "未设置" else "••••••••"
                true
            }
        }.also(screen::addPreference)
        SwitchPreferenceCompat(screen.context).apply {
            key = PREF_AUTO_CHECK_IN
            title = "使用时自动签到"
            summary = "浏览或阅读来源时检查今日签到状态；未签到则自动提交"
            setDefaultValue(true)
        }.also(screen::addPreference)
    }

    override suspend fun getPopularManga(page: Int): MangasPage = session.withSession {
        bookList(page, "views").toMangasPage(this)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = session.withSession {
        bookList(page, "new").toMangasPage(this)
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        CompletionFilter(),
        Filter.Header("浏览（留空关键词）"),
        BrowseSortFilter(),
        Filter.Separator(),
        Filter.Header("搜索（输入关键词）"),
        SearchModeFilter(),
        SearchSortFilter(),
    )

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = session.withSession {
        val finished = filters.filterIsInstance<CompletionFilter>().firstOrNull()?.value ?: ""
        val result = if (query.isBlank()) {
            val sort = filters.filterIsInstance<BrowseSortFilter>().firstOrNull()?.value ?: "views"
            bookList(page, sort, finished)
        } else {
            val mode = filters.filterIsInstance<SearchModeFilter>().firstOrNull()?.value ?: "default"
            val sort = filters.filterIsInstance<SearchSortFilter>().firstOrNull()?.value ?: ""
            search(page, query, mode, sort, finished)
        }
        result.toMangasPage(this)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val id = MANGA_PATH.matchEntire(url.encodedPath)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return session.withSession { details(id).book.toSManga(coverUrl(id)) }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = session.withSession {
        val id = MANGA_PATH.matchEntire(manga.url)?.groupValues?.get(1)?.toLongOrNull()
            ?: throw IllegalArgumentException("无效的漫画地址")
        val details = details(id)
        SMangaUpdate(
            if (fetchDetails) details.book.toSManga(coverUrl(id)).apply { initialized = true } else manga,
            if (fetchChapters) details.chapters.map { it.toSChapter(id) } else chapters,
        )
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = session.withSession {
        val match = CHAPTER_PATH.matchEntire(chapter.url) ?: throw IllegalArgumentException("无效的章节地址")
        val bookId = match.groupValues[1].toLong()
        val chapterId = match.groupValues[2].toLong()
        pageImages(bookId, chapterId).mapIndexed { index, image -> Page(index, chapter.url, image) }
    }

    override fun imageRequest(page: Page): Request = Request.Builder()
        .url(page.imageUrl!!)
        .header("Referer", "$baseUrl/")
        .header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
        .get()
        .build()
    private fun NoyMangaListing.toMangasPage(api: NoyMangaApi) = MangasPage(
        books.map { mapManga(it, api) },
        hasNextPage,
    )

    private fun NoyMangaBook.toSManga(cover: String) = createManga().apply {
        url = "/manga/$id"
        title = this@toSManga.title
        author = this@toSManga.author
        description = this@toSManga.description
        genre = tags.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString()
        thumbnail_url = cover
        status = if (this@toSManga.status == 1) SManga.COMPLETED else SManga.ONGOING
    }

    private fun NoyMangaChapter.toSChapter(bookId: Long) = SChapter.create().apply {
        url = "/reader/$bookId/$id"
        name = this@toSChapter.name
        chapter_number = (sort + 1).toFloat()
        date_upload = createdAt * 1_000
        scanlator = category.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val PREF_USERNAME = "noymanga_username"
        private const val PREF_PASSWORD = "noymanga_password"
        private const val PREF_AUTO_CHECK_IN = "noymanga_auto_check_in"
        private val MANGA_PATH = Regex("^/manga/([1-9][0-9]*)/?$")
        private val CHAPTER_PATH = Regex("^/reader/([1-9][0-9]*)/([0-9]+)/?$")
    }
}
