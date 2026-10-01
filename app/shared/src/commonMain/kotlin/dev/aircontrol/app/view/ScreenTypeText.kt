package dev.aircontrol.app.view

/**
 * 把用户输入的一段文字包成 `/screen` 的 `{"type":"text","text":…}` 报文。
 *
 * ## 为什么要自己转义
 *
 * 报文是 JSON，而**用户打的字什么都可能有**：引号、反斜杠、换行、控制字符、
 * 中文、emoji。少转义一个引号，Server服务端解析出来的就是半句话（或者干脆丢掉整条），
 * 而症状是"打了没反应"——最难查的那种。
 *
 * 不用现成的 JSON 序列化器，是因为这里只有一个字符串字段：**自己能写对、也能测**
 *（`jsonEscape` 有 8 条用例）。Server服务端那边收到之后还会用 `org.json` 再解一遍 ✓。
 *
 * ⚠️ 控制字符（U+0000–U+001F）**必须转义** —— JSON 规范不允许字符串里出现裸控制字符，
 * 而终端里复制粘贴带个 `\u0007` 是常事。
 */
internal fun screenTypeParams(value: String, mods: List<String> = emptyList()): String =
    if (mods.isEmpty()) {
        """{"text":"${jsonEscape(value)}"}"""
    } else {
        // ⚠️ **带修饰键时把 mods 一起发** ✓✓（2026-09-26 加 ✓）：Server服务端收到就会**按"按键事件"送** ✓，
        // 于是 `Ctrl+A` / `Ctrl+C` 这种组合才发得出去 ✓（`text` 那条路只认字符、表达不了修饰键 ✗）。
        """{"text":"${jsonEscape(value)}","mods":[${mods.joinToString(",") { "\"${jsonEscape(it)}\"" }}]}"""
    }

/** JSON 字符串内容的转义（不含两边引号）。**纯函数，单独测。** */
internal fun jsonEscape(value: String): String = buildString(value.length + 8) {
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else ->
                if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
        }
    }
}
