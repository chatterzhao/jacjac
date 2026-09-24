package dev.aircontrol.app.files

/**
 * 上传文件名的清洗（**纯函数 ✓，所以能单测 ✓**）。
 *
 * 名字来自系统选择器 ✓ —— 但那是**别的 App 给的** ✓，不能直接信 ✗：
 * 里面可能出现 `../`（路径穿越 ✗）、或者 Windows/安卓上非法的字符 ✗。
 * 执行端那边**也有**一道同样的关 ✓（两边都拦 ✓ —— 界面这层是为了让用户**早点**看到
 * 一个干净名字 ✓，而不是为了替代对端的防线 ✗）。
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
