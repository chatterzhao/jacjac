package dev.aircontrol.daemon.files

import dev.aircontrol.daemon.protocol.FileEntry
import java.io.File

/**
 * **列目录**（"这底下有什么"）。
 *
 * ## 为什么要有
 *
 * 文件面板那个按钮叫「看文件」✓，但它只能**读一个文件** ✗ —— 用户想"看看 build 里有什么"
 * 时没有任何办法 ✓（只能猜路径一个个试 ✗）。**"看"本来就该包含"列"** ✓。
 *
 * ## 规矩（每条对应一种"列出来一片混乱 / 卡死"的错法 ✗）
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **有上限**（默认 300 条 ✓） | 几千个文件的目录一次全塞给手机 ✗，界面卡住 ✓ |
 * | **说清"还有更多"** ✓ | 用户会以为"就这么多" ✗ |
 * | **目录排前面、再按名字** ✓ | 混着排，找个目录要翻半天 ✗ |
 * | **只能列工作目录里面** ✓ | 路径是手机给的 ✗，能拿来探别处的目录结构 ✗ |
 * | **不是一个目录就明说** ✓ | 拿文件当目录列 → 空列表 ✗，用户以为"这目录是空的" ✗ |
 *
 * 纯函数 ✓（[File] 进、[FileEntry] 出 ✓），所以能单测 ✓。
 */
object FileLister {

    /** 一次最多给多少条 ✓（手机上是列表，不是文件管理器 ✗）。 */
    const val MAX_ENTRIES = 300

    data class Result(val entries: List<FileEntry>, val truncated: Boolean)

    /** 解析要列的目录：返回 `目录` 或 `一句人话原因` ✓。 */
    fun resolveDir(path: String, cwd: String): Pair<File?, String> {
        // ⚠️ **不要复用 `FileUploader.resolveTarget`** ✗✓（第一版就是这么写的 ✓，结果
        // "列一个子目录"永远失败 ✗）：那是**写文件**的规矩 ✓，它会明确拒绝目录
        //（"目标是目录，不能当文件写" ✓）—— 而列目录要的**正是**目录 ✓。
        // 安全规矩是同一套 ✓（只允许工作目录里面 ✓），但判定条件相反 ✓ → 各写各的 ✓。
        if (path.isBlank()) return File(cwd) to ""

        val cwdFile = File(cwd).absoluteFile
        val f = File(path).let { if (it.isAbsolute) it else File(cwdFile, path) }
        val canonical = runCatching { f.canonicalFile }.getOrNull() ?: return null to "路径不合法"
        val cwdCanonical = runCatching { cwdFile.canonicalFile }.getOrNull() ?: cwdFile
        // 允许**就是**工作目录本身 ✓（`startsWith` 那种写法会把这种情形也挡掉 ✗）
        if (canonical != cwdCanonical && !canonical.path.startsWith(cwdCanonical.path + File.separator)) {
            return null to "只能看工作目录里（$cwdCanonical）"
        }
        if (!canonical.exists()) return null to "没有这个目录"
        if (!canonical.isDirectory) return null to "这不是目录（是个文件）"
        return canonical to ""
    }

    /** 列出来 ✓（目录在前、再按名字 ✓，有上限 ✓）。 */
    fun list(dir: File): Result {
        val all = runCatching { dir.listFiles() }.getOrNull() ?: return Result(emptyList(), false)
        val sorted = all.sortedWith(
            compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() },
        )
        val shown = sorted.take(MAX_ENTRIES).map {
            FileEntry(
                name = it.name,
                dir = it.isDirectory,
                sizeBytes = if (it.isDirectory) 0 else it.length(),
            )
        }
        return Result(shown, sorted.size > MAX_ENTRIES)
    }
}
