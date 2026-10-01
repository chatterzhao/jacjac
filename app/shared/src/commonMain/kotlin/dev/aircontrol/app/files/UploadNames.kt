package dev.aircontrol.app.files

/**
 * 上传文件名的清洗（**纯函数 ✓，所以能单测 ✓**）。
 *
 * 名字来自系统选择器 ✓ —— 但那是**别的 App 给的** ✓，不能直接信 ✗：
 * 里面可能出现 `../`（路径穿越 ✗）、或者 Windows/安卓上非法的字符 ✗。
 * Server服务端那边**也有**一道同样的关 ✓（两边都拦 ✓ —— 界面这层是为了让用户**早点**看到
 * 一个干净名字 ✓，而不是为了替代Server服务端的防线 ✗）。
 */
object UploadNames {

    /** 去掉目录部分，只留最后一段 ✓；再清掉危险字符 ✓；空了就给个默认名 ✓。 */
    fun safeName(raw: String): String {
        var n = raw.substringAfterLast('/').substringAfterLast('\\')
        n = n.replace("..", "_")
        n = n.map { c -> if (c.isLetterOrDigit() || c in "._- ()[]{}") c else '_' }.joinToString("")
        n = n.trim().trimStart('.')
        // ⚠️ **"只剩标点"也算没名字** ✗：`...` 清完会变成 `_.` 这种 ✓ —— 它对用户没有意义 ✓，
        // 而且很容易在别的系统上出问题 ✗ → 一律退回默认名 ✓（测试就是这么要求的 ✓）。
        if (n.isBlank() || n.none { it.isLetterOrDigit() }) return "upload.bin"
        // 太长的名字有些文件系统直接失败 ✗ → 截一下（保留扩展名 ✓）
        if (n.length > 120) {
            val ext = n.substringAfterLast('.', "")
            val stem = n.substringBeforeLast('.', n).take(110)
            n = if (ext.isNotEmpty()) "$stem.$ext" else stem
        }
        return n
    }
}

/**
 * 算出**该传到哪个路径**（Server服务端视角的相对路径 ✓）。
 *
 * 规则（界面上的路径框是"给下载/读用的"，顺过来当上传目标 ✓）：
 *
 * | 用户填的 | 结果 | 为什么 |
 * |---|---|---|
 * | 空 | `文件名` | 老行为不变 ✓（落在工作目录根下 ✓） |
 * | `build/`（以斜杠结尾） | `build/文件名` | 明显是"传到这个目录里" ✓ |
 * | `docs/notes.md` | `docs/文件名` | 填的是**某个文件**时，意思是"传到它旁边" ✓ |
 * | `文件名`（没有斜杠） | `文件名` | 分不清是目录还是文件 ✓ —— 退回最保守的行为 ✓，不猜 ✗ |
 *
 * ⚠️ **这里不负责安全** ✗：`..` 之类由Server服务端拦 ✓（它只允许写到工作目录里 ✓）。
 * 这里只决定"用户那句话是什么意思" ✓。
 */
fun uploadTargetPath(typed: String, fileName: String): String {
    val t = typed.trim()
    if (t.isEmpty()) return fileName
    if (t.endsWith("/")) return t + fileName
    val slash = t.lastIndexOf('/')
    if (slash < 0) return fileName          // 没有斜杠 → 不猜 ✓
    return t.substring(0, slash + 1) + fileName
}
