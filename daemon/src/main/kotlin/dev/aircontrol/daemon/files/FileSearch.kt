package dev.aircontrol.daemon.files

import java.io.File

/**
 * Server服务端自己的**文件模糊搜索** —— `@` 补全的兜底实现。
 *
 * ## 为什么要有它
 *
 * `@` 文件补全原来**只有 codex 会话能用** ✗（靠 app-server 自带的 `fuzzyFileSearch` ✓）。
 * 用 Claude / Gemini / 任何别的 CLI 时，手机上打 `@` 出来的是那句
 * 「文件搜索要 codex 会话」✗ —— 而"想引用一个文件"跟用哪个 AI **毫无关系** ✓。
 *
 * ## 规矩（每条都对应一种"搜索把Server服务端拖死"的错法）
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **有上限地走**（文件数 + 深度） | 在大仓库/家目录上边走边超时，用户等一个转圈 ✗ |
 * | **跳过重目录**（`.git` / `node_modules` / `build` …） | 这几处占整个仓库 90% 以上的文件数 ✗，搜出来的还全是不想看的 |
 * | **只看文件名与相对路径，不读内容** | 读内容 = 把"补全"变成一次全盘 IO ✗ |
 * | **有界返回**（默认 20 条） | 一次推几百条给手机，界面白花花一片 ✗ |
 *
 * 评分是**纯函数**（[score]）✓，所以排序能单测 ✓。
 */
object FileSearch {

    /** 走路时的上限：文件数（防大仓库 ✗）。 */
    const val MAX_FILES = 20_000

    /** 走路时的上限：深度（防超深目录 ✗）。 */
    const val MAX_DEPTH = 8

    /** 一次最多给几条（手机上是补全列表，不是搜索结果页 ✓）。 */
    const val DEFAULT_LIMIT = 20

    /** 这些目录名不进去：它们占文件数的大头，而且用户几乎不会想 @ 它们里的东西 ✓。 */
    val SKIP_DIRS = setOf(
        ".git", ".hg", ".svn", "node_modules", "build", "dist", "out", "target",
        ".gradle", ".idea", ".venv", "venv", "__pycache__", ".cache", ".next", "Pods",
    )

    /**
     * 在 [root] 下按 [query] 找文件，返回**相对 root 的路径**（最多 [limit] 条）。
     *
     * 匹配规则：[query] 的字符要**按顺序**出现在"相对路径"里（子序列匹配 ✓，
     * 像编辑器那样 `smk` 能搜到 `src/main/kotlin` ✓）；大小写不敏感 ✓。
     *
     * ## ⚠️ 返回的路径**一律用 `/`** ✓✓（2026-09-26 修 ✓）
     *
     * 原因不是审美 ✗：这条路径会**原样进到手机上的输入框** ✓（`@src/main/kotlin/Main.kt` ✓），
     * 而且 [score] 里"文件名那一段"是用 `substringAfterLast('/')` 取的 ✓ ——
     * 一旦在 Windows 上返回 `src\main\kotlin\Main.kt` ✗，那一句取到的就是**整条路径** ✗✓，
     * 于是"文件名命中加分"这套**全部失效** ✓：搜 `main` 会先给 `docs\main-notes.md` ✗，
     * 而 `src\main\kotlin\Main.kt` 排在后面 ✓（真机实测就是这条把测试跑红的 ✓）。
     *
     * 协议上**没有**规定分隔符 ✗ —— 所以这里定一条 ✓：**线上永远是 `/`** ✓
     *（`invariantSeparatorsPath` 就是 Kotlin 给这件事准备的 ✓）。
     * Java 的 `File` 在 Windows 上**同时认**两种分隔符 ✓，所以读回来照样能用 ✓。
     */
    fun search(root: File, query: String, limit: Int = DEFAULT_LIMIT): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val candidates = mutableListOf<String>()
        walk(root, root, 0, candidates)
        return candidates
            .map { it to score(it, q) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
            .take(limit)
            .map { it.first }
    }

    private fun walk(root: File, dir: File, depth: Int, out: MutableList<String>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in children) {
            if (out.size >= MAX_FILES) return
            val name = f.name
            if (f.isDirectory) {
                if (name in SKIP_DIRS || name.startsWith(".")) continue
                walk(root, f, depth + 1, out)
            } else {
                if (name.startsWith(".")) continue
                // ⚠️ **`invariantSeparatorsPath` 不能省** ✗✓（见 KDoc：`\` 会让打分与 `@` 补全一起走样 ✓）
                out.add(f.relativeTo(root).invariantSeparatorsPath)
            }
        }
    }

    /**
     * 打分：**子序列匹配**，并偏好"最后一段（文件名）命中"与"路径短"的 ✓。
     *
     * 返回 0 = 不匹配 ✓（调用方据此过滤）。
     */
    fun score(path: String, lowerQuery: String): Int {
        val lower = path.lowercase()
        // ① 必须是子序列
        var i = 0
        for (c in lower) {
            if (i < lowerQuery.length && c == lowerQuery[i]) i++
        }
        if (i < lowerQuery.length) return 0

        var s = 100
        val fileName = lower.substringAfterLast('/')
        // ② 文件名里能顺序命中 → 更像用户想要的 ✓（`Main.kt` 比 `src/main/...` 更直接）
        var j = 0
        for (c in fileName) {
            if (j < lowerQuery.length && c == lowerQuery[j]) j++
        }
        if (j == lowerQuery.length) s += 50
        // ③ 文件名**以查询开头** → 再加分（`Main.kt` 搜 `main` ✓）
        if (fileName.startsWith(lowerQuery)) s += 30
        // ③′ **名字（去掉扩展名）正好等于查询** → 最像"我就是要这个文件" ✓
        //（`main` → `main.kt` 比 `main-notes.md` 更贴 ✓；第一版没这条，
        //  两者几乎同分，最后靠"路径短"决胜 —— 结果 `docs/main-notes.md` 赢了 ✗，
        //  实测就是这么发现的 ✓）
        if (fileName.substringBeforeLast('.') == lowerQuery) s += 40
        // ④ 连续命中（不是散在整条路径里）→ 更像"这个名字"✓
        if (lower.contains(lowerQuery)) s += 20
        // ⑤ 路径越短越好（同等条件下先给浅的 ✓）
        s -= path.length / 4
        return s
    }
}
