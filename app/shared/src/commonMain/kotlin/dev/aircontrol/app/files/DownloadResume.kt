package dev.aircontrol.app.files

/**
 * 「再点一次下载」时该怎么办 —— **纯逻辑**（能单测 ✓，不用起界面 ✓）。
 *
 * ## 为什么要有这一层
 *
 * 断点续传的**通道**已经有了 ✓（`file_download` 带 `fromChunk` ✓，块号是绝对的 ✓）。
 * 但界面上要下决心的事有三件 ✓，**每一件猜错都会悄悄给用户一个坏文件** ✗：
 *
 * | 问题 | 猜错会怎样 |
 * |---|---|
 * | 这次从第几块开始要？ | 从 0 要 ✗ → 已下的一半白下；从错的地方要 ✗ → **文件接错位置** ✗ |
 * | 手里攒的那半截还要不要？ | 清掉 ✗ → 接着下的内容接到空缓冲里 ✓，文件**少了前半截** ✗ |
 * | 该不该跟用户说"这是接着下"？ | 不说 ✗ → 用户以为又从零开始 ✓（其实没重下 ✓，他会白等或乱猜 ✓） |
 *
 * ⚠️ **同一路径才续传** ✓：换了文件还接着上一份的偏移 ✗，那是**张冠李戴** ✗。
 */
object DownloadResume {

    /** 手上这份下载的状态（会话里存着的那几个字段 ✓）。 */
    data class State(
        val path: String = "",
        /** 已经拿到**多少块**（= 已收到的最大绝对块号 + 1 ✓；0 = 什么都没有 ✓）。 */
        val receivedChunks: Int = 0,
        /** 上一次下到一半就断了（不是下完 ✓，也不是没开始 ✓）。 */
        val interrupted: Boolean = false,
    )

    /** 这次该怎么办 ✓。 */
    data class Plan(
        /** 向Server服务端要"从第几块开始" ✓。 */
        val fromChunk: Int,
        /** 手里攒的那半截**留着**（true ✓）还是清掉（false ✓）。 */
        val keepPartial: Boolean,
        /** 提示里要不要说"接着下"✓。 */
        val resuming: Boolean,
    )

    /**
     * 决定这一次下载怎么走 ✓。
     *
     * [path] 是用户这次点的路径 ✓，[state] 是上次留下的状态 ✓。
     */
    fun plan(path: String, state: State): Plan {
        val same = path.isNotBlank() && path == state.path
        val canResume = same && state.interrupted && state.receivedChunks > 0
        return if (canResume) {
            Plan(fromChunk = state.receivedChunks, keepPartial = true, resuming = true)
        } else {
            // 换了文件 / 上次已经下完 / 什么都没收到 → 老老实实从头来 ✓（并且把旧缓冲清掉 ✗）
            Plan(fromChunk = 0, keepPartial = false, resuming = false)
        }
    }

    /** 断线/出错时那句提示 ✓：**必须说清已经拿到多少** ✓，否则用户不知道"接着下"能不能省事 ✓。 */
    fun interruptedNote(receivedChunks: Int, receivedBytes: Long): String {
        if (receivedChunks <= 0) return "下载断了，再点一次「下载」重来。"
        return "下载断了（已拿到 $receivedChunks 块 / ${humanBytes(receivedBytes)}）—— 再点一次「下载」就接着下。"
    }

    /** 接着下之前那句提示 ✓。 */
    fun resumingNote(fromChunk: Int, receivedBytes: Long): String =
        "接着下：已有 $fromChunk 块（${humanBytes(receivedBytes)}）…"

    private fun humanBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "${bytes / (1024 * 1024)} MB"
    }
}
