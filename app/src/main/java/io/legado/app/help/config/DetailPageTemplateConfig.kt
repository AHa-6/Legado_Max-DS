package io.legado.app.help.config

import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.legado.app.R
import io.legado.app.help.config.DetailSectionKey.*
import io.legado.app.constant.EventBus
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/** 原生双布局共用配置，HTML 仅使用文档。 */
@Keep
enum class DetailTemplateType { MD3, COMPOSE, HTML }

@Keep
enum class DetailSectionKey {
    COVER, NAME, KINDS, AUTHOR, SOURCE, LASTED, GROUP, TAGS, TOC, READ_RECORD, INTRO, AUTHOR_WORKS,
    ACTIONS, SUMMARY, SHELF_ACTION, TOC_ACTION, GROUP_ACTION, SOURCE_ACTION, PROGRESS,
}

// Max 的十二项允许自由排序；MD3 保留封面、信息列、标签行、按钮行和正文的布局边界。
private val maxSections = listOf(
    COVER, NAME, KINDS, AUTHOR, SOURCE, LASTED, GROUP, TAGS, TOC, READ_RECORD, INTRO, AUTHOR_WORKS,
)
private val md3Regions = listOf(
    listOf(COVER),
    listOf(NAME, AUTHOR, SOURCE),
    listOf(TAGS, GROUP, KINDS),
    listOf(SHELF_ACTION, TOC_ACTION, GROUP_ACTION, SOURCE_ACTION),
    listOf(ACTIONS, SUMMARY, INTRO, AUTHOR_WORKS),
    listOf(TOC, LASTED, PROGRESS),
    listOf(READ_RECORD),
)

@Keep
data class SectionSpec(val key: DetailSectionKey, val visible: Boolean = true)

/** 用户副本保留原生布局类型。字号以 sp 保存，封面宽度以 dp 保存。 */
@Keep
data class DetailPageTemplate(
    val id: String = "",
    val name: String = "",
    val builtin: Boolean = false,
    val type: DetailTemplateType = DetailTemplateType.COMPOSE,
    val sections: List<SectionSpec> = maxSections.map { SectionSpec(it) },
    val nameFontSize: Int = 18,
    val infoFontSize: Int = 13,
    val introFontSize: Int = 14,
    val coverWidth: Int = 112,
    val tintCover: Boolean = true,
    // null 保留原布局的尺寸；经典不复用 MD3 的 112dp 默认值。
    val classicCoverWidth: Int? = null,
    val horizontalPadding: Int? = null,
    val sectionSpacing: Int = 0,
    val introLineSpacing: Int = 0,
    val html: String = "",
    val assetPath: String = "",
) {
    /** 内置风格仍需复制后编辑；只有两套内置原生布局不可删除。 */
    val canDelete: Boolean
        get() = !builtin || type == DetailTemplateType.HTML
}

/** 经典是默认原生布局，使用原有固定 id，不能用列表下标代替。 */
internal fun classicTemplate(name: String) = DetailPageTemplate(
    id = DetailPageTemplateConfig.BUILTIN_MAX_ID,
    name = name,
    builtin = true,
)

/** 内置 MD3版保留现有 titleLarge / bodyLarge / 简介基准字号。 */
fun md3Template(name: String) = DetailPageTemplate(
    id = DetailPageTemplateConfig.BUILTIN_MD3_ID,
    name = name,
    builtin = true,
    type = DetailTemplateType.MD3,
    sections = md3Regions.flatten().map { SectionSpec(it) },
    nameFontSize = 22,
    infoFontSize = 16,
)

fun DetailPageTemplate.visibleKeys(): List<DetailSectionKey> =
    sections.filter { it.visible }.map { it.key }

fun DetailPageTemplate.isSectionVisible(key: DetailSectionKey): Boolean =
    sections.any { it.key == key && it.visible }

/** 编辑器不允许跨越不同的排版区域。 */
fun DetailPageTemplate.canMove(index: Int, offset: Int): Boolean {
    val from = sections.getOrNull(index)?.key ?: return false
    val to = sections.getOrNull(index + offset)?.key ?: return false
    return type == DetailTemplateType.COMPOSE || md3Regions.any { from in it && to in it }
}

/** 在各分区内保留用户顺序和第一次出现时的可见性，缺失项按默认顺序补到分区末尾。 */
fun DetailPageTemplate.normalized(): DetailPageTemplate {
    if (type == DetailTemplateType.HTML) return copy(sections = emptyList())
    val regions = if (type == DetailTemplateType.MD3) md3Regions else listOf(maxSections)
    val fixed = regions.flatMap { region ->
        val declared = sections.filter { it.key in region }.distinctBy { it.key }
        val missing = region - declared.map { it.key }.toSet()
        declared + missing.map { SectionSpec(it) }
    }
    return copy(
        sections = fixed,
        nameFontSize = nameFontSize.coerceIn(11, 30),
        infoFontSize = infoFontSize.coerceIn(11, 30),
        introFontSize = introFontSize.coerceIn(11, 30),
        coverWidth = coverWidth.coerceIn(72, 160),
        classicCoverWidth = classicCoverWidth?.coerceIn(72, 160)?.takeUnless { it == 110 },
        horizontalPadding = horizontalPadding?.coerceIn(0, 48),
        sectionSpacing = sectionSpacing.coerceIn(0, 32),
        introLineSpacing = introLineSpacing.coerceIn(0, 24),
    )
}

/**
 * HTML 模板的文档内容是否为空。
 *
 * 空文档的 HTML 模板在保存/激活时被拦截（渲染侧无法整页渲染，只能回退默认模板）；
 * 原生类型恒为 false。HTML 模板的 sections/字号字段为空是合法状态（不使用）。
 */
fun DetailPageTemplate.isHtmlContentBlank(): Boolean =
    type == DetailTemplateType.HTML && html.isBlank() && assetPath.isBlank()

/** 编辑起点已变化；异常不携带模板名或 HTML。 */
internal class DetailTemplateEditConflict : IllegalStateException("Detail template changed")

/** 名称冲突单独通知界面，不把模板内容带进异常。 */
internal class DetailTemplateNameTaken : IllegalArgumentException("Detail template name taken")

/**
 * 详情页模板配置管理类。
 *
 * 管理书籍详情页布局与排版模板的增删改查与激活切换，参照 [CoverHtmlTemplateConfig]
 * 的单文件存储模式：用户模板、当前激活 id 和已删除的内置 HTML 风格 id 一起存于
 * `filesDir/detailPageTemplates.json`（先写临时文件再 rename，损坏时回退默认）。
 * 内置模板按当前语言资源生成，不写入文档内容。删除内置风格不影响已复制的用户模板。
 * 启动惰性加载 + 内存缓存，写盘后发
 * [EventBus.DETAIL_PAGE_TEMPLATE_CHANGED] 事件，已打开的详情页实时重组。
 *
 * TODO 主题包导入导出：ApplicationThemeManager 的主题包暂不携带详情页模板，
 *  后续扩展主题包 schema 时把激活模板 id（及用户模板）并入导出/导入。
 */
object DetailPageTemplateConfig {

    const val configFileName = "detailPageTemplates.json"
    val configFilePath by lazy { FileUtils.getPath(appCtx.filesDir, configFileName) }

    const val BUILTIN_MAX_ID = "builtin_max"
    const val BUILTIN_MD3_ID = "builtin_md3"
    const val BUILTIN_DEFAULT_ID = BUILTIN_MAX_ID
    const val BUILTIN_HTML_ANIME_ID = "builtin_html_anime"
    const val BUILTIN_HTML_NEWSPAPER_ID = "builtin_html_newspaper"
    const val BUILTIN_HTML_MAGAZINE_ID = "builtin_html_magazine"
    const val BUILTIN_HTML_NEON_ID = "builtin_html_neon"

    /** 内置 HTML 风格模板的 assets 目录（相对 assets 根） */
    private const val HTML_ASSET_DIR = "html/detailPage"

    private val lock = Any()

    /** 内存缓存；null 表示尚未从磁盘加载 */
    @Volatile
    private var cache: Loaded? = null

    /** 磁盘加载结果：全部模板（内置在前）+ 当前激活 id（保证命中 templates） */
    internal data class Loaded(
        val templates: List<DetailPageTemplate>,
        val activeId: String,
        val deletedBuiltinHtmlIds: Set<String> = emptySet(),
    ) {
        /** 按实际模板判断删除权限，不能仅信任界面选中项或配置文件中的 id。 */
        fun without(ids: Set<String>): Loaded {
            if (ids.isEmpty()) return this
            val (removed, kept) = templates.partition { it.canDelete && it.id in ids }
            if (removed.isEmpty()) return this
            return copy(
                templates = kept,
                activeId = if (removed.any { it.id == activeId }) BUILTIN_DEFAULT_ID else activeId,
                deletedBuiltinHtmlIds = deletedBuiltinHtmlIds + removed.filter { it.builtin }.map { it.id },
            )
        }

        /** 原子比较编辑起点；同一固定 id 的相同保存可安全重试，不会重复新建。 */
        fun withEdited(template: DetailPageTemplate, expected: DetailPageTemplate?): Loaded {
            val saved = template.normalized().copy(name = template.name.trim())
            require(saved.id.startsWith("u") && !saved.builtin && saved.assetPath.isEmpty())
            require(saved.name.isNotBlank() && !saved.isHtmlContentBlank())
            require(expected == null || expected.id == saved.id)
            val current = templates.firstOrNull { it.id == saved.id }
            if (current == saved) return this
            if (current != expected || current?.builtin == true ||
                expected != null && expected.type != saved.type
            ) throw DetailTemplateEditConflict()
            if (templates.any { it.id != saved.id && it.name == saved.name }) {
                throw DetailTemplateNameTaken()
            }
            val updated = templates.toMutableList()
            val index = updated.indexOfFirst { it.id == saved.id }
            if (index < 0) updated.add(saved) else updated[index] = saved
            return copy(templates = updated)
        }

        /** 只恢复当前版本实际携带、明确选中且已有删除记录的内置 HTML。 */
        fun withRestoredBuiltins(ids: Set<String>, available: List<DetailPageTemplate>): Loaded {
            val restoring = available.filter {
                it.builtin && it.type == DetailTemplateType.HTML &&
                    it.id in ids && it.id in deletedBuiltinHtmlIds
            }
            if (restoring.isEmpty()) return this
            val restoredIds = restoring.mapTo(hashSetOf()) { it.id }
            val presentIds = templates.mapTo(hashSetOf()) { it.id } + restoredIds
            val availableIds = available.mapTo(hashSetOf()) { it.id }
            return copy(
                templates = available.filter { it.id in presentIds } +
                    templates.filter { it.id !in availableIds },
                deletedBuiltinHtmlIds = deletedBuiltinHtmlIds - restoredIds,
            )
        }

        /** 单模板导入始终追加用户副本，不改变激活项、删除记录或已有模板。 */
        fun withImported(template: DetailPageTemplate, id: String): Loaded {
            require(id.startsWith("u") && templates.none { it.id == id })
            require(!template.builtin && template.assetPath.isEmpty())
            require(template.name.isNotBlank() && !template.isHtmlContentBlank())
            val baseName = template.name.trim()
            val names = templates.mapTo(hashSetOf()) { it.name }
            var name = baseName
            var suffix = 0
            while (name in names) name = "${baseName}_${++suffix}"
            return copy(templates = templates + template.normalized().copy(id = id, name = name))
        }

        /**
         * 覆盖或本机从未保存过配置时，整份采用备份。合并只补用户模板，不改本机
         * 激活项和内置风格的取舍。重名时按内容复用或改名，重放同一备份不再追加副本。
         */
        fun restoreOnto(local: Loaded?): Loaded {
            if (local == null) return this
            val merged = local.templates.toMutableList()
            val byName = merged.associateBy { it.name }.toMutableMap()
            val ids = merged.mapTo(hashSetOf()) { it.id }
            // 不让先处理的冲突项占用备份里另一条模板的原名。
            val reserved = templates.mapTo(hashSetOf()) { it.name }
            incoming@ for (item in templates) {
                if (item.builtin) continue
                var name = item.name
                var suffix = 0
                while (true) {
                    val existing = byName[name]
                    if (suffix == 0 || name !in reserved) {
                        if (existing == null) break
                        if (existing == item.copy(id = existing.id, name = name)) continue@incoming
                    }
                    name = "${item.name}_${++suffix}"
                }
                val id = if (item.id in ids) newId() else item.id
                val added = item.copy(id = id, name = name)
                merged.add(added)
                ids.add(id)
                byName[name] = added
            }
            return local.copy(templates = merged)
        }
    }

    // ── 读 ──────────────────────────────────────────────────

    /**
     * 强制从磁盘重新加载并刷新缓存。
     *
     * 模板列表不存在或无法读取时使用内置模板，不改写配置文件。
     */
    fun loadTemplates(): List<DetailPageTemplate> = synchronized(lock) {
        readFromDisk().also { cache = it }.templates
    }

    /** 全部模板（内置在前，用户模板按保存顺序在后）；读缓存，未加载时惰性读盘 */
    fun templates(): List<DetailPageTemplate> = cachedOrLoad().templates

    /** 当前激活模板 id */
    fun activeId(): String = cachedOrLoad().activeId

    /**
     * 当前激活模板。
     *
     * 激活 id 失效（模板被外部手段删除/文件损坏）时已在加载期回退为默认模板，
     * 因此本方法总是能命中列表中的模板。
     */
    fun activeTemplate(): DetailPageTemplate {
        val state = cachedOrLoad()
        return state.templates.first { it.id == state.activeId }
    }

    /**
     * 读取模板的 HTML 文档内容。
     *
     * 内置 HTML 模板存 assets（经 [DetailPageTemplate.assetPath] 引用，不入库），
     * 用户模板携带内联 [DetailPageTemplate.html]；两者都命中时优先 assetPath。
     *
     * @return HTML 文档；模板类型非 HTML、内容为空或 assets 读取失败时返回 null
     */
    suspend fun loadTemplateHtml(template: DetailPageTemplate): String? = withContext(Dispatchers.IO) {
        if (template.type != DetailTemplateType.HTML) return@withContext null
        runCatching {
            if (template.assetPath.isNotBlank()) {
                appCtx.assets.open(template.assetPath).use { it.readBytes().toString(Charsets.UTF_8) }
            } else {
                template.html
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 按模板 id 查找，不存在时返回 null */
    fun getTemplateById(id: String): DetailPageTemplate? =
        cachedOrLoad().templates.firstOrNull { it.id == id }

    /** 用户模板重名判断（排除 [excludeId] 自身），保存前供 UI 层给出本地化提示 */
    fun isNameTaken(name: String, excludeId: String? = null): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return cachedOrLoad().templates.any {
            it.id != excludeId && it.name == trimmed
        }
    }

    // ── 写 ──────────────────────────────────────────────────

    /**
     * 切换激活模板。仅实际切换后发变更事件，
     * 已打开的详情页会重读激活模板并重组。
     *
     * @return id 是否命中某个模板
     */
    fun applyTemplate(id: String): Boolean {
        var changed = false
        synchronized(lock) {
            val state = cachedOrLoad()
            val target = state.templates.firstOrNull { it.id == id } ?: return false
            // 空文档的 HTML 模板不可激活（保存/加载期已拦截，这里是最后防线）
            if (target.isHtmlContentBlank()) return false
            if (state.activeId == id) return true
            persist(state.copy(activeId = id))
            changed = true
        }
        if (changed) notifyChanged()
        return true
    }

    /**
     * 新建或更新用户模板。
     *
     * @param template 待保存的模板（保存前内部会 [DetailPageTemplate.normalized]）
     * @param oldId 编辑既有模板时的原 id；null 表示新建（此时若 template.id 为空自动生成）
     * @throws IllegalStateException 模板名空白或与其他用户模板重名（UI 层应先用
     * [isNameTaken] 给出本地化提示，这里只是最后防线）
     */
    fun saveOrUpdate(template: DetailPageTemplate, oldId: String? = null) {
        val name = template.name.trim()
        require(name.isNotBlank()) { "detail page template name is blank" }
        require(!template.builtin && template.assetPath.isEmpty())
        val normalized = template.normalized().copy(name = name, builtin = false)
        if (normalized.isHtmlContentBlank()) {
            throw IllegalStateException("detail page html template has empty html: $name")
        }
        var notify = false
        synchronized(lock) {
            val state = cachedOrLoad()
            val targetId = oldId ?: template.id.ifBlank { newId() }
            require(!targetId.startsWith("builtin_"))
            if (oldId != null) {
                require(state.templates.any { it.id == oldId && !it.builtin && it.type == normalized.type })
            } else {
                require(state.templates.none { it.id == targetId })
            }
            val duplicated = state.templates.any {
                it.id != targetId && it.name == name
            }
            if (duplicated) throw IllegalStateException("detail page template name duplicated: $name")
            val updated = state.templates.toMutableList()
            val index = updated.indexOfFirst { it.id == targetId }
            val saved = normalized.copy(id = targetId)
            if (index >= 0) updated[index] = saved else updated.add(saved)
            persist(state.copy(templates = updated))
            // 编辑中的是激活模板时才通知详情页，其余写入不影响正在渲染的页面
            notify = state.activeId == targetId
        }
        if (notify) notifyChanged()
    }

    /** 编辑器专用保存：锁内重读真实配置后检查起点，不能用旧缓存覆盖恢复/其他编辑。 */
    internal fun saveEdited(template: DetailPageTemplate, expected: DetailPageTemplate?) {
        val notify = synchronized(lock) {
            val state = storedForBackup() ?: Loaded(builtinTemplates(), BUILTIN_DEFAULT_ID)
            val next = state.withEdited(template, expected)
            if (next == state) {
                cache = state
                return
            }
            persist(next)
            state.activeId == template.id
        }
        if (notify) notifyChanged()
    }

    /** 只读列出可恢复的风格，不创建缺失资源的占位模板。调用方在 IO 线程执行。 */
    internal fun deletedBuiltinHtmlTemplates(): List<DetailPageTemplate> = synchronized(lock) {
        val state = storedForBackup() ?: return emptyList()
        availableBuiltins().filter { it.type == DetailTemplateType.HTML && it.id in state.deletedBuiltinHtmlIds }
    }

    /** 恢复单项不切换激活模板，不清空其他删除记录和用户模板。 */
    internal fun restoreBuiltinHtml(id: String) = synchronized(lock) {
        val state = storedForBackup() ?: return@synchronized
        val next = state.withRestoredBuiltins(setOf(id), availableBuiltins())
        if (next != state) persist(next)
    }

    private fun availableBuiltins(): List<DetailPageTemplate> {
        val files = appCtx.assets.list(HTML_ASSET_DIR).orEmpty().toSet()
        return builtinTemplates().filter {
            it.type != DetailTemplateType.HTML || it.assetPath.substringAfterLast('/') in files
        }
    }

    /**
     * 复制模板（内置或用户模板均可）为新的用户模板，不改变激活状态。
     *
     * @throws IllegalStateException 新名称与既有用户模板重名
     */
    fun duplicate(template: DetailPageTemplate, newName: String): DetailPageTemplate {
        // 复制内置 HTML 模板时把 assets 文档物化进 html 字段，副本才可被用户编辑
        val materializedHtml = if (template.type == DetailTemplateType.HTML &&
            template.html.isBlank() && template.assetPath.isNotBlank()
        ) {
            readAssetHtmlSync(template.assetPath)
        } else {
            template.html
        }
        val copy = template.normalized()
            .copy(
                id = newId(),
                name = newName.trim(),
                builtin = false,
                html = materializedHtml,
                assetPath = "",
            )
        saveOrUpdate(copy)
        return copy
    }

    /** 一次保存单删或多选结果；删除当前模板时通知已打开的详情页回到经典。 */
    fun deleteTemplates(ids: Set<String>): Boolean {
        val notify = synchronized(lock) {
            val state = cachedOrLoad()
            val next = state.without(ids)
            if (next === state) return false
            persist(next)
            state.activeId != next.activeId
        }
        if (notify) notifyChanged()
        return true
    }

    /** 独立备份项。未改过模板也能导出默认状态，不为备份创建本机配置文件。 */
    internal fun backupJson(): String = synchronized(lock) {
        encodeBackup(storedForBackup() ?: Loaded(builtinTemplates(), BUILTIN_DEFAULT_ID))
    }

    /** 不使用页面的容错回退，避免把损坏的本机文件当作空配置导出或合并。 */
    private fun storedForBackup(): Loaded? {
        val file = File(configFilePath)
        return if (file.exists()) parseBackup(file.readText()) else null
    }

    /**
     * 手动校验和实际恢复共用同一解析器。只接受能无损还原的配置，不能把页面读取时
     * 的忽略坏项、补默认值当作成功；早期配置可以没有内置 HTML 删除记录。
     */
    internal fun parseBackup(
        json: String,
        builtins: List<DetailPageTemplate> = builtinTemplates(),
    ): Loaded = try {
        val root = GSONStrict.fromJsonObject<JsonObject>(json).getOrThrow()
        if (!root.has("deletedBuiltinHtmlIds")) root.add("deletedBuiltinHtmlIds", JsonArray())
        val dto = GSONStrict.fromJson(root, TemplateFileDto::class.java)
        val state = dto.toLoaded(Loaded(builtins, BUILTIN_DEFAULT_ID))
        val users = state.templates.filterNot { it.builtin }
        require(users.all { it.name == it.name.trim() } && users.distinctBy { it.name }.size == users.size)
        // 删除记录是集合：校验成员后按原始顺序比对 JSON，允许任意删除先后顺序。
        val deleted = dto.deletedBuiltinHtmlIds.orEmpty()
        require(state.deletedBuiltinHtmlIds == deleted)
        val checked = state.copy(deletedBuiltinHtmlIds = deleted)
        require(GSON.toJsonTree(checked.toDto()) == root)
        checked
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // 不向日志或恢复界面传递可能带有用户 HTML 的解析异常。
        throw IllegalArgumentException("详情页模板配置无效")
    }

    /** 仅接受校验阶段已解析的快照；与本机编辑共用同一把锁和原子写入路径。 */
    internal fun restoreBackup(backup: Loaded, replace: Boolean) {
        synchronized(lock) {
            val local = if (replace) null else storedForBackup()
            val restored = backup.restoreOnto(local)
            if (restored == local) return
            persist(restored)
        }
        notifyChanged()
    }

    /** 单模板 JSON 不包含本机 id、激活项、删除记录或 assets 引用。 */
    internal fun encodeSingleTemplate(template: DetailPageTemplate): String {
        require(template.assetPath.isEmpty())
        val portable = template.normalized().copy(name = template.name.trim(), builtin = false)
        require(portable.name.isNotBlank() && !portable.isHtmlContentBlank())
        return GSON.toJson(TemplateTransferDto(
            format = "detail-page-template",
            version = 1,
            template = portable.toDto().copy(id = null),
        ))
    }

    /** 严格校验可携带的单项字段；不把解析异常中的用户 HTML 传到日志或界面。 */
    internal fun parseSingleTemplate(json: String): DetailPageTemplate = try {
        val root = GSONStrict.fromJsonObject<JsonObject>(json).getOrThrow()
        val transfer = GSONStrict.fromJson(root, TemplateTransferDto::class.java)
        require(transfer.format == "detail-page-template" && transfer.version == 1)
        val supplied = requireNotNull(transfer.template)
        require(supplied.id == null)
        val parsed = requireNotNull(supplied.copy(id = "u-transfer").toTemplate())
        require(parsed.name == parsed.name.trim())
        val checked = TemplateTransferDto("detail-page-template", 1, parsed.toDto().copy(id = null))
        require(GSON.toJsonTree(checked) == root)
        parsed.copy(id = "")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw IllegalArgumentException("Invalid detail template file")
    }

    /** 从磁盘快照导出；内置 HTML 在 IO 线程物化成文档，不导出资源路径。 */
    internal fun exportSingleTemplate(id: String): String {
        val template = synchronized(lock) {
            val state = storedForBackup() ?: Loaded(builtinTemplates(), BUILTIN_DEFAULT_ID)
            requireNotNull(state.templates.firstOrNull { it.id == id })
        }
        val html = if (template.type == DetailTemplateType.HTML && template.assetPath.isNotEmpty()) {
            readAssetHtmlSync(template.assetPath)
        } else template.html
        return encodeSingleTemplate(template.copy(html = html, assetPath = ""))
    }

    /** 解析成功后才锁内重读并追加；不沿用旧列表，也不应用导入模板。 */
    internal fun importSingleTemplate(json: String) {
        val portable = parseSingleTemplate(json)
        synchronized(lock) {
            val state = storedForBackup() ?: Loaded(builtinTemplates(), BUILTIN_DEFAULT_ID)
            persist(state.withImported(portable, newId()))
        }
    }

    /** 清空内存缓存（测试或外部直接改文件后使用），下次访问重新惰性加载 */
    fun clearCache() = synchronized(lock) { cache = null }

    /** 生成新的用户模板 id（内置模板使用固定 id，不会与该格式冲突） */
    private fun newId(): String = "u${java.util.UUID.randomUUID()}"

    // ── 内部实现 ─────────────────────────────────────────────

    private fun cachedOrLoad(): Loaded = synchronized(lock) {
        cache ?: readFromDisk().also { cache = it }
    }

    private fun readFromDisk(): Loaded {
        val file = File(configFilePath)
        val builtins = Loaded(builtinTemplates(), BUILTIN_DEFAULT_ID)
        if (!file.exists()) return builtins
        return runCatching {
            GSON.fromJsonObject<TemplateFileDto>(file.readText()).getOrThrow().toLoaded(builtins)
        }.getOrDefault(builtins)
    }

    private fun TemplateFileDto.toLoaded(builtins: Loaded): Loaded {
        // 只对内置列表应用删除记录，旧配置未记录时保留所有风格。
        val remaining = builtins.without(deletedBuiltinHtmlIds.orEmpty())
        val users = templates.orEmpty().mapNotNull { it.toTemplate() }.distinctBy { it.id }
        val all = remaining.templates + users
        // 预览也会触发首次加载。只在内存中回退，不在读路径改写用户配置。
        val fixedActiveId = activeId?.takeIf { id -> all.any { it.id == id } } ?: BUILTIN_DEFAULT_ID
        return remaining.copy(templates = all, activeId = fixedActiveId)
    }

    /** 同步读取 assets 内置 HTML 文档（仅复制内置模板时在 IO 线程调用） */
    private fun readAssetHtmlSync(assetPath: String): String =
        runCatching {
            appCtx.assets.open(assetPath).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrDefault("")

    /**
     * 内置模板：始终由代码生成（名字随语言资源），不入盘。
     * 「经典」排首位且为默认，MD3版排第二位；其余为 HTML 整页风格模板（文档存 assets）。
     */
    private fun builtinTemplates(): List<DetailPageTemplate> =
        builtinComposeTemplates() + builtinHtmlTemplates()

    internal fun builtinComposeTemplates(
        classicName: String = appCtx.getString(R.string.detail_template_max),
        md3Name: String = appCtx.getString(R.string.detail_template_default),
    ): List<DetailPageTemplate> = listOf(classicTemplate(classicName), md3Template(md3Name))

    /**
     * 内置 HTML 风格模板：整页 HTML/CSS/JS 文档存 assets，模板实体仅携带
     * [DetailPageTemplate.assetPath] 引用而非内联 html（大文档不入库），内容经
     * [loadTemplateHtml] 读取。可删除、不可改名，可复制为用户模板（复制时物化 html）。
     * 文档内可用的变量与 JS 桥接口见帮助文档 detailPageHelp.md。
     */
    private fun builtinHtmlTemplates(): List<DetailPageTemplate> = listOf(
        htmlBuiltin(BUILTIN_HTML_ANIME_ID, R.string.detail_template_anime, "anime.html"),
        htmlBuiltin(BUILTIN_HTML_NEWSPAPER_ID, R.string.detail_template_newspaper, "newspaper.html"),
        htmlBuiltin(BUILTIN_HTML_MAGAZINE_ID, R.string.detail_template_magazine, "magazine.html"),
        htmlBuiltin(BUILTIN_HTML_NEON_ID, R.string.detail_template_neon, "neon.html"),
    )

    private fun htmlBuiltin(id: String, nameRes: Int, fileName: String) = DetailPageTemplate(
        id = id,
        name = appCtx.getString(nameRes),
        builtin = true,
        type = DetailTemplateType.HTML,
        html = "",
        assetPath = "$HTML_ASSET_DIR/$fileName",
    )

    private fun Loaded.toDto() = TemplateFileDto(
        templates = templates.filterNot { it.builtin }.map { it.toDto() },
        activeId = activeId,
        deletedBuiltinHtmlIds = deletedBuiltinHtmlIds,
    )

    /** 备份和本机存储使用相同的单文件内容，不打包内置模板及其资源路径。 */
    internal fun encodeBackup(state: Loaded): String = GSON.toJson(state.toDto())

    /**
     * 原子写盘：先写同名 `.tmp` 临时文件再 rename 覆盖目标，
     * 只有替换成功才更新缓存，确保删除记录与激活状态一起生效。
     */
    private fun persist(state: Loaded) {
        val json = encodeBackup(state)
        val tmp = File("$configFilePath.tmp")
        tmp.writeText(json)
        check(tmp.renameTo(File(configFilePath))) { "Failed to save detail page templates" }
        cache = state
    }

    private fun notifyChanged() {
        postEvent(EventBus.DETAIL_PAGE_TEMPLATE_CHANGED, Unit)
    }

    // ── 持久化 DTO ───────────────────────────────────────────

    /**
     * JSON 文件结构。字段全部可空：GSON 反射绕过构造器，缺失字段为 null，
     * 解析后逐字段兜底，损坏/旧版文件不会抛出运行时空指针。
     */
    @Keep
    private data class TemplateFileDto(
        val templates: List<UserTemplateDto>? = null,
        val activeId: String? = null,
        val deletedBuiltinHtmlIds: Set<String>? = null,
    )

    @Keep
    private data class UserTemplateDto(
        val id: String? = null,
        val name: String? = null,
        val type: String? = null,
        val sections: List<SectionDto>? = null,
        val nameFontSize: Int? = null,
        val infoFontSize: Int? = null,
        val introFontSize: Int? = null,
        val html: String? = null,
        val coverWidth: Int? = null,
        val tintCover: Boolean? = null,
        val classicCoverWidth: Int? = null,
        val horizontalPadding: Int? = null,
        val sectionSpacing: Int? = null,
        val introLineSpacing: Int? = null,
    )

    @Keep
    private data class TemplateTransferDto(
        val format: String? = null,
        val version: Int? = null,
        val template: UserTemplateDto? = null,
    )

    @Keep
    private data class SectionDto(
        val key: String? = null,
        val visible: Boolean? = null,
    )

    private fun DetailPageTemplate.toDto() = UserTemplateDto(
        id = id,
        name = name,
        type = type.name,
        sections = sections.map { SectionDto(it.key.name, it.visible) },
        nameFontSize = nameFontSize,
        infoFontSize = infoFontSize,
        introFontSize = introFontSize,
        html = html.takeIf { it.isNotEmpty() },
        coverWidth = coverWidth,
        tintCover = tintCover,
        classicCoverWidth = classicCoverWidth,
        horizontalPadding = horizontalPadding,
        // 默认参数不写新字段，使旧模板/旧备份继续通过严格等值校验。
        sectionSpacing = sectionSpacing.takeIf { it != 0 },
        introLineSpacing = introLineSpacing.takeIf { it != 0 },
    )

    /** 容错反序列化：非法 key/缺失字段逐项兜底，无法定位实体的条目直接丢弃 */
    private fun UserTemplateDto.toTemplate(): DetailPageTemplate? {
        val templateId = id?.takeIf { it.isNotBlank() && !it.startsWith("builtin_") } ?: return null
        val templateName = name?.takeIf { it.isNotBlank() } ?: return null
        val templateType = when (type) {
            DetailTemplateType.MD3.name -> DetailTemplateType.MD3
            DetailTemplateType.HTML.name -> DetailTemplateType.HTML
            DetailTemplateType.COMPOSE.name, null -> DetailTemplateType.COMPOSE
            else -> return null
        }
        val templateHtml = html.orEmpty()
        if (templateType == DetailTemplateType.HTML && templateHtml.isBlank()) return null
        val parsedSections = sections.orEmpty().mapNotNull { section ->
            val key = DetailSectionKey.values().firstOrNull { it.name == section.key }
                ?: return@mapNotNull null
            SectionSpec(key, section.visible ?: true)
        }
        return DetailPageTemplate(
            id = templateId,
            name = templateName,
            builtin = false,
            type = templateType,
            sections = parsedSections,
            nameFontSize = nameFontSize ?: if (templateType == DetailTemplateType.MD3) 22 else 18,
            infoFontSize = infoFontSize ?: if (templateType == DetailTemplateType.MD3) 16 else 13,
            introFontSize = introFontSize ?: 14,
            html = templateHtml,
            coverWidth = coverWidth ?: 112,
            tintCover = tintCover ?: true,
            classicCoverWidth = classicCoverWidth,
            horizontalPadding = horizontalPadding,
            sectionSpacing = sectionSpacing ?: 0,
            introLineSpacing = introLineSpacing ?: 0,
        ).normalized()
    }
}
