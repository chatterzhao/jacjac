package dev.aircontrol.app.util

// daemon 用 `tmux capture-pane -p -e` 拉全量画面，带 ANSI 转义。
// Phase 0 用等宽 Text 渲染，先把转义剥掉；Phase 1 再按参考项目做彩色 Span。

/**
 * ANSI 转义的**字母表**——**只此一份** ✓✓（2026-09-30 ✓）。
 *
 * ## 为什么把这些常量单独拎出来
 *
 * 剥转义的代码在本仓有**两处**，而且**用途确实不同** ✗✓（不是重复 ✓）：
 *
 * | | 输入 | 场景 |
 * |---|---|---|
 * | [stripAnsi]（本文件 ✓） | 一个**完整字符串** ✓ | `/ws` 那条终端面板的快照 ✓ |
 * | `terminal/TerminalBuffer` ✓ | **一帧一帧的字节** ✓ | 实时终端流（要跨帧等齐 ✓、保留行结构 ✓、回车覆写 ✓）|
 *
 * **但"哪些序列算转义"是同一份知识** ✓ —— 两边各写一遍就一定会**漂移** ✓✓：
 * 2026-09-30 对比时发现，`CHARSET` 原来只认 `ESC (` 与 `ESC )` ✗，
 * 而 `TerminalBuffer` 那边认 `( ) * + #` ✓ ⇒ **同一件事两个真相** ✓
 *（后者是对的 ✓：`ESC # 8` 之类也是合法设计符 ✓）。
 *
 * ⇒ 所以把**字母表**收在这里 ✓，两边都从这里取 ✓。
 */
const val ESC_CHAR: Char = '\u001B'

/**
 * **三字节**设计符的引导字符 ✓（`ESC` ＋ 其中一个 ＋ 一个字符 ＝ 共 3 个 ✓）。
 *
 * ⚠️ **`*` `+` `#` 一个都不能少** ✗✓ —— 少一个就会把后面的字符**漏成正文** ✓
 *（这条踩过 ✓：屏幕上那个孤零零的 `B` 就是这么来的 ✓）。
 */
const val ESC_DESIGNATOR_INTROS: String = "()*+#"

private val OSC = Regex("\\][^\\u0007]*(?:\\u0007|\\u001B\\\\)")
private val CSI = Regex("\\[[0-9;?]*[ -/]*[@-~]")
private val CHARSET = Regex("\\u001B[()*+#][0-9A-Za-z]")
private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

/**
 * 去掉 ANSI 转义与不可见控制字符；`\r` 一并去掉避免等宽 Text 里出现方块。
 *
 * ⚠️ 它**只适合"一次拿到完整字符串"的场景** ✓（快照 ✓）——
 * 用在**流式**的字节上会漏掉跨帧劈开的序列 ✗（那种场合用 `TerminalBuffer` ✓）。
 */
fun stripAnsi(text: String): String =
    text.replace(OSC, "")
        .replace(CSI, "")
        .replace(CHARSET, "")
        .replace("\r", "")
        .replace(CONTROL, "")
