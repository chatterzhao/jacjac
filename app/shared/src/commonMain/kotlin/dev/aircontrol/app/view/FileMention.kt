package dev.aircontrol.app.view

/**
 * 手机上的 `@` 文件补全：**纯函数**（能单测，不碰 UI）。
 *
 * ## 为什么要有这个功能
 *
 * 让 AI 干活时，"指哪个文件"是最常说不清的一件事 —— 在手机上把路径打全几乎不可能 ✗。
 * 而**Server服务端本来就有一份全量文件索引**（codex 的 `fuzzyFileSearch` 就是拿它搜），
 * 我们只要接线：打 `@` + 几个字，候选就出来，点一下就插进输入框。
 *
 * ## 为什么单独抽成纯函数
 *
 * 这里全是**字符串边界**的活：`@` 在中间、`@` 后面有空格、草稿里有好几个 `@`、
 * 插进去的路径本身带空格…… 这些用手点很难点全，而错法都是"补全出来的路径不对" ——
 * 在手机上看起来只是"AI 说找不到文件" ✗，最难查。所以放在这里用测试钉住。
 */
object FileMention {

    /**
     * 取出"正在输入的那个查询"——光标所在的 `@xx` 里的 `xx`。
     *
     * 规则（都是为了让"什么时候该弹候选"符合直觉）：
     * - 找**最后一个** `@`：用户可能先写了别的，又回头补一个；
     * - `@` 之后**不能有空格**（有空格就说明那个 `@` 已经写完了，不该再弹）；
     * - `@` 前一个字符是**字母/数字**时不算（`a@b` 是邮箱，不是补全 ✗）；
     * - 没有 `@`、或 `@` 后面已经有空格 → `null`（= 不补全）。
     *
     * 注意 `@` 后为空串是**合法的查询**（用户刚打下 `@`）—— 返回 `""` 而不是 `null`，
     * 界面据此可以先不搜、但也不该把它当成"没有在补全"。
     */
    fun atQuery(text: String): String? {
        val at = text.lastIndexOf('@')
        if (at < 0) return null
        // `@` 前是字母/数字 → 是邮箱那种，不补全
        if (at > 0) {
            val prev = text[at - 1]
            if (prev.isLetterOrDigit()) return null
        }
        val tail = text.substring(at + 1)
        if (tail.any { it.isWhitespace() }) return null
        return tail
    }

    /**
     * 把正在输入的那个 `@xx` 换成**提及**（`@路径`）。
     *
     * ⚠️ **`@` 要留着** —— 它就是 AI CLI 的「引用这个文件」语法（codex / claude 都认）。
     * 我第一版把 `@` 吃掉了（`@Code` → `daemon/Main.kt`），那样 AI 只会把它当成
     * **一句普通的话**：文件不会被读进去，而用户以为自己"指了那个文件" ✗ ——
     * 这种错在界面上完全看不出来（输入框里确实出现了一条路径）。
     *
     * ⚠️ **路径含空格时不做转义**：CLI 各自怎么转义没实测过，**不发明语法** ✗。
     * 现在的行为是原样插入，属于已知的没验到的地方（见 roadmap 那一条）。
     *
     * 找不到 `@xx` 时**原样返回**（调用方可能晚了一拍，但那不该把用户写的字吃掉 ✗）。
     */
    fun replaceAtQuery(text: String, path: String): String {
        val at = text.lastIndexOf('@')
        if (at < 0) return text
        val tail = text.substring(at + 1)
        if (tail.any { it.isWhitespace() }) return text
        return text.substring(0, at) + "@" + path
    }
}
