package io.legado.app.help.tts

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.StringUtils
import java.io.File

/**
 * 朗读音频缓存的数据所有者。
 *
 * 设计取自 legadoC（CCSSNE/legadoC）的 `TtsCacheStore`，引擎维度涵盖系统、HTTP 与内置脚本。
 *
 * 存储位置：`<书籍缓存目录>/tts_cache/<章节标识>/<单元hash>.mp3`
 *
 * 与旧实现（[io.legado.app.service.HttpReadAloudService] 里的 `ttsFolderPath`
 * 平铺 + 按时间清理）的区别：
 * - 按章节分目录，删章/删书天然覆盖，不需要靠「10 分钟未修改就删」的猜测式清理；
 * - key 由引擎/章节/文本/语速/音色五维决定，多角色换音色不会读到别人的音频。
 *
 * 实时朗读与批量预缓存共用本 Store：同 key 原子写入 + 先查 [has]，
 * 两边重叠时最多浪费一次合成，不会产生状态冲突。
 */
object TtsCacheStore {

    const val DIR_NAME = "tts_cache"

    /**
     * key 方案版本。key 组成一旦变化就递增，旧文件自然失配、等待重新合成。
     */
    private const val KEY_VERSION = "ttsv1"

    const val DEFAULT_ENGINE_KEY = "default"
    const val DEFAULT_VOICE_KEY = "default"

    /**
     * 跟随系统语速时，应用感知不到系统 TTS 内部语速，
     * 语速维度退化为常量标记，避免同一句文本因语速未知而反复重合成。
     */
    const val FOLLOW_SYS_SPEED_KEY = "followSys"

    /**
     * 一个朗读单元的缓存 key。
     *
     * 必选维度：引擎 + 章节 + 送入引擎的最终文本
     * 可选维度：语速 / 音色（由配置开关决定是否参与）
     *
     * 维度值必须与朗读引擎实际生效的参数同源（见 [TtsCacheParams]），
     * 否则批量写入的文件与播放时查询的路径对不上，缓存永远不命中。
     */
    data class UnitKey(
        val engineKey: String,
        val chapterKey: String,
        val text: String,
        val speedKey: String?,
        val voiceKey: String?,
    ) {
        fun hashInput(): String = listOf(
            KEY_VERSION,
            engineKey,
            chapterKey,
            text,
            speedKey.orEmpty(),
            voiceKey.orEmpty(),
        ).joinToString("\n")
    }

    /** 本书的 TTS 缓存根目录。 */
    fun ttsCacheDir(book: Book): File = File(BookHelp.getCacheDir(book), DIR_NAME)

    /**
     * 章节标识。
     *
     * 蝶书没有 legadoC 的 `contentCacheFileName`，用「章节下标 + 章节 url 哈希」
     * 代替：下标保证同一章稳定，url 哈希保证书源换章节地址后不会误命中旧音频
     * （章节内容变了，url 通常也会变）。
     */
    fun chapterKey(chapter: BookChapter): String =
        "${chapter.index}_${MD5Utils.md5Encode16(chapter.url)}"

    fun chapterCacheDir(book: Book, chapter: BookChapter): File =
        File(ttsCacheDir(book), chapterKey(chapter))

    fun buildUnitKey(
        book: Book,
        chapter: BookChapter,
        text: String,
        voiceName: String?,
    ): UnitKey = UnitKey(
        engineKey = TtsCacheParams.engineKey(book),
        chapterKey = chapterKey(chapter),
        text = text,
        // 内置脚本随语速合成不同音频，关闭可选维度也不能串用；超过 2× 共用 2× 产物。
        speedKey = if (AppConfig.ttsCacheKeySpeed || TtsCacheParams.kind(book) == TtsCacheParams.Kind.BUILTIN) {
            TtsCacheParams.speedKey(book)
        } else null,
        // 角色与内置音色需要始终按真实音色隔离，避免配置开关造成角色音频串用。
        voiceKey = if (!voiceName.isNullOrBlank() || AppConfig.ttsCacheKeyVoice || TtsCacheParams.kind(book) == TtsCacheParams.Kind.BUILTIN) {
            TtsCacheParams.voiceKey(book, voiceName)
        } else null,
    )

    fun unitFile(book: Book, key: UnitKey): File =
        File(
            File(ttsCacheDir(book), key.chapterKey),
            MD5Utils.md5Encode16(key.hashInput()) + audioSuffix(key)
        )

    /**
     * 产物后缀按引擎类型区分。
     *
     * 在线 HTTP 引擎返回的多为 mp3，系统引擎 `synthesizeToFile` 产物是 wav。
     * 播放端按内容嗅探，不依赖后缀，这里只为文件管理器里看起来诚实。
     */
    private fun audioSuffix(key: UnitKey): String = when {
        key.engineKey.startsWith("builtin:") || StringUtils.isNumeric(key.engineKey) -> ".mp3"
        else -> ".wav"
    }

    fun has(book: Book, key: UnitKey): Boolean {
        val file = unitFile(book, key)
        return file.isFile && file.length() > 0L
    }

    /**
     * 原子提交：先写临时文件再 rename。
     *
     * 朗读是边合成边播放的，如果直接往目标路径写，播放器可能读到半截文件
     * 而报解码错误。rename 在同一分区内是原子的，读取方要么看不到文件，
     * 要么看到完整文件。
     */
    fun commit(tempFile: File, target: File): Boolean {
        target.parentFile?.mkdirs()
        if (target.exists()) {
            tempFile.delete()
            return true
        }
        return tempFile.renameTo(target)
    }

    /** 删除整章的缓存目录（章节内容被刷新时调用）。 */
    fun deleteChapter(book: Book, chapter: BookChapter): Boolean {
        val dir = chapterCacheDir(book, chapter)
        if (!dir.exists()) return false
        dir.deleteRecursively()
        return true
    }

    /** 删除整本书的 TTS 缓存。 */
    fun deleteBook(book: Book): Boolean {
        val dir = ttsCacheDir(book)
        if (!dir.exists()) return false
        dir.deleteRecursively()
        return true
    }

    /** 统计本书缓存占用（字节），用于设置页展示。 */
    fun sizeOf(book: Book): Long {
        val dir = ttsCacheDir(book)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** 统计本书已缓存的音频文件数。 */
    fun countOf(book: Book): Int {
        val dir = ttsCacheDir(book)
        if (!dir.exists()) return 0
        return dir.walkTopDown().count { it.isFile }
    }
}