package dev.aircontrol.app.files

import dev.aircontrol.app.protocol.FileEntry

/**
 * 列目录那点**纯逻辑**（能单测 ✓，不用起界面 ✓）。
 *
 * 判据盯的是两件容易糊弄过去的事 ✗：
 * ① **"还有更多"必须说出来** ✓ —— 不说的话，用户对着 300 条里的前 300 条，
 *    会以为"这个目录就这么多" ✗；
 * ② **子路径要拼对** ✓ —— 拼接错一个斜杠，点进去就报"没有这个目录" ✗，
 *    而用户完全看不出是界面的锅 ✓。
 */
object FileListText {

    /** 一句话概括：`3 个目录 · 12 个文件` ✓（空目录明确说"空的" ✓，而不是一片空白 ✗）。 */
    fun summary(entries: List<FileEntry>, truncated: Boolean): String {
        if (entries.isEmpty()) return "这个目录是空的"
        val dirs = entries.count { it.dir }
        val files = entries.size - dirs
        val head = buildString {
            if (dirs > 0) append("$dirs 个目录")
            if (dirs > 0 && files > 0) append(" · ")
            if (files > 0) append("$files 个文件")
        }
        return if (truncated) "$head（还有更多，先显示这些）" else head
    }

    /**
     * 点进一个条目之后，路径该变成什么 ✓。
     *
     * [parent] 是当前列的目录 ✓（空 = Server服务端的工作目录根 ✓）——
     * 空的时候**不要**拼成 `/name` ✗（那会变成绝对路径、被Server服务端拒掉 ✓）。
     */
    fun childPath(parent: String, name: String): String {
        val p = parent.trim().trimEnd('/')
        return if (p.isEmpty()) name else "$p/$name"
    }

    /** 往上一层 ✓（根目录时返回空串 = 还是根 ✓，不会拼出 `..` ✗）。 */
    fun parentPath(current: String): String {
        val c = current.trim().trimEnd('/')
        val i = c.lastIndexOf('/')
        return if (i < 0) "" else c.substring(0, i)
    }

    /** 给一行人看的右侧小字：目录不给大小（给了反而是编的 ✗），文件给人话 ✓。 */
    fun sizeLabel(entry: FileEntry): String = if (entry.dir) "目录" else humanSize(entry.sizeBytes)

    private fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
        else -> "${bytes / (1024L * 1024 * 1024)} GB"
    }
}
