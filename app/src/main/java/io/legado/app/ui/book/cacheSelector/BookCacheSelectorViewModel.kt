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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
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
    @Volatile
    private var loading = false
    private var loadedBooks: Map<String, Book> = emptyMap()
    private val selectionDraft = savedStateHandle.getStateFlow<ArrayList<String>?>("bcs.selectionDraft", null)

    private val _uiState = MutableStateFlow<BookCacheSelectorUiState>(BookCacheSelectorUiState.Loading)
    private val _groupLoadFailed = MutableStateFlow(false)
    private val _groupRefresh = MutableStateFlow(0L)
    val uiState: StateFlow<BookCacheSelectorUiState> = combine(_uiState, _groupLoadFailed) { state, failed ->
        if (failed && state.canEditSelection) BookCacheSelectorUiState.Error(BookCacheOperation.Load) else state
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BookCacheSelectorUiState.Loading)

    private val _bookItems = MutableStateFlow<List<BookCacheItem>>(emptyList())

    private val _selectedCount = MutableStateFlow(0)
    private val _totalSelectedSize = MutableStateFlow(0L)

    private val searchQuery = savedStateHandle.getStateFlow("bcs.query", "")
    private val selectedGroupId = savedStateHandle.getStateFlow<Long?>("bcs.group", null)
    private val selectedTag = savedStateHandle.getStateFlow<String?>("bcs.tag", null)
    private val filterSheetOpen = savedStateHandle.getStateFlow("bcs.sheet", false)

    internal val filters: StateFlow<BookCacheFilterUiState> = combine(
        searchQuery, selectedGroupId, selectedTag, filterSheetOpen
    ) { query, groupId, tag, sheetOpen ->
        BookCacheFilterUiState(query, groupId, tag, sheetOpen)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        BookCacheFilterUiState(searchQuery.value, selectedGroupId.value, selectedTag.value, filterSheetOpen.value)
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val groupFilters: StateFlow<List<BookCacheGroup>> = _groupRefresh
        .flatMapLatest {
            appDb.bookGroupDao.flowSelect()
                .map { groups ->
                    _groupLoadFailed.value = false
                    groups.filter { it.groupId > 0 && it.groupName.isNotBlank() }
                        .map { BookCacheGroup(it.groupId, it.groupName) }
                }
                .catch { error ->
                    if (error is CancellationException) throw error
                    Log.e(TAG, "Unable to observe cache groups", error)
                    _groupLoadFailed.value = true
                    emit(emptyList())
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 只重算内存结果。切换筛选不扫描缓存目录，也不修改任何选择。
    internal val listState: StateFlow<BookCacheListUiState> = combine(
        _bookItems, filters, groupFilters
    ) { items, filter, groups ->
        val mask = groups.fold(0L) { acc, group -> acc or group.id }
        val visible = filterBookCacheItems(items, filter.query, filter.groupId, mask, filter.tag)
        BookCacheListUiState(
            books = visible,
            hasBooks = items.isNotEmpty(),
            visibleSelectedCount = visible.count { it.isSelected },
            selectedCount = items.count { it.isSelected },
            totalSelectedSize = items.sumOf { if (it.isSelected) it.cacheSize else 0L }
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BookCacheListUiState())

    internal val tagFilters: StateFlow<List<String>> = _bookItems
        .map { items ->
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            items.forEach { bookItem ->
                BookTagHelper.parse(bookItem.customTag).forEach { tag ->
                    val key = tag.lowercase(Locale.ROOT)
                    val previous = counts[key]
                    counts[key] = if (previous == null) tag to 1 else previous.first to previous.second + 1
                }
            }
            counts.values.sortedWith(
                compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }
            ).map { it.first }
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSearchQuery(query: String) {
        savedStateHandle["bcs.query"] = query
    }

    fun selectGroup(groupId: Long?) {
        savedStateHandle["bcs.group"] = groupId
    }

    fun selectTag(tag: String?) {
        savedStateHandle["bcs.tag"] = tag
    }

    fun showFilters() {
        savedStateHandle["bcs.sheet"] = true
    }

    fun dismissFilters() {
        savedStateHandle["bcs.sheet"] = false
    }

    fun resetFilters() {
        setSearchQuery("")
        selectGroup(null)
        selectTag(null)
    }

    init {
        loadBooks()
    }

    fun loadBooks() {
        if (loading || _uiState.value is BookCacheSelectorUiState.Exporting ||
            _uiState.value is BookCacheSelectorUiState.Saving) return
        loading = true
        _uiState.value = BookCacheSelectorUiState.Loading
        _groupRefresh.update { it + 1 }
        // 先读草稿再开始 IO，刷新和进程恢复均保留尚未保存的当前选择。
        val draftUrls = selectionDraft.value?.toSet()
        execute {
            try {
                val books = BookCacheSelectorConfig.getBooksWithCache().distinctBy { it.bookUrl }
                // 子任务失败只退出本次加载，异常交给本层错误状态，不取消整个页面的任务。
                val items = coroutineScope {
                    books.map { book ->
                        async(Dispatchers.IO) {
                            val size = calculateBookCacheSize(book)
                            BookCacheItem(
                                bookUrl = book.bookUrl,
                                name = book.name,
                                author = book.getRealAuthor(),
                                coverPath = book.getDisplayCover(),
                                sourceOrigin = book.origin,
                                group = book.group,
                                customTag = book.customTag,
                                cacheSize = size,
                                formattedSize = ConvertUtils.formatFileSize(size),
                                isSelected = draftUrls?.contains(book.bookUrl)
                                    ?: BookCacheSelectorConfig.isSelected(book)
                            )
                        }
                    }.awaitAll()
                }
                withContext(Dispatchers.Main) {
                    loadedBooks = books.associateBy { it.bookUrl }
                    _bookItems.value = items
                    updateSelectionSummary()
                    _uiState.value = BookCacheSelectorUiState.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to load cache selection", e)
                _uiState.value = BookCacheSelectorUiState.Error(BookCacheOperation.Load)
            } finally {
                loading = false
            }
        }
    }

    fun toggleSelect(bookUrl: String) {
        val bookItem = _bookItems.value.firstOrNull { it.bookUrl == bookUrl } ?: return
        setSelection(setOf(bookUrl), !bookItem.isSelected)
    }

    internal fun toggleVisibleSelection(visibleItems: List<BookCacheItem>) {
        // 使用按钮对应的已展示快照，避免后台筛选尚未发出时批选另一批书。
        setSelection(
            visibleItems.mapTo(HashSet()) { it.bookUrl },
            !visibleItems.all { it.isSelected }
        )
    }

    private fun setSelection(bookUrls: Set<String>, selected: Boolean) {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value || bookUrls.isEmpty()) return
        _bookItems.value = updateBookCacheSelection(_bookItems.value, bookUrls, selected)
        savedStateHandle["bcs.selectionDraft"] = ArrayList(
            _bookItems.value.filter { it.isSelected }.map { it.bookUrl }
        )
        updateSelectionSummary()
    }

    /** 与旧配置格式对接仅发生在后台操作中，UI 修改只维护当前页面草稿。 */
    private fun syncSelectionConfig(selectedUrls: Set<String>, books: Map<String, Book>) {
        // 页面保存的是完整选择；空选择也要清除已失去缓存的历史 URL。
        BookCacheSelectorConfig.deselectAll()
        books.forEach { (url, book) -> BookCacheSelectorConfig.setSelected(book, url in selectedUrls) }
    }

    fun saveSelection() {
        if (!_uiState.value.canEditSelection || _groupLoadFailed.value) return
        _uiState.value = BookCacheSelectorUiState.Saving
        val selectedUrls = _bookItems.value.filter { it.isSelected }.mapTo(HashSet()) { it.bookUrl }
        val books = loadedBooks
        execute {
            try {
                currentCoroutineContext().ensureActive()
                syncSelectionConfig(selectedUrls, books)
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
        val selectedUrls = _bookItems.value.filter { it.isSelected }.mapTo(HashSet()) { it.bookUrl }
        val books = loadedBooks
        val exportContext = context.applicationContext
        // Lazy 确保句柄和完成监听先赋值；任务未进入 block 就取消时也能恢复页面。
        var completionState: BookCacheSelectorUiState = BookCacheSelectorUiState.Idle
        val task = execute(start = CoroutineStart.LAZY) {
            try {
                currentCoroutineContext().ensureActive()
                syncSelectionConfig(selectedUrls, books)
                val selectedBooks = books.values.filter { it.bookUrl in selectedUrls }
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
