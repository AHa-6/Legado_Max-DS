package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.RhinoInterruptError
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageFormatDetector
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("unused", "ConstPropertyName")
object BookHelp {
    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private val downloadImages = ConcurrentHashMap<String, Mutex>()

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    /**
     * 单本书的缓存目录
     */
    fun getCacheDir(book: Book): File = downloadDir.getFile(cacheFolderName, book.getFolderName())

    fun clearCache() {
        // 先停缓存任务，再释放 media3 缓存实例（实例持有目录锁），最后删目录
        CacheBook.close()
        ExoPlayerHelper.releaseAllBookCaches()
        FileUtils.delete(
            FileUtils.getPath(downloadDir, cacheFolderName),
        )
        CacheQualityStore.clear()
    }

    fun clearCache(book: Book) {
        CacheBook.cacheBookMap[book.bookUrl]?.stop()
        ExoPlayerHelper.releaseBookCaches(book)
        val filePath = FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName())
        FileUtils.delete(filePath)
        CacheQualityStore.removeBook(book.bookUrl)
    }

    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName,
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName,
        )
        // 整个目录要挪走：先释放旧路径的缓存实例，否则新路径会再建一个实例指向同一物理目录
        ExoPlayerHelper.releaseBookMediaCacheOf(File(oldFolderPath))
        FileUtils.move(oldFolderPath, newFolderPath)
    }

    /**
     * 创建目录刷新时的章节缓存迁移器
     */
    fun createChapterCacheMigrator(
        book: Book,
        oldChapters: List<BookChapter>,
    ): ChapterCacheMigrator = ChapterCacheMigrator(
        FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName()),
        oldChapters,
    )

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            appDb.bookDao.all.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    // 有缓存清单说明是"书已从书架删除、只剩缓存"的目录：
                    // 缓存管理页还要靠它列出这书并支持"加入书架/使用缓存"，不能当无效缓存清掉
                    if (!bookFolderNames.contains(bookFile.name) &&
                        !CacheManifestHelper.hasManifest(bookFile)
                    ) {
                        // 删目录前先放掉 media3 缓存实例，否则实例会一直指向已删除的目录
                        ExoPlayerHelper.releaseBookMediaCacheOf(bookFile)
                        FileUtils.delete(bookFile.absolutePath)
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
        }
    }

    // 清除已经看过的漫画数据
    private fun clearComicCache(book: Book) {
        // 只处理漫画
        // 为0的时候，不清除已缓存数据
        if (!book.isImage || AppConfig.imageRetainNum == 0) {
            return
        }
        // 向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - AppConfig.imageRetainNum
        val endIndex = book.durChapterIndex + AppConfig.preDownloadNum
        val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex)
        val imgNames = hashSetOf<String>()
        // 获取需要保留章节的图片信息
        chapterList.forEach {
            val content = getContent(book, it)
            if (content != null) {
                val matcher = AppPattern.imgPattern.matcher(content)
                while (matcher.find()) {
                    val src = matcher.group(1) ?: continue
                    val mSrc = NetworkUtils.getAbsoluteURL(it.url, src)
                    imgNames.add("${MD5Utils.md5Encode16(mSrc)}.${getImageSuffix(mSrc)}")
                }
            }
        }
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName,
        ).listFiles()?.forEach { imgFile ->
            if (!imgNames.contains(imgFile.name)) {
                imgFile.delete()
            }
        }
    }

    suspend fun saveContent(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
    ) {
        try {
            if (!saveDownloadedText(book, bookChapter, content)) return
            postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
        } catch (e: Throwable) {
            e.printStackTrace()
            AppLog.put("保存正文失败 ${book.name} ${bookChapter.title}", e)
        }
    }

    /** 只检查已完整获取的正文。无下一页规则的懒加载分支原本不写文件，也应提示异常。 */
    internal fun excludeDownloadedText(book: Book, chapter: BookChapter, content: String): Boolean {
        chapter.cacheQualityExcluded = false
        if (!book.isOnLineTxt || chapter.isVolume) return false
        val settings = CacheQualityStore.settings()
        val discard = runCatching { settings.shouldDiscardDownload(content) }
            .onFailure { AppLog.put("AppTag.BookHelp: check downloaded text", it) }
            .getOrDefault(false)
        if (!discard || CacheQualityStore.settings() != settings) return false
        chapter.cacheQualityExcluded = true
        if (chapter.deferCacheCleanup) {
            // 任务仍可能检查该章是否缺失。先留到批次结束，不发成功事件、不更新字数。
            savePendingChapter(File(getCacheDir(book), chapter.getFileName()), content) {
                hasContent(book, chapter)
            }
        } else {
            runCatching {
                CacheQualityStore.partiallyCleared(
                    CacheQualityCheck(book.bookUrl, 1, System.currentTimeMillis(), settings, autoCleared = 1),
                    emptySet(),
                )
            }.onFailure { AppLog.put("AppTag.BookHelp: record cache exclusion", it) }
        }
        return true
    }

    /** 返回值表示是否应计入缓存。用户编辑、反转和本地书仍直接走 saveText。 */
    internal fun saveDownloadedText(book: Book, chapter: BookChapter, content: String): Boolean {
        if (excludeDownloadedText(book, chapter, content)) return false
        saveText(book, chapter, content)
        return true
    }

    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String,
    ) {
        if (content.isEmpty()) return
        // 不能在文件刚创建或截断、尚未写完时被质量检查当作空正文删除。
        synchronized(chapterTextLock) {
            FileUtils.createFileIfNotExist(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                bookChapter.getFileName(),
            ).writeText(content)
        }
        if (book.isOnLineTxt && AppConfig.tocCountWords) {
            val wordCount = StringUtils.wordCountFormat(content.length)
            bookChapter.wordCount = wordCount
            appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, wordCount)
        }
    }

    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> = flow {
        val matcher = AppPattern.imgPattern.matcher(content)
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
            emit(mSrc)
        }
    }

    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = AppConfig.threadCount,
    ) = coroutineScope {
        flowImages(bookChapter, content).onEachParallel(concurrency) { mSrc ->
            // 预下载单张失败只记日志：一张图的异常不能打断整章的并行预下载；取消异常必须重抛
            try {
                saveImage(bookSource, book, mSrc, bookChapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("${book.name} ${bookChapter.title} 图片预下载失败 $mSrc ${e.localizedMessage}")
            }
        }.collect()
    }

    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null,
    ) {
        val target = getImage(book, src)
        if (target.length() > 0) {
            return
        }
        val mutex = synchronized(this) {
            downloadImages.getOrPut(src) { Mutex() }
        }
        mutex.lock()
        try {
            if (target.length() > 0) {
                return
            }
            try {
                val analyzeUrl = AnalyzeUrl(
                    src,
                    source = bookSource,
                    coroutineContext = currentCoroutineContext(),
                )
                if (ImageUtils.skipDecode(bookSource, isCover = false) &&
                    !analyzeUrl.urlNoQuery.startsWith("data:", ignoreCase = true)
                ) {
                    // 无解密规则且非 data: 内联图：流式写盘，避免大图整份进入内存
                    val response = analyzeUrl.getResponseAwait()
                    val written = response.use { resp ->
                        writeImageFile(target, resp.body.byteStream())
                    }
                    if (written && book.isImage && !validateImageFile(target)) {
                        target.delete()
                        AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                    }
                } else {
                    val bytes = analyzeUrl.getByteArrayAwait()
                    // 某些图片被加密，需要进一步解密
                    val decoded = runScriptWithContext {
                        ImageUtils.decode(
                            src,
                            bytes,
                            isCover = false,
                            bookSource,
                            book,
                        )
                    }
                    if (decoded != null) {
                        if (checkImage(decoded)) {
                            writeImage(book, src, decoded)
                        } else if (!book.isImage) {
                            // 文本模式沿用旧策略：坏数据也写盘，下次打开直接快速失败，不再重复下载
                            writeImage(book, src, decoded)
                        } else {
                            AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is RhinoInterruptError && e.cause is CancellationException) {
                    return
                }
                currentCoroutineContext().ensureActive()
                val msg = "${book.name} ${chapter?.title} 图片 $src 下载失败\n${e.localizedMessage}"
                AppLog.put(msg, e)
            }
        } finally {
            downloadImages.remove(src)
            mutex.unlock()
        }
    }

    fun getImage(book: Book, src: String): File = downloadDir.getFile(
        cacheFolderName,
        book.getFolderName(),
        cacheImageFolderName,
        "${MD5Utils.md5Encode16(src)}.${getImageSuffix(src)}",
    )

    /**
     * 原子写入书籍图片缓存，避免并发读取方看到半截文件。
     */
    @Synchronized
    fun writeImageFile(target: File, bytes: ByteArray): Boolean {
        if (target.length() > 0) {
            return false
        }
        target.parentFile?.mkdirs()
        val temp = File("${target.absolutePath}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            temp.delete()
            return false
        }
        return true
    }

    /**
     * 流式写入大图：下载在锁外进行，仅最终改名时短暂同步。
     */
    fun writeImageFile(target: File, input: InputStream): Boolean {
        if (target.length() > 0) {
            return false
        }
        target.parentFile?.mkdirs()
        val temp = File("${target.absolutePath}.${Thread.currentThread().id}.tmp")
        try {
            temp.outputStream().use { output -> input.copyTo(output) }
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        if (temp.length() == 0L) {
            temp.delete()
            return false
        }
        synchronized(this) {
            if (target.length() > 0) {
                temp.delete()
                return false
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
            return true
        }
    }

    /** 落盘后的图片有效性校验，允许 SVG 和 API 28+ 可播放的动画 WebP。 */
    fun validateImageFile(file: File): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth >= 1 || op.outHeight >= 1) return true
        if (SvgUtils.getSize(file.absolutePath) != null) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(ImageFormatDetector.HEADER_SIZE)
                input.read(header) >= 21 && ImageFormatDetector.isAnimatedWebp(header)
            }
        }.getOrDefault(false)
    }

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        writeImageFile(getImage(book, src), bytes)
    }

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean = getImage(book, src).length() > 0

    fun getImageSuffix(src: String): String = UrlUtil.getSuffix(src, "jpg")

    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 获取本地书籍文件的ParcelFileDescriptor
     *
     * @param book
     * @return
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun getChapterFiles(book: Book): HashSet<String> {
        val fileNames = hashSetOf<String>()
        if (book.isLocalTxt) {
            return fileNames
        }
        FileUtils.createFolderIfNotExist(
            downloadDir,
            subDirs = arrayOf(cacheFolderName, book.getFolderName()),
        ).list()?.let {
            fileNames.addAll(it)
        }
        return fileNames
    }

    /**
     * 批量获取指定书籍的缓存文件
     * 只扫描指定的文件夹列表，避免扫描整个book_cache目录
     * 用于优化离线缓存界面的加载速度
     * @param folderNames 需要扫描的文件夹名列表
     * @return Map<文件夹名, 文件列表>
     */
    fun getCacheFiles(folderNames: Set<String>): Map<String, HashSet<String>> {
        val result = mutableMapOf<String, HashSet<String>>()
        if (folderNames.isEmpty()) return result

        val cacheDir = File(downloadDir, cacheFolderName)
        if (!cacheDir.exists() || !cacheDir.isDirectory) {
            return result
        }

        folderNames.forEach { folderName ->
            val bookFolder = File(cacheDir, folderName)
            if (bookFolder.exists() && bookFolder.isDirectory) {
                val files = hashSetOf<String>()
                bookFolder.list()?.let { files.addAll(it) }
                result[folderName] = files
            }
        }
        return result
    }

    /**
     * 检测该章节是否下载
     */
    fun hasContent(book: Book, bookChapter: BookChapter): Boolean {
        if (book.isVideo || book.isAudio) {
            // 音视频章节的离线内容是媒体文件：判定要走"缓存时用的那个地址"，
            // 章节表里的地址可能已过期或被新解析结果覆盖，只看它会误判成没缓存
            return CacheManifestHelper.cachedMediaUrl(book, bookChapter) != null
        }
        return if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) {
            true
        } else {
            // 标题/序号被目录刷新改过时，缓存文件名对不上当前章节，交给清单按缓存当时的名字找回
            CacheManifestHelper.cachedTextFileName(book, bookChapter) != null
        }
    }

    /**
     * 检测图片是否下载
     */
    fun hasImageContent(book: Book, bookChapter: BookChapter): Boolean {
        if (!hasContent(book, bookChapter)) {
            return false
        }
        var ret = true
        getContent(book, bookChapter)?.let {
            val matcher = AppPattern.imgPattern.matcher(it)
            while (matcher.find()) {
                val src = matcher.group(1)!!
                val image = getImage(book, src)
                if (!image.exists()) {
                    ret = false
                    continue
                }
                if (!validateImageFile(image)) {
                    ret = false
                    image.delete()
                }
            }
        }
        return ret
    }

    private fun checkImage(bytes: ByteArray): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            if (SvgUtils.getSize(ByteArrayInputStream(bytes)) != null) return true
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            return ImageFormatDetector.isAnimatedWebp(bytes)
        }
        return true
    }

    /**
     * 读取章节内容。只有阅读及其预下载传入 [checkQuality]，导出等读取不触发清理。
     * 异常空文件保留空字符串作为显示副本，避免被当作缺章立即重新下载。
     */
    fun getContent(book: Book, bookChapter: BookChapter, checkQuality: Boolean = false): String? {
        if (checkQuality) bookChapter.cacheQualityExcluded = false
        // 标题/序号变过时按当前名字找不到文件，清单里记着缓存当时的名字
        val file = CacheManifestHelper.cachedTextFile(book, bookChapter) ?: downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        )
        if (file.exists()) {
            // 与写入/删除共用锁，不能把刚截断、尚未写完的文件误判为空正文。
            val string = synchronized(chapterTextLock) {
                file.takeIf(File::isFile)?.readText()
            } ?: return null
            if (checkQuality && book.isOnLineTxt && !bookChapter.isVolume) {
                val settings = CacheQualityStore.settings()
                val excluded = runCatching { settings.shouldDiscardDownload(string) }
                    .onFailure { AppLog.put("AppTag.BookHelp: check cached reading text", it) }
                    .getOrDefault(false)
                if (excluded && CacheQualityStore.settings() == settings) {
                    bookChapter.cacheQualityExcluded = true
                    ReadBook.skipAutoDownload(book.bookUrl, bookChapter.index)
                    CacheBook.checkReadingCache(book)
                    return string
                }
            }
            if (string.isEmpty()) {
                return null
            }
            return string
        }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && book.isEpub) {
                saveText(book, bookChapter, string)
            }
            return string
        }
        return null
    }

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        FileUtils.createFileIfNotExist(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        ).delete()
        // 删掉缓存后清单里的"已缓存"要与实际一致
        CacheManifestHelper.refreshAsync(book)
    }

    /**
     * 设置是否禁用正文的去除重复标题,针对单个章节
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val fileName = bookChapter.getFileName("nr")
        val contentProcessor = ContentProcessor.get(book)
        if (removeSameTitle) {
            val path = FileUtils.getPath(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName,
            )
            contentProcessor.removeSameTitleCache.remove(fileName)
            File(path).delete()
        } else {
            FileUtils.createFileIfNotExist(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName,
            )
            contentProcessor.removeSameTitleCache.add(fileName)
        }
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        val path = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName("nr"),
        )
        return !File(path).exists()
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String = name
        .replace(AppPattern.nameRegex, "")
        .trim { it <= ' ' }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String = author
        .replace(AppPattern.authorRegex, "")
        .trim { it <= ' ' }

    /**
     * 根据目录名获取当前章节
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0,
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = ChapterTitleMatcher.chapterNum(oldDurChapterName)
        val oldName = ChapterTitleMatcher.pureName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        val durIndex =
            if (oldChapterListSize == 0) {
                oldDurChapterIndex
            } else {
                oldDurChapterIndex * oldChapterListSize / newChapterSize
            }
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = 0
        var newNum = 0
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val newName = ChapterTitleMatcher.pureName(newChapterList[i].title)
                val temp = ChapterTitleMatcher.similarity(oldName, newName)
                if (temp > nameSim) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim < 0.96 && oldChapterNum > 0) {
            for (i in min..max) {
                val temp = ChapterTitleMatcher.chapterNum(newChapterList[i].title)
                if (temp == oldChapterNum) {
                    newNum = temp
                    newIndex = i
                    break
                } else if (abs(temp - oldChapterNum) < abs(newNum - oldChapterNum)) {
                    newNum = temp
                    newIndex = i
                }
            }
        }
        return if (nameSim > 0.96 || abs(newNum - oldChapterNum) < 1) {
            newIndex
        } else {
            min(max(0, newChapterList.size - 1), oldDurChapterIndex)
        }
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>,
    ): Int = oldBook.run {
        getDurChapter(durChapterIndex, durChapterTitle, newChapterList, totalChapterNum)
    }
}
