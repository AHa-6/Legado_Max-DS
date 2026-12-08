package io.legado.app.ui.book.cacheSelector

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.BookCacheIndex
import io.legado.app.help.storage.BackupManifest
import io.legado.app.help.storage.BackupSensitiveData
import io.legado.app.help.storage.BackupSelectorConfig
import io.legado.app.help.storage.BookCacheSelectorConfig
import io.legado.app.help.storage.ChapterCacheInfo
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.isContentScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class BookCacheItem(
    val book: Book,
    val cacheSize: Long,
    val formattedSize: String,
    val isSelected: Boolean
)

// 缓存索引数据类（BookCacheIndex / ChapterCacheInfo）统一在 io.legado.app.help.storage 中定义，
// 此处不再重复声明，避免两份定义字段不一致导致备份/恢复解析失败

/** 分组筛选里的「未分组」哨兵。真实分组 id 都是非负位掩码，MIN_VALUE 不会撞上。 */
internal const val GROUP_FILTER_NONE = Long.MIN_VALUE

/**
 * 缓存选择页可见列表的裁剪：搜索关键词 + 分组 + 标签，三个条件按「与」叠加。
 *
 * 做成纯函数放在 ViewModel 文件里：搜索词是输入框的临时态，分组/标签是 ViewModel 的
 * 持久态，两个来源在屏幕层合并调用一次即可，省掉屏幕里嵌三层 filter。
 *
 * @param groupId null = 全部；[GROUP_FILTER_NONE] = 未分组；正数为分组位掩码
 * @param groupMask 全部用户分组的位掩码，未分组判定要排除内置的负数组位
 *                  （与书架标签栏 [io.legado.app.ui.main.bookshelf.filterBookshelfTagInfosByGroup] 同口径）
 * @param tag 标签名，大小写不敏感匹配，null = 全部标签
 */
internal fun filterBookCacheItems(
    items: List<BookCacheItem>,
    searchKey: String,
    groupId: Long?,
    groupMask: Long,
    tag: String?,
): List<BookCacheItem> {
    if (searchKey.isBlank() && groupId == null && tag == null) return items
    val key = searchKey.trim()
    return items.filter { item ->
        val book = item.book
        val matchSearch = key.isEmpty() ||
                book.name.contains(key, ignoreCase = true) ||
                book.getRealAuthor().contains(key, ignoreCase = true)
        val matchGroup = when {
            groupId == null -> true
            groupId == GROUP_FILTER_NONE -> (book.group and groupMask) == 0L
            else -> (book.group and groupId) > 0L
        }
        val matchTag = tag == null || BookTagHelper.has(book.customTag, tag)
        matchSearch && matchGroup && matchTag
    }
}

/** 沿用 BaseViewModel 的协程与原选择配置，只提升可恢复的页面状态。 */
class BookCacheSelectorViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : BaseViewModel(application) {

    private companion object {
        const val TAG = "AppTag.BookCacheSelector"
    }

    // 保存成功会导致退出页面，使用不丢失的关键事件，Activity 在 STARTED 时消费。
    private val selectionSavedChannel = Channel<Unit>(Channel.UNLIMITED)
    val selectionSaved = selectionSavedChannel.receiveAsFlow()
    private var exportTask: Coroutine<Unit>? = null

    private val _uiState = MutableStateFlow<BookCacheSelectorUiState>(BookCacheSelectorUiState.Loading)
    private val _groupLoadFailed = MutableStateFlow(false)
    private val _groupRefresh = MutableStateFlow(0L)
    val uiState: StateFlow<BookCacheSelectorUiState> = combine(_uiState, _groupLoadFailed) { state, failed ->
        if (failed && state.canEditSelection) BookCacheSelectorUiState.Error(BookCacheOperation.Load) else state
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BookCacheSelectorUiState.Loading)

    private val _bookItems = MutableStateFlow<List<BookCacheItem>>(emptyList())
    val bookItems: StateFlow<List<BookCacheItem>> = _bookItems.asStateFlow()

    private val _selectedCount = MutableStateFlow(0)
    val selectedCount: StateFlow<Int> = _selectedCount.asStateFlow()

    private val _totalSelectedSize = MutableStateFlow(0L)
    val totalSelectedSize: StateFlow<Long> = _totalSelectedSize.asStateFlow()

    // ── 分组 / 标签筛选 ───────────────────────────────────────────────────
    // 筛选只裁剪内存里的列表，不改 DAO 查询：缓存书籍通常几十到几百本，而 loadBooks()
    // 里每本书的体积都要对缓存目录做一次统计，为切个筛选重跑那套 IO 完全不划算。

    /** 选中分组：null = 全部，[GROUP_FILTER_NONE] = 未分组，其余为具体分组的位掩码。 */
    val selectedGroupId: StateFlow<Long?> = savedStateHandle.getStateFlow("bcs.group", null)

    /** 选中标签：null = 全部标签。 */
    val selectedTag: StateFlow<String?> = savedStateHandle.getStateFlow("bcs.tag", null)

    /**
     * 可供筛选的用户分组。
     *
     * [io.legado.app.data.dao.BookGroupDao.flowSelect] 已按 `order` 返回 `groupId >= 0` 的行；
     * 这里只留 `groupId > 0`——0 号行不是位掩码分组，`book.group and 0` 恒为 0，
     * 选中它只会得到空列表，摆出来是死芯片。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val groupFilters: StateFlow<List<BookGroup>> = _groupRefresh
        .flatMapLatest {
            appDb.bookGroupDao.flowSelect()
                .map { groups ->
                    _groupLoadFailed.value = false
                    groups.filter { it.groupId > 0 && it.groupName.isNotBlank() }
                }
                .catch { error ->
                    if (error is CancellationException) throw error
                    Log.e(TAG, "Unable to observe cache groups", error)
                    _groupLoadFailed.value = true
                    emit(emptyList())
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全部用户分组的位掩码，判定「未分组」用。 */
    val userGroupMask: StateFlow<Long> = groupFilters
        .map { groups -> groups.fold(0L) { acc, group -> acc or group.groupId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /**
     * 当前缓存书籍里出现过的标签，按书量降序排（常用的排前面，横排芯片不用滚太远）。
     *
     * 数据源是 [_bookItems] 而不是全库标签：这一页只筛「有缓存的那些书」，
     * 摆出别的书的标签就是给用户造空结果。同一本书里重复的标签 [BookTagHelper.parse]
     * 已去重，所以每本书每个标签只计一次。
     */
    val tagFilters: StateFlow<List<String>> = _bookItems
        .map { items ->
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            items.forEach { item ->
                BookTagHelper.parse(item.book.customTag).forEach { tag ->
                    val key = tag.lowercase(Locale.ROOT)
                    val old = counts[key]
                    counts[key] = if (old == null) tag to 1 else old.first to old.second + 1
                }
            }
            counts.values
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
                .map { it.first }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectGroup(groupId: Long?) {
        savedStateHandle["bcs.group"] = groupId
    }

    fun selectTag(tag: String?) {
        savedStateHandle["bcs.tag"] = tag
    }

    init {
        loadBooks()
    }

    fun loadBooks() {
        if (_uiState.value is BookCacheSelectorUiState.Exporting ||
            _uiState.value is BookCacheSelectorUiState.Saving) return
        _uiState.value = BookCacheSelectorUiState.Loading
        _groupRefresh.update { it + 1 }
        execute {
            try {
                val books = withContext(Dispatchers.IO) {
                    BookCacheSelectorConfig.getBooksWithCache()
                }

                val items = books.map { book ->
                    async(Dispatchers.IO) {
                        val size = calculateBookCacheSize(book)
                        BookCacheItem(
                            book = book,
                            cacheSize = size,
                            formattedSize = ConvertUtils.formatFileSize(size),
                            isSelected = BookCacheSelectorConfig.isSelected(book)
                        )
                    }
                }.awaitAll()

                _bookItems.value = items
                updateSelectionSummary()
                _uiState.value = BookCacheSelectorUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to load cache selection", e)
                _uiState.value = BookCacheSelectorUiState.Error(BookCacheOperation.Load)
            }
        }
    }

    fun toggleSelect(book: Book) {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        val current = _bookItems.value.toMutableList()
        val index = current.indexOfFirst { it.book.bookUrl == book.bookUrl }
        if (index == -1) return

        val item = current[index]
        val newSelected = !item.isSelected
        current[index] = item.copy(isSelected = newSelected)
        BookCacheSelectorConfig.setSelected(book, newSelected)
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun selectAll() {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        val current = _bookItems.value.map { item ->
            BookCacheSelectorConfig.setSelected(item.book, true)
            item.copy(isSelected = true)
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun selectBooks(books: List<Book>) {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        val bookUrls = books.map { it.bookUrl }.toHashSet()
        if (bookUrls.isEmpty()) return
        val current = _bookItems.value.map { item ->
            if (item.book.bookUrl in bookUrls) {
                BookCacheSelectorConfig.setSelected(item.book, true)
                item.copy(isSelected = true)
            } else {
                item
            }
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun deselectAll() {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        val current = _bookItems.value.map { item ->
            BookCacheSelectorConfig.setSelected(item.book, false)
            item.copy(isSelected = false)
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun deselectBooks(books: List<Book>) {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        val bookUrls = books.map { it.bookUrl }.toHashSet()
        if (bookUrls.isEmpty()) return
        val current = _bookItems.value.map { item ->
            if (item.book.bookUrl in bookUrls) {
                BookCacheSelectorConfig.setSelected(item.book, false)
                item.copy(isSelected = false)
            } else {
                item
            }
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun isAllSelected(): Boolean {
        return _bookItems.value.isNotEmpty() && _bookItems.value.all { it.isSelected }
    }

    fun isAllSelected(items: List<BookCacheItem>): Boolean {
        return items.isNotEmpty() && items.all { it.isSelected }
    }

    fun saveSelection() {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        _uiState.value = BookCacheSelectorUiState.Saving
        execute {
            try {
                // 空集合必须照常写回，保留原配置格式与选择 key。
                BookCacheSelectorConfig.save()
                _uiState.value = BookCacheSelectorUiState.Idle
                selectionSavedChannel.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to save cache selection", e)
                _uiState.value = BookCacheSelectorUiState.Error(BookCacheOperation.Save)
            }
        }
    }

    fun dismissMessage() {
        if (_uiState.value is BookCacheSelectorUiState.ExportComplete) {
            _uiState.value = BookCacheSelectorUiState.Idle
        }
    }

    fun cancelExport() {
        val task = exportTask ?: return
        _uiState.update { current ->
            if (current is BookCacheSelectorUiState.Exporting) current.copy(isCancelling = true) else current
        }
        task.cancel()
    }

    private fun updateExportProgress(state: BookCacheSelectorUiState.Exporting) {
        // 阻塞文件操作结束前可能还收到阶段更新，保留取消中状态到实际收尾结束。
        _uiState.update { current ->
            if (current is BookCacheSelectorUiState.Exporting && current.isCancelling) current else state
        }
    }

    fun exportSelectedBooks(context: Context, targetUri: Uri) {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value || _selectedCount.value == 0) return
        _uiState.value = BookCacheSelectorUiState.Exporting()
        val exportContext = context.applicationContext
        // Lazy 确保句柄和完成监听先赋值；任务未进入 block 就取消时也能恢复页面。
        var completionState: BookCacheSelectorUiState = BookCacheSelectorUiState.Idle
        val task = execute(start = CoroutineStart.LAZY) {
            try {
                currentCoroutineContext().ensureActive()
                val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
                check(selectedBooks.isNotEmpty()) { "No cached books selected" }

                val cacheDir = File(BookHelp.cachePath)
                check(cacheDir.isDirectory) { "Cache folder unavailable" }

                val timestamp = LocalDateTime.now().format(
                    DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
                )
                val zipName = "书籍缓存${timestamp}.zip"

                // 临时目录：先拷贝缓存文件 + 索引，再打包
                val tempDir = File(appCtx.cacheDir, "book_cache_export")
                    .createFolderIfNotExist()

                try {
                    val bookCacheIndexList = mutableListOf<BookCacheIndex>()
                    val bookCacheBooks = mutableListOf<Book>()
                    val allChapters = mutableListOf<BookChapter>()
                    val zipSources = mutableListOf<File>()
                    // book_cache 子目录
                    val tempCacheDir = File(tempDir, "book_cache").createFolderIfNotExist()

                    selectedBooks.forEachIndexed { index, book ->
                        currentCoroutineContext().ensureActive()
                        updateExportProgress(BookCacheSelectorUiState.Exporting(
                            stage = BookCacheExportStage.Copying,
                            current = index + 1,
                            total = selectedBooks.size,
                            bookName = book.name
                        ))

                        try {
                            val folderName = book.getFolderName()
                            val bookFolder = File(cacheDir, folderName)
                            if (!bookFolder.exists() || !bookFolder.isDirectory) return@forEachIndexed

                            val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl)
                            val chapterMap = chapterList.associateBy { it.index }
                            allChapters.addAll(chapterList)

                            val chapterCacheInfos = mutableListOf<ChapterCacheInfo>()
                            bookFolder.listFiles()?.forEach { file ->
                                if (file.isFile && file.name.endsWith(".nb")) {
                                    parseChapterFileName(file.name, chapterMap)?.let {
                                        chapterCacheInfos.add(it)
                                    }
                                }
                            }

                            bookCacheIndexList.add(
                                BookCacheIndex(
                                    bookUrl = book.bookUrl,
                                    bookName = book.name,
                                    author = book.author ?: "",
                                    folderName = folderName,
                                    chapters = chapterCacheInfos.sortedBy { it.index }
                                )
                            )

                            // 拷贝到临时目录
                            val targetBookDir = File(tempCacheDir, folderName)
                                .createFolderIfNotExist()
                            bookFolder.copyRecursively(targetBookDir, overwrite = true)
                            bookCacheBooks.add(book)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // 单本失败也反馈失败，不能打包不完整副本后报成功。
                            throw e
                        }
                    }

                    // 写索引文件到临时目录
                    if (tempCacheDir.exists()) {
                        zipSources.add(tempCacheDir)
                    }

                    if (bookCacheIndexList.isNotEmpty()) {
                        val indexFile = File(tempDir, "bookCacheIndex.json")
                        indexFile.writeText(GSON.toJson(bookCacheIndexList))
                        zipSources.add(indexFile)
                        val booksFile = File(tempDir, "bookCacheBooks.json")
                        booksFile.writeText(GSON.toJson(bookCacheBooks))
                        zipSources.add(booksFile)
                    }
                    if (allChapters.isNotEmpty()) {
                        val chapterFile = File(tempDir, "bookChapterCache.json")
                        chapterFile.writeText(GSON.toJson(allChapters))
                        zipSources.add(chapterFile)
                    }

                    // 打包为 zip
                    currentCoroutineContext().ensureActive()
                    check(bookCacheBooks.size == selectedBooks.size) { "Selected cache is no longer available" }
                    updateExportProgress(BookCacheSelectorUiState.Exporting(stage = BookCacheExportStage.Packing))
                    // 独立本地导出沿用本地目标的变量选择；只过滤已写入的副本。
                    val sensitive = BackupSelectorConfig.getSensitiveSelection(
                        BackupSelectorConfig.Scope.Local,
                    ).copy(includeCredentials = true, includeSourceVariables = true)
                    BackupSensitiveData.filterExportDirectory(tempDir, sensitive)
                    BackupSensitiveData.metadata(sensitive)?.let { metadata ->
                        val manifest = BackupManifest(
                            createdAt = System.currentTimeMillis(),
                            scope = "local",
                            entries = zipSources.map { file ->
                                if (file.isDirectory) BackupManifest.dirEntry(file.name, file)
                                else BackupManifest.fileEntry(file.name, BackupManifest.KIND_DB, file)
                            },
                            sensitiveData = metadata,
                        )
                        val manifestFile = File(tempDir, BackupManifest.FILE_NAME)
                        BackupManifest.write(manifestFile, manifest)
                        zipSources.add(manifestFile)
                    }
                    val tempZip = File(tempDir, zipName)
                    ZipUtils.zipFiles(zipSources, tempZip)

                    // 写入目标位置
                    currentCoroutineContext().ensureActive()
                    updateExportProgress(BookCacheSelectorUiState.Exporting(stage = BookCacheExportStage.Writing))
                    writeZipToTarget(exportContext, targetUri, tempZip, zipName)
                    currentCoroutineContext().ensureActive()
                } finally {
                    tempDir.deleteRecursively()
                }

                completionState = BookCacheSelectorUiState.ExportComplete
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to export selected caches", e)
                completionState = BookCacheSelectorUiState.Error(BookCacheOperation.Export)
            }
        }
        exportTask = task
        task.invokeOnCompletion { cause ->
            if (exportTask === task) {
                exportTask = null
                _uiState.value = if (cause is CancellationException) BookCacheSelectorUiState.Idle else completionState
            }
        }
        task.start()
    }

    private fun writeZipToTarget(
        context: Context, targetUri: Uri, zipFile: File, zipName: String
    ) {
        if (targetUri.isContentScheme()) {
            val targetDir = requireNotNull(DocumentFile.fromTreeUri(context, targetUri))
            val docFile = targetDir.findFile(zipName)
                ?: targetDir.createFile("application/zip", zipName)
                ?: error("Unable to create exported ZIP")
            requireNotNull(context.contentResolver.openOutputStream(docFile.uri)).use { output ->
                zipFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
        } else {
            zipFile.copyTo(File(targetUri.path!!, zipName), overwrite = true)
        }
    }

    private fun parseChapterFileName(
        fileName: String,
        chapterMap: Map<Int, BookChapter>
    ): ChapterCacheInfo? {
        if (!fileName.endsWith(".nb")) return null

        val nameWithoutExt = fileName.removeSuffix(".nb")
        val parts = nameWithoutExt.split("-")
        if (parts.size != 2) return null

        val index = parts[0].toIntOrNull() ?: return null
        val titleMD5 = parts[1]
        val chapter = chapterMap[index] ?: return null

        return ChapterCacheInfo(
            index = index,
            title = chapter.title,
            titleMD5 = titleMD5,
            fileName = fileName
        )
    }

    private fun updateSelectionSummary() {
        val items = _bookItems.value
        val selected = items.filter { it.isSelected }
        _selectedCount.value = selected.size
        _totalSelectedSize.value = selected.sumOf { it.cacheSize }
    }

    private suspend fun calculateBookCacheSize(book: Book): Long {
        val cacheDir = File(BookHelp.cachePath, book.getFolderName())
        return calculateDirSize(cacheDir)
    }

    private suspend fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var size = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val current = stack.removeLast()
            val files = current.listFiles() ?: error("Cache directory is not readable")
            files.forEach { file ->
                if (file.isFile) {
                    size += file.length()
                } else if (file.isDirectory) {
                    stack.addLast(file)
                }
            }
        }
        return size
    }
}
