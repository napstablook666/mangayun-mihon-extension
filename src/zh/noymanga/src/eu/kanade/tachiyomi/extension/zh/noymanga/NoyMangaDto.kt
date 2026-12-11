package eu.kanade.tachiyomi.extension.zh.noymanga

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NoyMangaBook(
    @SerialName("Bid") val id: Long,
    @SerialName("Mode") val mode: Int,
    @SerialName("Bookname") val title: String,
    @SerialName("Description") val description: String = "",
    @SerialName("Author") val author: String = "",
    @SerialName("Ptag") val tags: String = "",
    @SerialName("Status") val status: Int = 0,
    @SerialName("Len") val count: Int = 0,
    @SerialName("Time") val updatedAt: Long = 0,
)

@Serializable
internal data class NoyMangaBookListResponse(val len: Int, val info: List<NoyMangaBook>)

@Serializable
internal data class NoyMangaSearchResponse(val count: Int, val data: List<NoyMangaSearchBook>)

@Serializable
internal data class NoyMangaSearchBook(
    val id: Long,
    val name: String,
    val mode: Int,
    val description: String = "",
    val author: String = "",
    val tags: List<String> = emptyList(),
    val source: String = "book",
    val status: Int = 0,
    val time: Long = 0,
) {
    fun toBook() = NoyMangaBook(id, mode, name, description, author, tags.joinToString(" "), status, updatedAt = time)
}

data class NoyMangaListing(val books: List<NoyMangaBook>, val hasNextPage: Boolean)

@Serializable
internal data class NoyMangaDetailResponse(val book: NoyMangaBookInfo, val chapters: NoyMangaChapterGroups)

@Serializable
internal data class NoyMangaBookInfo(val info: NoyMangaBook)

@Serializable
internal data class NoyMangaChapterGroups(
    val categories: List<NoyMangaCategory>,
    val data: Map<String, List<NoyMangaChapter>>,
)

@Serializable
internal data class NoyMangaCategory(val id: Long, val name: String)

@Serializable
data class NoyMangaChapter(
    val id: Long,
    val name: String,
    val count: Int,
    val sort: Double,
    @SerialName("created_at") val createdAt: Long = 0,
    val category: String = "",
)

data class NoyMangaDetails(val book: NoyMangaBook, val chapters: List<NoyMangaChapter>)

@Serializable
internal data class NoyMangaReaderResponse(val data: NoyMangaReaderInfo, val chapter: NoyMangaReaderChapter? = null)

@Serializable
internal data class NoyMangaReaderInfo(val count: Int)

@Serializable
internal data class NoyMangaReaderChapter(@SerialName("this") val current: NoyMangaChapter? = null)

@Serializable
data class NoyMangaCheckInRecord(val today: Boolean, val continuous: Int = 0)
