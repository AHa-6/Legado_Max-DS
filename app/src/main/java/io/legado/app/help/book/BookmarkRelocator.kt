package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import kotlin.math.abs

/**
 * 文字高亮（划线）在换源后的重新定位。
 *
 * 为什么需要：`Bookmark` 用 `chapterIndex + chapterPos`（章节序号 + 章内字符偏移）
 * 记录位置，这两项都是**旧书源**的坐标系。换源后：
 * - 目录结构可能变（少一章、多一章、合并章节），`chapterIndex` 整体平移；
 * - 同一章的正文措辞、分段、标点、错字不同，`chapterPos` 指向的字会完全错位。
 *
 * 只做正文模糊匹配救不了 —— 换源后索引平移会让书签**根本查不出来**
 * （见 `BookmarkDao.getHighlightsByChapter` 的 index 区间条件），
 * 所以必须先用**章节名**把书签归位，再在正文里重新找偏移。
 *
 * 三层不确定性，对应三组能力：
 * 1. 目录不同 → [normalizeTitle] 章节名归一化匹配（序号前缀、标点各站不同）；
 * 2. 章节名带系列序号（「最好的人（1）」「（2）」「（3）」）→ 归一化**保留**数字，
 *    只在精确匹配失败时才用 [stripSeriesSuffix] 兜底，避免整组误配到同一章；
 * 3. 正文错字（盗版站常见同音字替换）→ [findInText] 的滑窗字符匹配率降级。
 */
object BookmarkRelocator {

    //region 章节名归一化

    /**
     * 章节序号前缀，两种站上常见形态都要认：
     * 1. 带量词：「第472章」「第 12 节」「第3回」「第四卷」；
     * 2. 纯数字加分隔符：「472.归来」「472、归来」「472：归来」「472. 归来」。
     *
     * 第 2 种是第一版实现漏掉的：不少站点的目录直接写成「472.归来」，
     * 归一化后得到「472归来」，而旧书源是「第472章 归来」→「归来」，
     * 一级精确匹配必然失败，只能掉到三级 bigram 打分。
     * 实测「472.归来」对「第472章 归来」的 bigram 只有 0.25，低于 0.62 的
     * 下限，书签会被留在旧序号上 —— 换源后直接指向错误的章节。
     *
     * **刻意不认纯空格分隔的「472 归来」**：那个形态与「7 月雪」这类
     * 数字开头的正常章节名无法区分，剥错会把标题毁成「月雪」。
     * 宁可在这种站上退到三级打分，也不制造新的误配。
     */
    private val chapterPrefixRegex = Regex(
        "^\\s*(?:第\\s*[0-9一二三四五六七八九十百千万零两]+\\s*[章节回卷集部篇]"
            + "|[0-9]{1,4}\\s*[.、:：．]\\s*)"
            + "[.、:：．]?\\s*"
    )

    /** 尾部系列序号：「(1)」「（2）」「[3]」「【4】」 */
    private val seriesSuffixRegex = Regex("\\s*[（(\\[【]\\s*\\d{1,4}\\s*[）)\\]】]\\s*$")

    /** 末尾独立的短数字：「最好的人 3」「最好的人3」 */
    private val trailingDigitRegex = Regex("\\s*(?<![0-9])\\d{1,3}\\s*$")

    /** 标点与空白（含中文标点，`\p{Punct}` 只覆盖 ASCII） */
    private val punctuationRegex =
        Regex("[\\s\\p{Punct}，。！？；：、“”‘’（）《》〈〉【】…—－·～]+")

    /**
     * 章节名归一化：去序号前缀、去标点空白、统一小写。
     *
     * **刻意保留尾部系列数字**：「最好的人（1）」与「最好的人（2）」归一化后必须不相等，
     * 否则一个部分被拆成 123 章的书会全部误配到同一章。
     */
    fun normalizeTitle(title: String): String {
        if (title.isEmpty()) return ""
        var s = title.trim()
        s = chapterPrefixRegex.replace(s, "")
        s = punctuationRegex.replace(s, "")
        return s.lowercase()
    }

    /**
     * 剥掉尾部系列序号，只用于一级匹配失败后的兜底比较。
     *
     * 调用方必须再用 index 邻近性挑唯一候选 —— 剥掉数字后「（1）」「（2）」
     * 会变成同一个名字，仅靠名字无法区分。
     */
    fun stripSeriesSuffix(title: String): String {
        var s = normalizeTitle(title)
        if (s.isEmpty()) return s

        val noBracket = seriesSuffixRegex.replace(s, "")
        if (noBracket != s && noBracket.isNotEmpty()) s = noBracket

        val noDigit = trailingDigitRegex.replace(s, "")
        if (noDigit != s && noDigit.isNotEmpty()) s = noDigit
        return s
    }

    /**
     * 取章节名主体：去掉序号前缀与尾部系列序号，**保留标点**。
     *
     * 给 SQL `LIKE` 做粗筛用 —— 库里存的是原文（带标点），归一化后（去标点）
     * 的模式串在原文里根本匹配不上，所以粗筛必须用原文形态。
     */
    fun titleBody(title: String): String {
        var s = title.trim()
        s = chapterPrefixRegex.replace(s, "")
        s = seriesSuffixRegex.replace(s, "")
        return s.trim()
    }

    /** 两个章节名是否指向同一章（一级：归一化后完全相等） */
    fun sameTitle(a: String, b: String): Boolean {
        val na = normalizeTitle(a)
        return na.isNotEmpty() && na == normalizeTitle(b)
    }

    /** 两个章节名是否「可能」指向同一章（二级：剥掉系列序号后相等） */
    fun similarTitle(a: String, b: String): Boolean {
        val sa = stripSeriesSuffix(a)
        return sa.isNotEmpty() && sa == stripSeriesSuffix(b)
    }

    //endregion

    //region 正文定位

    /** 精确命中候选上限，防止高频短语在长章节里把候选列表撑爆 */
    private const val MAX_EXACT_CANDIDATES = 32

    /**
     * 短划线（少于 [WINDOW_MIN_LEN] 字）命中多个候选时，视为「可信」的旧偏移邻域半径。
     *
     * 这类划线只有 [exactFind] 一条匹配通道（[segmentFind]/[windowFind]/[alignFind]
     * 都有各自的最小长度门槛），命中多处时唯一能用的判据就是「离旧偏移多近」。
     * 但旧偏移来自旧书源坐标系，本身就可能偏几百字 —— 超过本半径就说明
     * 「挑最近的那个」其实是在赌，赌错会让划线跨到别处并逐次累积漂移。
     * 详见 [findInText] 里的短划线分支。
     */
    private const val SHORT_HIGHLIGHT_TRUST_RADIUS = 24

    /** [windowFind] 与 [alignFind] 的最小 needle 长度门槛，短划线逻辑要跟它保持一致 */
    private const val WINDOW_MIN_LEN = 4

    /** 片段锚点上限，控制排版期开销 */
    private const val MAX_ANCHORS = 64

    /** 滑窗容错扫描半径：错字造成的偏移通常只有几十字，半径过大只是白烧 CPU */
    private const val SEARCH_RADIUS = 200

    /**
     * 滑窗字符匹配率下限。
     *
     * 盗版站错字率一般不到 15%（同音字替换），0.72 留出余量；
     * 再低会开始匹配到无关段落，那比重定位失败更糟。
     */
    private const val MIN_WINDOW_RATIO = 0.72f

    /**
     * 序列对齐（LCS）命中率下限。
     *
     * 比 [MIN_WINDOW_RATIO] 高，是因为 LCS 天然宽容：它能靠「跳过」刷高命中，
     * 门槛放低会把只有零散几字相同的无关段落也算成命中。
     * 0.80 意味着原文至少八成字符要按顺序出现在窗口里。
     */
    private const val MIN_ALIGN_RATIO = 0.80f

    /** 序列对齐的候选起点上限，每个候选都要跑一次 DP，不能放开 */
    private const val MAX_ALIGN_CANDIDATES = 8

    /** 序列对齐的 DP 规模上限（needle 长度 × 窗口长度）。
     *
     * 排版是同步阻塞在 IO 线程上的，单章上百条书签，无上限会让排版明显变慢。
     * 超过上限直接放弃对齐，交给下游按越界丢弃。
     */
    private const val MAX_ALIGN_CELLS = 1_500_000

    /**
     * 单条划线跨**全部候选**的 DP 总预算。
     *
     * 只卡单候选是不够的：8 个候选各跑一次，最坏就是 8 倍开销，
     * 单条划线能耗掉十几毫秒。这里按累计量截断，保证一条划线最多花这么多。
     * 实测典型划线 100 字（单候选约 7 万格），8 个候选合计 57 万，用不到一半。
     */
    private const val MAX_ALIGN_TOTAL_CELLS = 2_000_000

    /**
     * 定位划线终点时用的尾部锚点长度，从长到短逐级尝试。
     *
     * 先用 8 字锚点求准；正文尾部若带错字就退到 6/4/3 字。
     * 锚点越短越容易在章内撞到别处，所以必须从长到短。
     */
    private val TAIL_ANCHOR_LENGTHS = intArrayOf(8, 6, 4, 3)

    /**
     * 在 [text] 里为 [needle]（划线原文）找最可能的起始位置。
     *
     * 四级策略，逐级放宽：
     * 1. 精确 `indexOf`，多处命中取离 [near]（旧偏移）最近的 —— 同一书源内必然命中；
     * 2. 片段覆盖率：把 needle 切段，找能按顺序对上最多段的锚点 —— 容忍分段、标点差异；
     * 3. 滑窗字符匹配率：等长窗口逐字比较 —— 容忍**替换**（错字、同音字）；
     * 4. 序列对齐（LCS）：允许在正文里跳过任意字符 —— 容忍**插入**（干扰码、广告文案）。
     *
     * 第 3、4 级不能互相取代，这一点用实测数据说明：
     * 划线原文「我是我，我也是他，我们……永不分离」（17 字），
     * 新版正文被插了一串干扰码变成 44 字（插入 27、替换 0）——
     * 等长滑窗只能拿到 0.412（后续字符全部错位），直接失败；
     * LCS 拿到 0.941，正常命中。反过来，纯替换场景两者都是 0.94，
     * 而 LCS 的 DP 成本远高于滑窗，所以滑窗必须先跑。
     *
     * 都不中返回 -1，调用方保留旧偏移交由下游按越界丢弃。
     *
     * @param near 旧偏移，用作并列时的偏好（避免同段文字在章内多次出现时跳到很远的地方）
     */
    fun findInText(text: String, needle: String, near: Int): Int {
        if (text.isEmpty() || needle.isEmpty()) return -1
        exactFind(text, needle, near)?.let { return it }
        segmentFind(text, needle, near)?.let { return it }
        val windowed = windowFind(text, needle, near)
        if (windowed >= 0) return windowed
        return alignFind(text, needle, near)
    }

    /** 一级：原文精确命中 */
    private fun exactFind(text: String, needle: String, near: Int): Int? {
        val hits = exactHits(text, needle)
        if (hits.isEmpty()) return null
        if (hits.size == 1) return hits[0]
        // 短划线（只有本通道可用）命中多处时，必须在旧偏移的可信邻域内才采信，
        // 否则宁可放弃重定位 —— 详见 [SHORT_HIGHLIGHT_TRUST_RADIUS]。
        if (needle.length < WINDOW_MIN_LEN) {
            val trusted = hits.firstOrNull { abs(it - near) <= SHORT_HIGHLIGHT_TRUST_RADIUS }
            return trusted
        }
        return hits.minByOrNull { abs(it - near) }
    }

    /** 收集 needle 在 text 里全部精确出现位置，上限 [MAX_EXACT_CANDIDATES] 个 */
    private fun exactHits(text: String, needle: String): List<Int> {
        if (needle.isEmpty() || needle.length > text.length) return emptyList()
        val hits = ArrayList<Int>(4)
        var idx = text.indexOf(needle)
        while (idx >= 0 && hits.size < MAX_EXACT_CANDIDATES) {
            hits.add(idx)
            idx = text.indexOf(needle, idx + 1)
        }
        return hits
    }

    /** 二级：片段覆盖率打分 */
    private fun segmentFind(text: String, needle: String, near: Int): Int? {
        // 长划线取 5 段、短划线取 2 段；片段太短会满章乱撞，太长约等于精确匹配
        val segCount = (needle.length / 8).coerceIn(2, 5)
        val segLen = needle.length / segCount
        if (segLen < 2) return null

        val segments = (0 until segCount).map { i ->
            val start = i * segLen
            val end = if (i == segCount - 1) needle.length else start + segLen
            needle.substring(start, end)
        }

        val candidates = ArrayList<Int>(16)
        var p = text.indexOf(segments[0])
        while (p >= 0 && candidates.size < MAX_ANCHORS) {
            candidates.add(p)
            p = text.indexOf(segments[0], p + 1)
        }
        if (candidates.isEmpty()) return null

        var bestPos = -1
        var bestScore = 0
        for (cand in candidates) {
            var score = 0
            var cursor = cand
            for (seg in segments) {
                val hit = text.indexOf(seg, cursor)
                // 片段跨度不超过原文长度的 2 倍，避免把八竿子打不着的段落拼在一起
                if (hit >= 0 && hit - cand <= needle.length * 2) {
                    score++
                    cursor = hit + seg.length
                }
            }
            val better = score > bestScore || (score == bestScore && bestPos >= 0 &&
                abs(cand - near) < abs(bestPos - near))
            if (better) {
                bestScore = score
                bestPos = cand
            }
        }
        // 至少过半片段能按顺序对上才算定位成功
        return if (bestScore * 2 >= segments.size) bestPos else null
    }

    /**
     * 三级：滑窗字符匹配率。
     *
     * 候选起点有两类来源，兼顾两种错位形态：
     * - 「旧偏移还大致有效、只是错字导致精确匹配失败」→ 旧偏移附近逐个位置扫描；
     * - 「正文章节整体重排、偏移完全不可信」→ 用 needle 的多个片段在文中反推起点，
     *   多取几段是因为错字位置随机，总有片段能绕开。
     */
    private fun windowFind(text: String, needle: String, near: Int): Int {
        val len = needle.length
        if (len < WINDOW_MIN_LEN || text.length < len) return -1

        val anchors = LinkedHashSet<Int>()

        // a) 旧偏移附近逐个位置
        val from = (near - SEARCH_RADIUS).coerceAtLeast(0)
        val to = (near + SEARCH_RADIUS).coerceAtMost(text.length - len)
        if (from <= to) {
            for (i in from..to) anchors.add(i)
        }

        // b) 多个片段的精确出现位置反推 needle 起点
        val probeCount = (len / 12).coerceIn(2, 4)
        val probeLen = 6.coerceAtMost(len)
        for (pi in 0 until probeCount) {
            val startAt = if (probeCount == 1) 0 else (len - probeLen) * pi / (probeCount - 1)
            if (startAt < 0 || startAt + probeLen > len) continue
            val seg = needle.substring(startAt, startAt + probeLen)
            var q = text.indexOf(seg)
            var count = 0
            while (q >= 0 && count < MAX_ANCHORS) {
                val cand = q - startAt
                if (cand >= 0 && cand + len <= text.length) anchors.add(cand)
                count++
                q = text.indexOf(seg, q + 1)
            }
        }
        if (anchors.isEmpty()) return -1

        var bestPos = -1
        var bestRatio = 0f
        for (start in anchors) {
            if (start + len > text.length) continue
            var match = 0
            for (k in 0 until len) {
                if (text[start + k] == needle[k]) match++
            }
            val ratio = match.toFloat() / len
            // 同分时优先离旧偏移近的，避免同段重复文字互相抢位
            val better = ratio > bestRatio ||
                (ratio == bestRatio && bestRatio > 0f && bestPos >= 0 &&
                    abs(start - near) < abs(bestPos - near))
            if (better) {
                bestRatio = ratio
                bestPos = start
            }
        }
        return if (bestRatio >= MIN_WINDOW_RATIO) bestPos else -1
    }

    /**
     * 四级：允许插入的序列对齐（LCS）。
     *
     * [windowFind] 是**等长**逐字比较，只能容忍替换：正文一旦被插入干扰码
     * （盗版站常见的「我@我，我%&+$也是他，我看书就上天天看书丅 t k s . 匚 0 m们」），
     * 插入点之后所有字符全部错位，比率会断崖式下跌。
     * 实测划线原文 17 字、新正文 44 字（插入 27、替换 0）时：
     * 等长滑窗 0.412（失败），LCS 0.941（命中）。
     *
     * 反过来 LCS 也不擅长替换：纯错字时它和滑窗都是 0.94，但 DP 成本高得多。
     * 所以这一级必须排在滑窗**之后**，只在滑窗明确失败时才跑。
     *
     * 候选起点复用滑窗的两类来源（旧偏移附近 + 片段反推），
     * 但每个候选都要跑一次 O(n·m) 的 DP，所以只取离旧偏移最近的
     * [MAX_ALIGN_CANDIDATES] 个，并用 [MAX_ALIGN_CELLS] 卡住总规模。
     */
    private fun alignFind(text: String, needle: String, near: Int): Int {
        val len = needle.length
        if (len < 6 || text.length < len) return -1

        val anchors = LinkedHashSet<Int>()
        val from = (near - SEARCH_RADIUS).coerceAtLeast(0)
        val to = (near + SEARCH_RADIUS).coerceAtMost(text.length - len)
        if (from <= to) {
            for (i in from..to) anchors.add(i)
        }
        val probeCount = (len / 12).coerceIn(2, 4)
        val probeLen = 6.coerceAtMost(len)
        for (pi in 0 until probeCount) {
            val startAt = if (probeCount == 1) 0 else (len - probeLen) * pi / (probeCount - 1)
            if (startAt < 0 || startAt + probeLen > len) continue
            val seg = needle.substring(startAt, startAt + probeLen)
            var q = text.indexOf(seg)
            var count = 0
            while (q >= 0 && count < MAX_ANCHORS) {
                val cand = q - startAt
                if (cand >= 0 && cand < text.length) anchors.add(cand)
                count++
                q = text.indexOf(seg, q + 1)
            }
        }
        if (anchors.isEmpty()) return -1

        val candidates = anchors.sortedBy { abs(it - near) }.take(MAX_ALIGN_CANDIDATES)

        var bestPos = -1
        var bestRatio = 0f
        var spentCells = 0L
        for (start in candidates) {
            // 窗口上限：原文两倍长再留余量。插入越多命中率越低，不能无限放宽窗口，
            // 否则长章节里随便一段都能靠「跳过」刷到 0.8 以上。
            val windowEnd = (start + len * 2 + 512).coerceAtMost(text.length)
            val window = text.substring(start, windowEnd)
            if (window.length < len) continue
            val cells = len.toLong() * window.length
            if (cells > MAX_ALIGN_CELLS) continue
            // 总预算：多个候选累计超了就停，避免单条划线在长章节里耗尽排版时间
            if (spentCells + cells > MAX_ALIGN_TOTAL_CELLS) break
            spentCells += cells
            val ratio = lcsLength(needle, window).toFloat() / len
            val better = ratio > bestRatio ||
                (ratio == bestRatio && bestRatio > 0f && bestPos >= 0 &&
                    abs(start - near) < abs(bestPos - near))
            if (better) {
                bestRatio = ratio
                bestPos = start
            }
        }
        return if (bestRatio >= MIN_ALIGN_RATIO) bestPos else -1
    }

    /**
     * 最长公共子序列长度（两行滚动 DP，空间 O(min(n,m))）。
     *
     * 用子序列而不是子串，是因为要的就是「允许跳过」——插入的干扰码被跳过，
     * 原文其余字符仍能按顺序对上，命中率不受插入长度影响。
     */
    private fun lcsLength(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val short = if (a.length <= b.length) a else b
        val long = if (a.length <= b.length) b else a
        val n = short.length
        var prev = IntArray(n + 1)
        var cur = IntArray(n + 1)
        for (j in 0 until long.length) {
            val ch = long[j]
            for (i in 1..n) {
                cur[i] = if (ch == short[i - 1]) {
                    prev[i - 1] + 1
                } else {
                    if (cur[i - 1] > prev[i]) cur[i - 1] else prev[i]
                }
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[n]
    }

    /**
     * 定位划线终点（配合 [alignFind] 处理插入了干扰码的正文）。
     *
     * 起点定位对了之后，**不能**简单地用「起点 + 原文长度」截断：
     * 中段插入的干扰码会把终点往前推，划线会被截短、盖不住原文末尾。
     * 这里改从原文尾部取短锚点在前文里找，锚点逐级缩短以容忍尾部错字。
     */
    fun findEndInText(text: String, needle: String, start: Int): Int {
        if (start < 0) return start
        for (tailLen in TAIL_ANCHOR_LENGTHS) {
            if (needle.length < tailLen) continue
            val tail = needle.substring(needle.length - tailLen)
            val hit = text.indexOf(tail, start)
            if (hit >= 0) return (hit + tailLen).coerceAtMost(text.length)
        }
        return (start + needle.length).coerceAtMost(text.length)
    }

    //endregion

    //region 目录整体归位

    /** 目录匹配的相似度下限：低于此值宁可不动，也不要挪到无关章节 */
    private const val MIN_TITLE_SCORE = 0.62f

    /**
     * 把一批书签按章节名整体对到新目录上，返回**新的** Bookmark 列表。
     *
     * 为什么要整体做、而不是每章各查各的：书签之间互相约束。
     * 「第485章」在新目录里可能对上好几章（同名分卷、重复章节名），
     * 但一整本书的书签按序号是单调递增的 —— 相邻两条书签的相对顺序
     * 是比单条相似度更强的证据。这里先逐条独立算候选，再做一次单调化修正。
     *
     * @param bookmarks 该书全部书签（调用方按 chapterIndex 排好序）
     * @param newToc 新书源目录
     * @return 与入参同序的归位结果；无法匹配的条目原样返回（**不会原地改动入参**）
     */
    fun remapToToc(bookmarks: List<Bookmark>, newToc: List<BookChapter>): List<Bookmark> {
        if (bookmarks.isEmpty() || newToc.isEmpty()) return bookmarks

        // 预建索引：归一化标题 -> 章号列表；去序号标题 -> 章号列表
        val exactIndex = HashMap<String, MutableList<Int>>(newToc.size)
        val looseIndex = HashMap<String, MutableList<Int>>(newToc.size)
        newToc.forEachIndexed { index, chapter ->
            val exact = normalizeTitle(chapter.title)
            if (exact.isNotEmpty()) exactIndex.getOrPut(exact) { ArrayList(1) }.add(index)
            val loose = stripSeriesSuffix(chapter.title)
            if (loose.isNotEmpty()) looseIndex.getOrPut(loose) { ArrayList(1) }.add(index)
        }

        val mapped = ArrayList<Int>(bookmarks.size)
        for (bookmark in bookmarks) {
            val oldIndex = bookmark.chapterIndex
            val title = bookmark.chapterName

            // 一级：归一化后精确命中。命中多个（同名章节）时用旧序号就近挑。
            // 注意：这里刻意**不做「章号去重」**——同一章挂多条划线是最常见的情况
            // （用户在一章里划了好几段），去重会把它们硬拆到重名的另一章上。
            val exactHits = exactIndex[normalizeTitle(title)]
            if (!exactHits.isNullOrEmpty()) {
                mapped.add(exactHits.minByOrNull { abs(it - oldIndex) } ?: oldIndex)
                continue
            }

            // 二级：剥掉系列序号后命中。此时「（1）（2）（3）」会撞在一起，
            // 只能靠旧序号就近挑，这也是这个降级必须放在精确之后的原因 ——
            // 精确匹配能分清 1/2/3 时就绝不会走这条。
            val looseHits = looseIndex[stripSeriesSuffix(title)]
            if (!looseHits.isNullOrEmpty()) {
                mapped.add(looseHits.minByOrNull { abs(it - oldIndex) } ?: oldIndex)
                continue
            }

            // 三级：整目录相似度打分（章节名被改写过、多了番外前缀等）
            mapped.add(bestTitleMatch(title, newToc) ?: oldIndex)
        }

        // 单调化：书签按序号递增，映射结果也应当基本递增，否则是匹配跳飞了
        enforceMonotonic(mapped)

        return bookmarks.mapIndexed { i, bookmark ->
            val target = mapped[i]
            if (target == bookmark.chapterIndex) bookmark else bookmark.rebaseTo(target)
        }
    }

    /**
     * 用字符二元组（bigram）Jaccard 相似度挑最像的一章。
     *
     * 中文没有空格，按词切分要先分词；二元组对错字、语序小改动都不敏感，
     * 拿来比章节名这类短文本正合适。
     */
    private fun bestTitleMatch(title: String, toc: List<BookChapter>): Int? {
        val target = stripSeriesSuffix(title)
        if (target.length < 2) return null
        val targetGrams = bigrams(target)

        var bestIndex = -1
        var bestScore = 0f
        toc.forEachIndexed { index, chapter ->
            val candidate = stripSeriesSuffix(chapter.title)
            if (candidate.length < 2) return@forEachIndexed
            val score = jaccard(targetGrams, bigrams(candidate))
            if (score > bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        if (bestIndex < 0 || bestScore < MIN_TITLE_SCORE) return null
        return bestIndex
    }

    private fun bigrams(s: String): Set<String> {
        if (s.length < 2) return emptySet()
        val set = HashSet<String>(s.length)
        for (i in 0 until s.length - 1) set.add(s.substring(i, i + 2))
        return set
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        var inter = 0
        // 遍历小的那侧
        val (small, large) = if (a.size <= b.size) a to b else b to a
        for (item in small) if (item in large) inter++
        val union = a.size + b.size - inter
        return if (union == 0) 0f else inter.toFloat() / union
    }

    /**
     * 把映射结果修成单调不减：从前往后扫，发现倒挂就拉回上一个值。
     *
     * 目录只可能整体平移或局部增删，书签的相对次序不该反过来。
     * 出现倒挂几乎必然是某条匹配跳飞了，拉回前一个位置比留着错位更安全 ——
     * 最坏情况是两条书签挤在同一章，而错位会跑到完全无关的章节。
     */
    private fun enforceMonotonic(mapped: MutableList<Int>) {
        for (i in 1 until mapped.size) {
            if (mapped[i] < mapped[i - 1]) {
                mapped[i] = mapped[i - 1]
            }
        }
    }

    //endregion

    //region 书签归位

    /**
     * 把书签的章节序号重新对到新目录的 [targetChapter] 上。
     *
     * 只有「按章节名匹配到、但 index 与库里不同」时才需要调用：库里存的 index
     * 是旧书源的，新目录里同一章的序号变了。跨章高亮按原有跨度整体平移，
     * 保持它覆盖的章数不变。
     *
     * 位置书签（`bookmarkType == 0`）只改 `chapterIndex`：它们的 `endChapterIndex`
     * 是默认值 0、不参与语义，按跨度平移会算出负数。
     *
     * **必须返回副本，不能原地改**：调用方 [BookmarkSourceMigrator] 要拿归位前后的
     * `chapterIndex` / `endChapterIndex` 对比，判断「有没有真的位移、要不要写库」。
     * `sortedBy` 只重排引用不复制元素，若这里 `return this` 原地修改，调用方取到的
     * 「旧值」与「新值」是同一个对象，比较恒等 → `moved` 永远为 false → 一条都不写库，
     * 整个换源归位会**静默失效**（内存里改了，但退出即丢，划线照样找不到）。
     */
    fun Bookmark.rebaseTo(targetChapter: Int): Bookmark {
        if (chapterIndex == targetChapter) return this
        val newEndChapterIndex = if (isTextHighlight) {
            if (endChapterIndex == chapterIndex) {
                // 同章高亮：起止同章，一起归位
                targetChapter
            } else {
                // 跨章高亮：保持跨度，整体平移
                targetChapter + (endChapterIndex - chapterIndex)
            }
        } else {
            endChapterIndex
        }
        return copy(chapterIndex = targetChapter, endChapterIndex = newEndChapterIndex)
    }

    /**
     * 用记录下来的划线原文重新定位章内偏移。
     *
     * 只在「本章是该划线的起始章」时改起点；跨章高亮的后续章起点恒为 0，不需要定位。
     * 末章终点同理按原文尾段重新定位。
     *
     * 终点**不能**用「新起点 + 旧跨度」推算：正文若被插入干扰码，起点之后的字符
     * 整体后移，旧跨度算出的终点会盖不住原文末尾（划线被截短）。统一走
     * [findEndInText] 的尾部锚点定位，插入多少都能对齐到原文真正的结尾。
     *
     * 定位结果**不写回数据库**：每次排版都从库里的旧值重新算，只要算法幂等
     * （同样的正文必然算出同样的位置），结果就是稳定的。写库会让每次翻页
     * 都触发一次 DB 写入，代价远大于收益。
     */
    fun Bookmark.relocateIn(chapterText: String, targetChapter: Int): Bookmark {
        if (!isTextHighlight) return this
        val raw = bookText.trim()
        if (raw.isEmpty()) return this

        if (targetChapter == chapterIndex) {
            val found = findInText(chapterText, raw, chapterPos)
            if (found >= 0) {
                chapterPos = found
                if (endChapterIndex == chapterIndex) {
                    // 同章高亮：终点按尾部锚点在原文里重新找，
                    // 不能用 旧终点 + 位移量 —— 插入会让位移量对不上正文实际长度。
                    // 注意这里不能只在「起点变了」时才走：起点恰好不变（如 found == chapterPos）
                    // 而正文被插入过时，旧 endChapterPos 仍是错的，终点依然要重算。
                    endChapterPos = findEndInText(chapterText, raw, found)
                        .coerceIn(chapterPos + 1, chapterText.length)
                }
            }
        }

        if (targetChapter == endChapterIndex && endChapterIndex != chapterIndex) {
            // 跨章末章：整条划线的尾部落在本章，同样按尾部锚点定位
            val found = findInText(chapterText, raw, endChapterPos - raw.length)
            if (found >= 0) {
                endChapterPos = findEndInText(chapterText, raw, found)
                    .coerceAtMost(chapterText.length)
            }
        }
        return this
    }

    //endregion
}
