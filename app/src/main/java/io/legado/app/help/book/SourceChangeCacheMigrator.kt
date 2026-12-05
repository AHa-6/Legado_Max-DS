package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.config.AppConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * 整书换源时的章节缓存迁移器
 *
 * 换源会同时换掉 bookUrl：缓存目录名（书名 + bookUrl 的 md5）与章节缓存文件名（序号 + 标题 md5）
 * 都会变，旧书源已缓存的正文在新书源下既读不到、也不算"已缓存"，还会在缓存管理页留成孤儿目录。
 * 这里在换源落库前把旧目录按"同一章"搬到新书源名下：
 * - 全部缓存一一匹配且改名不会碰撞时，可整体搬到尚不存在的新目录；其余情况逐章迁移；
 * - 章节配对方式由用户当场选（见 [MODE_NONE]/[MODE_INDEX]/[MODE_TITLE]），
 *   按标题配时纯名对不上再按章节序号 + 标题相似度兜底，仍匹配不到就不迁——串章比不迁更糟；
 * - 迁移完成后重写新书的缓存清单，缓存管理页的"已缓存"与磁盘保持一致。
 *
 * 只处理在线文本：漫画按图片地址、音视频按媒体地址做缓存 key，换源后地址全变，迁移没有意义。
 * 单章换源不走这里（它只换章节地址，书籍与缓存目录都不变）。
 */
internal object SourceChangeCacheMigrator {

    /** 不迁移：旧缓存原样留在原书源目录 */
    const val MODE_NONE = 0

    /** 按章节顺序一一对应迁移，不看标题；适合同一本书两边目录顺序一致的情况 */
    const val MODE_INDEX = 1

    /** 按去掉"第X章"写法差异后的章节标题配对，标题对不上的不迁移 */
    const val MODE_TITLE = 2

    /** 序号相同也只是"可能是同一章"：纯章节名相似度低于该值就不迁移 */
    private const val MIN_NUM_MATCH_SIMILARITY = 0.5

    /** 与 BookHelp 的图片缓存目录同名；图片文件名是图片地址的 md5，正文一起搬走后仍能对上 */
    private const val IMAGE_FOLDER_NAME = "images"

    private const val NR_SUFFIX = ".nr"

    /**
     * 在换源数据写入前统一迁移阅读状态、显示标题与章节缓存。
     *
     * Book 是 Room Entity，不能在其方法内查书源替换规则；规则查询和标题格式化
     * 留在 help 层。调用方应在 IO 协程内、替换旧书/旧目录之前调用本方法。
     */
    suspend fun migrateBook(oldBook: Book, newBook: Book, newChapters: List<BookChapter>): Int {
        val coroutineContext = currentCoroutineContext()
        coroutineContext.ensureActive()
        oldBook.migrateTo(newBook, newChapters)
        if (newChapters.isNotEmpty()) {
            val currentChapter = newChapters.getOrNull(newBook.durChapterIndex)
            if (currentChapter != null) {
                newBook.durChapterTitle = currentChapter.getDisplayTitle(
                    ContentProcessor.get(newBook.name, newBook.origin).getTitleReplaceRules(),
                    oldBook.getUseReplaceRule(),
                    replaceBook = oldBook.toReplaceBook(),
                )
            }
        }
        coroutineContext.ensureActive()
        return migrate(oldBook, newBook, newChapters)
    }

    /**
     * 把 [oldBook] 已缓存的正文迁移到 [newBook]，[newChapters] 是新书源解析出的目录
     *
     * 需在旧章节被删除前调用（章节标题与序号都取自旧章节表）。
     *
     * @return 迁移成功的章节数
     */
    suspend fun migrate(oldBook: Book, newBook: Book, newChapters: List<BookChapter>): Int {
        val coroutineContext = currentCoroutineContext()
        coroutineContext.ensureActive()
        val mode = AppConfig.changeSourceMigrateMode
        if (mode == MODE_NONE || !newBook.canMigrateChapterCache()) return 0
        if (newChapters.isEmpty() || oldBook.bookUrl == newBook.bookUrl) return 0
        val movedFiles = mutableListOf<Pair<File, File>>()
        var oldManifestChapters: List<BookChapter>? = null
        return try {
            val oldDir = BookHelp.getCacheDir(oldBook)
            if (!oldDir.exists()) return 0
            if (!oldDir.isDirectory) throw IOException("旧缓存路径不是目录: ${oldDir.absolutePath}")
            val cachedChapters = cachedChapters(oldBook)
            coroutineContext.ensureActive()
            if (cachedChapters.isEmpty()) return 0
            // 旧正文可能仍使用清单中的历史文件名；刷新时不能用现目录标题覆盖这份映射。
            val manifestChapters = CacheManifestHelper.read(oldBook)?.let {
                CacheManifestHelper.toChapters(it)
            }
            oldManifestChapters = manifestChapters
            val migrated = migrateFiles(
                oldDir, BookHelp.getCacheDir(newBook), cachedChapters, newChapters, mode,
                checkCancellation = { coroutineContext.ensureActive() },
                movedFiles = movedFiles,
            )
            coroutineContext.ensureActive()
            if (migrated > 0) {
                if (oldDir.exists() && oldDir.isDirectory) {
                    if (manifestChapters != null) {
                        CacheManifestHelper.refresh(oldBook, manifestChapters)
                    } else {
                        CacheManifestHelper.refresh(oldBook)
                    }
                    coroutineContext.ensureActive()
                }
                CacheManifestHelper.refresh(newBook, newChapters)
                // refresh 内部含 runCatching，需再次确认取消，避免调用方继续写入换源数据。
                coroutineContext.ensureActive()
                val modeName = if (mode == MODE_INDEX) "序号" else "标题"
                AppLog.putReaderDebug("换源: 按${modeName}迁移了${migrated}个章节的缓存到新书源")
            }
            migrated
        } catch (e: CancellationException) {
            rollbackMigration(oldBook, oldManifestChapters, movedFiles)
            throw e
        } catch (e: Exception) {
            rollbackMigration(oldBook, oldManifestChapters, movedFiles)
            // 预检与执行之间仍可能丢失目录权限；缓存失败不能阻断书籍换源。
            AppLog.put("换源迁移缓存失败 ${oldBook.name}\n${e.localizedMessage}", e)
            0
        }
    }

    /**
     * 旧书里确实有缓存文件的章节（按章节顺序）
     *
     * 换源前用它判断"有没有东西可迁"，没有就不必弹窗打扰用户。
     */
    fun cachedChapters(oldBook: Book): List<CachedChapter> {
        if (!oldBook.canMigrateChapterCache()) return emptyList()
        val oldDir = BookHelp.getCacheDir(oldBook)
        if (!oldDir.exists()) return emptyList()
        if (!oldDir.isDirectory) throw IOException("旧缓存路径不是目录: ${oldDir.absolutePath}")
        val oldFileNames = oldDir.list()?.toHashSet()
            ?: throw IOException("无法读取旧缓存目录: ${oldDir.absolutePath}")
        if (oldFileNames.isEmpty()) return emptyList()
        val oldChapters = appDb.bookChapterDao.getChapterList(oldBook.bookUrl)
            .filterNot { it.isVolume }
        if (oldChapters.isEmpty()) return emptyList()
        // 旧目录可能被目录刷新改过文件名，实际落盘的名字以清单兜底（见 cachedTextFileName）
        val manifest = CacheManifestHelper.read(oldBook)
        return oldChapters.mapIndexedNotNull { realIndex, chapter ->
            val fileName =
                CacheManifestHelper.cachedTextFileName(oldBook, chapter, manifest, oldFileNames)
                    ?: return@mapIndexedNotNull null
            CachedChapter(chapter, realIndex, fileName)
        }
    }

    /**
     * 迁移的主体：先按章节内容配对，再搬文件
     *
     * 目录与章节都由调用方给出，方便单独验证"配对 + 改名"这一段。
     *
     * @param cachedChapters 旧书里确实有缓存文件的章节（附带缓存当时的文件名）
     * @return 迁移成功的章节数
     */
    internal fun migrateFiles(
        oldDir: File,
        newDir: File,
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
        checkCancellation: () -> Unit = {},
        movedFiles: MutableList<Pair<File, File>> = mutableListOf(),
    ): Int {
        try {
            checkCancellation()
            if (mode == MODE_NONE || cachedChapters.isEmpty()) return 0
            val plan = buildMatchPlan(cachedChapters, newChapters, mode, checkCancellation)
            if (plan.isEmpty()) return 0
            val cachedFileNames = cachedChapters.map { it.fileName }
            val cachedFileNameSet = cachedFileNames.toSet()
            val plannedFileNames = plan.map { it.second }
            val diskFileNames = oldDir.list()?.toSet()
                ?: throw IOException("无法读取旧缓存目录: ${oldDir.absolutePath}")
            val diskTextFileNames = diskFileNames.filter { it.endsWith(".nb") }.toSet()
            val canMoveWholeDir = cachedFileNames.size == cachedFileNameSet.size &&
                plannedFileNames.size == cachedFileNames.size &&
                plannedFileNames.toSet() == cachedFileNameSet &&
                diskTextFileNames == cachedFileNameSet &&
                plan.all { (chapter, oldName) ->
                    val targetName = chapter.getFileName()
                    targetName == oldName || targetName !in diskFileNames
                }
            // 未匹配正文、历史孤儿文件或改名碰撞都走独立目录逐章迁移；否则整目录搬后，
            // 一个旧章节可能被当作另一个新章节的已缓存正文，或抢占其改名目标。
            val movedWholeDir = canMoveWholeDir && oldDir.absolutePath != newDir.absolutePath &&
                !newDir.exists() && oldDir.renameTo(newDir)
            if (movedWholeDir) movedFiles.add(oldDir to newDir)
            checkCancellation()
            if (!movedWholeDir) {
                if (!newDir.isDirectory && !newDir.mkdirs()) return 0
                copyImageFolder(oldDir, newDir, checkCancellation)
            }
            var migrated = 0
            plan.forEach { (newChapter, oldFileName) ->
                checkCancellation()
                val targetName = newChapter.getFileName()
                val target = File(newDir, targetName)
                val source = File(if (movedWholeDir) newDir else oldDir, oldFileName)
                if (target.exists()) {
                    // 两个书源的序号与标题都一样时目标就是源文件本身：整目录搬过来已经到位，不必改名
                    if (target.absolutePath == source.absolutePath) migrated++
                    return@forEach
                }
                if (!source.isFile) return@forEach
                if (moveFile(source, target, checkCancellation, movedFiles)) {
                    migrateNrFile(source, target, checkCancellation, movedFiles)
                    migrated++
                }
            }
            return migrated
        } catch (cancelled: CancellationException) {
            rollbackMoves(movedFiles)
            throw cancelled
        }
    }

    /**
     * 新章节 -> 旧缓存文件名
     *
     * [MODE_INDEX] 走 [buildIndexPlan]；其余情况按标题配：纯章节名相同的直接配上
     * （同名多章时按序号比例最接近的算），纯名对不上时按章节序号配对，但要求标题相似度
     * 达到阈值，避免"第 12 章"配到另一个源的"第 12 章 换了个标题的别的剧情"。
     */
    private fun buildMatchPlan(
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
        checkCancellation: () -> Unit,
    ): List<Pair<BookChapter, String>> {
        val realNewChapters = newChapters.filterNot { it.isVolume }
        if (realNewChapters.isEmpty()) return emptyList()
        if (mode == MODE_INDEX) return buildIndexPlan(cachedChapters, realNewChapters, checkCancellation)
        val oldSize = cachedChapters.size
        val newSize = realNewChapters.size
        val byPureName = HashMap<String, MutableList<CachedChapter>>(oldSize)
        val byChapterNum = HashMap<Int, MutableList<CachedChapter>>(oldSize)
        cachedChapters.forEach { cached ->
            val pureName = ChapterTitleMatcher.pureName(cached.chapter.title)
            if (pureName.isNotEmpty()) {
                byPureName.getOrPut(pureName) { arrayListOf() }.add(cached)
            }
            val chapterNum = ChapterTitleMatcher.chapterNum(cached.chapter.title)
            if (chapterNum > 0) {
                byChapterNum.getOrPut(chapterNum) { arrayListOf() }.add(cached)
            }
        }
        val plan = ArrayList<Pair<BookChapter, String>>(realNewChapters.size)
        val usedFileNames = HashSet<String>(cachedChapters.size)
        realNewChapters.forEach { newChapter ->
            checkCancellation()
            // 换源后两边的章节总数常常不同（多/少序章），按序号比例估个位置只用于同名多章时挑一个
            val expectIndex = (newChapter.index.toLong() * oldSize / newSize).toInt()
            val pureName = ChapterTitleMatcher.pureName(newChapter.title)
            val sameName = byPureName[pureName]
                ?.filterNot { it.fileName in usedFileNames }
                ?.pickClosest(expectIndex)
            val sameNum = if (sameName != null) {
                null
            } else {
                val chapterNum = ChapterTitleMatcher.chapterNum(newChapter.title)
                if (chapterNum <= 0) {
                    null
                } else {
                    byChapterNum[chapterNum]
                        ?.filter { it.fileName !in usedFileNames }
                        ?.filter { ChapterTitleMatcher.similarity(it.chapter.title, newChapter.title) >= MIN_NUM_MATCH_SIMILARITY }
                        ?.pickClosest(expectIndex)
                }
            }
            val matched = sameName ?: sameNum ?: return@forEach
            if (usedFileNames.add(matched.fileName)) {
                plan.add(newChapter to matched.fileName)
            }
        }
        return plan
    }

    /**
     * 按序号迁移：第 N 个正文章节对第 N 个正文章节，不看标题
     *
     * 两边章数不同（多/少序章）时靠前的会错位，这是用户选"按序号"时接受的取舍。
     */
    private fun buildIndexPlan(
        cachedChapters: List<CachedChapter>,
        realNewChapters: List<BookChapter>,
        checkCancellation: () -> Unit,
    ): List<Pair<BookChapter, String>> {
        val byRealIndex = HashMap<Int, CachedChapter>(cachedChapters.size)
        cachedChapters.forEach { cached ->
            byRealIndex.putIfAbsent(cached.realIndex, cached)
        }
        val plan = ArrayList<Pair<BookChapter, String>>(cachedChapters.size)
        val usedFileNames = HashSet<String>(cachedChapters.size)
        realNewChapters.forEachIndexed { index, newChapter ->
            checkCancellation()
            val cached = byRealIndex[index] ?: return@forEachIndexed
            if (usedFileNames.add(cached.fileName)) plan.add(newChapter to cached.fileName)
        }
        return plan
    }

    private fun List<CachedChapter>.pickClosest(expectIndex: Int): CachedChapter? = minByOrNull { abs(it.chapter.index - expectIndex) }

    /**
     * 图片可能被多个章节共用；逐章迁移时保留旧目录图片，避免未迁移正文离线缺图。
     */
    private fun copyImageFolder(oldDir: File, newDir: File, checkCancellation: () -> Unit) {
        val oldImageDir = File(oldDir, IMAGE_FOLDER_NAME)
        if (!oldImageDir.isDirectory) return
        val newImageDir = File(newDir, IMAGE_FOLDER_NAME)
        newImageDir.mkdirs()
        oldImageDir.listFiles()?.forEach { image ->
            checkCancellation()
            if (!image.isFile) return@forEach
            val target = File(newImageDir, image.name)
            if (!target.exists()) {
                copyFile(image, target, checkCancellation)
            }
        }
    }

    private fun moveFile(
        source: File,
        target: File,
        checkCancellation: () -> Unit,
        movedFiles: MutableList<Pair<File, File>>,
    ): Boolean {
        checkCancellation()
        if (source.renameTo(target)) {
            movedFiles.add(source to target)
            checkCancellation()
            return true
        }
        // 跨挂载点 rename 会失败，先完整复制到临时文件，成功后才移除旧文件。
        val copied = copyFile(source, target, checkCancellation)
        checkCancellation()
        if (copied && source.delete()) movedFiles.add(source to target)
        return copied
    }

    private fun copyFile(
        source: File,
        target: File,
        checkCancellation: () -> Unit,
    ): Boolean {
        checkCancellation()
        if (target.exists()) return false
        var temporary: File? = null
        return try {
            val staged = File.createTempFile("source-migrate-", ".tmp", target.parentFile)
            temporary = staged
            source.copyTo(staged, overwrite = true)
            checkCancellation()
            // 失败或取消时不留下看起来已缓存、实际只有半截正文的目标文件。
            !target.exists() && staged.renameTo(target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            temporary?.delete()
        }
    }

    /**
     * 同步迁移"本章不做重复标题处理"的标记文件（.nr），否则新书源下这章的净化规则会回退成默认
     */
    private fun migrateNrFile(
        source: File,
        target: File,
        checkCancellation: () -> Unit,
        movedFiles: MutableList<Pair<File, File>>,
    ) {
        checkCancellation()
        val oldNrFile = File(source.parentFile, source.name.substringBeforeLast('.') + NR_SUFFIX)
        if (!oldNrFile.isFile) return
        val newNrFile = File(target.parentFile, target.name.substringBeforeLast('.') + NR_SUFFIX)
        if (!newNrFile.exists()) {
            moveFile(oldNrFile, newNrFile, checkCancellation, movedFiles)
        }
    }

    /** 回退本次移动并恢复旧书清单；后续换源写库不在本方法的保护范围内。 */
    private fun rollbackMigration(
        oldBook: Book,
        oldManifestChapters: List<BookChapter>?,
        movedFiles: MutableList<Pair<File, File>>,
    ) {
        if (movedFiles.isEmpty()) return
        rollbackMoves(movedFiles)
        // 清单刷新后才观测到取消时，也要按已恢复的旧正文重建历史文件名映射。
        runCatching {
            if (BookHelp.getCacheDir(oldBook).isDirectory) {
                if (oldManifestChapters != null) {
                    CacheManifestHelper.refresh(oldBook, oldManifestChapters)
                } else {
                    CacheManifestHelper.refresh(oldBook)
                }
            }
        }.onFailure { AppLog.put("回退换源后恢复缓存清单失败 ${oldBook.name}", it) }
    }

    /**
     * 逆序恢复文件名后再恢复目录；未恢复的子项必须继续留在可重试的路径。
     * 文件复制成功但原位置未移除时仍视为未完成，不能丢掉移动记录。
     * [onFailure] 可由纯文件回归用例接收，运行时默认记录应用日志。
     */
    internal fun rollbackMoves(
        movedFiles: MutableList<Pair<File, File>>,
        onFailure: (File, Exception?) -> Unit = { target, error ->
            AppLog.put("回退换源缓存移动失败: ${target.absolutePath}", error)
        },
    ) {
        for (index in movedFiles.lastIndex downTo 0) {
            val (source, target) = movedFiles[index]
            try {
                val restored = if (!target.exists()) {
                    source.exists()
                } else if (source.exists()) {
                    false
                } else if (target.isDirectory) {
                    val targetPrefix = target.absolutePath + File.separator
                    val pendingChildren = movedFiles.any { (childSource, childTarget) ->
                        childSource != source &&
                            (childSource.absolutePath.startsWith(targetPrefix) ||
                                childTarget.absolutePath.startsWith(targetPrefix))
                    }
                    // 子项失败时先保留目录，避免后续重试仍指向已经移走的新路径。
                    !pendingChildren && target.renameTo(source)
                } else {
                    moveFile(target, source, checkCancellation = {}, movedFiles = mutableListOf()) &&
                        !target.exists()
                }
                if (restored) {
                    movedFiles.removeAt(index)
                } else {
                    onFailure(target, null)
                }
            } catch (error: Exception) {
                onFailure(target, error)
            }
        }
    }

    /** 旧书某章节已缓存的正文文件：章节用于配对，文件名是缓存当时落盘的名字 */
    internal data class CachedChapter(
        val chapter: BookChapter,
        /** 在"去掉分卷后的章节序列"里的位置，按序号迁移时以它为准 */
        val realIndex: Int,
        val fileName: String,
    )
}

/**
 * 章节缓存能否跨书源迁移
 *
 * 只有在线文本的缓存是按"章节正文"落盘的；漫画缓存按图片地址、音视频按媒体地址做 key，
 * 换源后地址全变，搬过去也对不上，界面上也就不该给出这个开关。
 */
internal fun Book.canMigrateChapterCache(): Boolean = !isLocal && !isImage && !isAudio && !isVideo && !isWebFile
