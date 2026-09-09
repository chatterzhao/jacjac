package dev.aircontrol.app.util

// daemon 用 `tmux capture-pane -p -e` 拉全量画面，带 ANSI 转义。
// Phase 0 用等宽 Text 渲染，先把转义剥掉；Phase 1 再按参考项目做彩色 Span。

private val OSC = Regex("\\][^]*(?:|\\\\)")
private val CSI = Regex("\\[[0-9;?]*[ -/]*[@-~]")
private val CHARSET = Regex("[()][0-9A-Za-z]")
private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

/** 去掉 ANSI 转义与不可见控制字符；`\r` 一并去掉避免等宽 Text 里出现方块。 */
fun stripAnsi(text: String): String =
    text.replace(OSC, "")
        .replace(CSI, "")
        .replace(CHARSET, "")
        .replace("\r", "")
        .replace(CONTROL, "")
