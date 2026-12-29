package io.legado.app.data.repository

import android.content.Context
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.ReadAloudBookHint
import io.legado.app.domain.gateway.ReadAloudPlayerGateway
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.domain.model.ReadAloudBookSnapshot
import io.legado.app.domain.model.ReadAloudParagraph
import io.legado.app.domain.model.ReadAloudPlayerSnapshot
import io.legado.app.domain.model.ReadAloudTextChapter
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsChapterUnits
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 播放器只读查询。
 *
 * 原实现把 appDb 查询写在 UI 文件里并直接返回 `Book` 实体；下沉后宿主只负责构造注入，
 * 页面状态里不再出现 Entity。书籍身份复核（bookUrl）在 Repository 内统一完成。
 *
 * `context` 只用来取两条引擎标签文案；宿主传入的是应用 Context，不持有 Activity。
 */
class ReadAloudPlayerRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val httpTtsDao: HttpTTSDao,
) : ReadAloudPlayerGateway, ReadAloudSettingsGateway {

    override suspend fun loadSession(
        bookUrl: String,
        fallback: ReadAloudBookHint?,
    ): ReadAloudPlayerSnapshot? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val book = bookDao.getBook(bookUrl)
            ?: fallback?.takeIf { it.bookUrl == bookUrl }?.toTransientBook()
            ?: return@withContext null
        val kind = TtsCacheParams.kind(book)
        val engineLabel = engineLabel(book)
        val cast = TtsCastStore.get(bookUrl)
        currentCoroutineContext().ensureActive()
        ReadAloudPlayerSnapshot(
            book = book.toSnapshot(),
            chapterCount = chapterDao.getChapterCount(bookUrl),
            engineKey = TtsCacheParams.engineKey(book),
            engineLabel = engineLabel,
            voiceLabel = when (kind) {
                TtsCacheParams.Kind.BUILTIN, TtsCacheParams.Kind.SCRIPT -> {
                    val key = TtsCacheParams.selectionKey(book)
                    val voices = TtsEngineStore.engineForKey(key)
                        ?.let { TtsEngineStore.catalogueForEngineCancellable(it) }.orEmpty()
                    val selected = TtsEngineStore.selectedVoiceForKey(key)
                    val engineDefault = voices.firstOrNull { it.id == selected } ?: voices.firstOrNull()
                        ?: selected.takeIf { it.isNotBlank() }?.let { io.legado.app.help.tts.TtsVoice(it, it) }
                    TtsCacheParams.resolveBookVoice(cast, key, voices, engineDefault)?.name.orEmpty()
                }
                else -> ""
            },
            multiVoice = cast.enabled && kind != TtsCacheParams.Kind.SYSTEM,
            multiVoiceSupported = kind != TtsCacheParams.Kind.SYSTEM,
            speakerCount = cast.speakers.size,
            selectionEngineKey = TtsCacheParams.selectionKey(book),
        )
    }

    override suspend fun loadParagraphs(
        bookUrl: String,
        chapterIndex: Int,
        fallback: ReadAloudBookHint?,
    ): List<ReadAloudParagraph> = loadTextChapter(bookUrl, chapterIndex, fallback)?.paragraphs.orEmpty()

    override suspend fun loadTextChapter(
        bookUrl: String,
        chapterIndex: Int,
        fallback: ReadAloudBookHint?,
    ): ReadAloudTextChapter? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        // 章节身份必须与请求的书一致；拿错书会让播放器念到别处正文。
        val chapter = chapterDao.getChapter(bookUrl, chapterIndex)
            ?: return@withContext null
        // 未入架书不在数据库里：沿用宿主给的兜底身份，别把正文误判为空。
        val book = bookDao.getBook(bookUrl)
            ?: fallback?.takeIf { it.bookUrl == bookUrl }?.toTransientBook()
            ?: return@withContext null
        val paragraphs = when (val result = TtsChapterUnits.of(book, chapter, CoroutineScope(coroutineContext))) {
            is TtsChapterUnits.Result.Ok ->
                result.units.mapIndexed { index, text ->
                    ReadAloudParagraph(index, text, result.chapterPositions.getOrNull(index))
                }
            TtsChapterUnits.Result.ContentUnavailable,
            TtsChapterUnits.Result.LayoutFailed -> emptyList()
        }
        ReadAloudTextChapter(chapter.index, chapter.title, paragraphs)
    }

    override suspend fun loadBookSnapshot(
        bookUrl: String,
        fallback: ReadAloudBookHint?,
    ): ReadAloudBookSnapshot? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        (bookDao.getBook(bookUrl)
            ?: fallback?.takeIf { it.bookUrl == bookUrl }?.toTransientBook())?.toSnapshot()
    }

    /** 设置只需要名称，不应为一行摘要执行脚本音色目录或请求网络。 */
    override suspend fun loadEngineLabel(
        bookUrl: String?,
        fallback: ReadAloudBookHint?,
    ): String = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val book = bookUrl?.let { url ->
            bookDao.getBook(url) ?: fallback?.takeIf { it.bookUrl == url }?.toTransientBook()
        }
        engineLabel(book)
    }

    private fun engineLabel(book: Book?): String {
        val selection = TtsCacheParams.engineSelection(book)
        return when (TtsCacheParams.kind(book)) {
            TtsCacheParams.Kind.BUILTIN -> context.getString(R.string.tts_builtin_microsoft)
            TtsCacheParams.Kind.SCRIPT -> TtsCacheParams.scriptEngine(book)?.name
                ?: context.getString(R.string.tts_picker_script)
            TtsCacheParams.Kind.HTTP -> selection?.toLongOrNull()?.let { httpTtsDao.getName(it) }
            TtsCacheParams.Kind.SYSTEM -> selection?.let {
                GSON.fromJsonObject<SelectItem<String>>(it).getOrNull()?.title
            }
        }?.takeIf { it.isNotBlank() } ?: context.getString(R.string.system_tts)
    }

    private fun Book.toSnapshot() = ReadAloudBookSnapshot(
        bookUrl = bookUrl,
        name = name,
        author = author,
        origin = origin,
    )

    /** 未入书架书的占位实体：只用于解析引擎与取文案，不落库。 */
    private fun ReadAloudBookHint.toTransientBook() = Book(
        bookUrl = bookUrl,
        name = name,
        author = author,
        // Book.origin 是非空列（默认 loc_book）；hint 允许为空，这里补齐默认值。
        origin = origin ?: BookType.localTag,
    )
}