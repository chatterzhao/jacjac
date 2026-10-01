package dev.aircontrol.term

import com.termux.terminal.TerminalBuffer
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

/**
 * 终端屏幕：把 PTY 的**原始字节**执行成字符网格。
 *
 * 这是「终端管道」的另一半（见 [docs/terminal-pipe-design.md]）：
 * daemon 只搬运字节，字节里全是**指令**（`ESC[2J` 清屏、`ESC[3;5H` 定位…），
 * 必须有人执行它们、维护一张 (行,列) 网格——就是本类。
 *
 * **职责边界（见 docs/terminal-pipe-design.md §5.1）**：
 * 屏幕的权威只有一处——有 tmux 时是 tmux，daemon 只搬字节、**不维护第二份屏幕**。
 * 本类的主使用者是**Client客户端**（手机渲染）；daemon 只在测试里用它核对管道。
 * 只有走 E004 降级（无 tmux、裸 Shell）时，daemon 才可能自己保屏——
 * 那是**替代** tmux，不是叠加。
 *
 * 底层是 vendored 的 Termux 终端模拟器（Apache-2.0），我们只做封装。
 */
class TerminalScreen(
    cols: Int,
    rows: Int,
    transcriptRows: Int = DEFAULT_TRANSCRIPT_ROWS,
) {
    /** 模拟器回调出来的「要写回 PTY 的字节」——比如它自己生成的应答序列。 */
    var onWriteToPty: ((ByteArray) -> Unit)? = null

    private val emulator: TerminalEmulator

    init {
        val output = object : TerminalOutput() {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                onWriteToPty?.invoke(data.copyOfRange(offset, offset + count))
            }

            override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
            override fun onCopyTextToClipboard(text: String?) = Unit
            override fun onPasteTextFromClipboard() = Unit
            override fun onBell() = Unit
            override fun onColorsChanged() = Unit
        }
        emulator = TerminalEmulator(output, cols, rows, transcriptRows, NO_OP_CLIENT)
    }

    val columns: Int get() = emulator.mColumns
    val screenRows: Int get() = emulator.mRows

    /** 备用屏（vim/htop/less 的 TUI 跑在这上面）。 */
    val isAlternateBuffer: Boolean get() = emulator.isAlternateBufferActive

    val cursorRow: Int get() = emulator.cursorRow
    val cursorCol: Int get() = emulator.cursorCol

    val title: String? get() = emulator.title

    /**
     * 方向键/Home/End 的编码取决于这个模式：关闭时发 `CSI A`，开启时发 `SS3 A`。
     * 合成按键（常用键条）必须按它来编码，否则 vim 里方向键会失灵。
     */
    val cursorKeysApplicationMode: Boolean get() = emulator.isCursorKeysApplicationMode

    /** 小键盘模式（DECKPAM），同上。 */
    val keypadApplicationMode: Boolean get() = emulator.isKeypadApplicationMode

    /** 吃进 PTY 的原始字节。这是唯一的输入口——不需要按 CLI 区分。 */
    fun feed(bytes: ByteArray, length: Int = bytes.size) {
        emulator.append(bytes, length)
    }

    fun feed(text: String) = feed(text.toByteArray())

    /** Client客户端把屏幕网格尺寸告诉模拟器；内核侧由 PTY 的 TIOCSWINSZ 负责。 */
    fun resize(cols: Int, rows: Int) = emulator.resize(cols, rows)

    /**
     * 远端程序是否开着鼠标上报（DECSET 1000/1002）。
     * tmux 配 `mouse on` 后就会开——这时**滚动应该发滚轮事件让它自己滚**，
     * 因为 tmux 把屏幕切到了备用屏（本地没有回滚缓冲）。
     */
    val isMouseTrackingActive: Boolean get() = emulator.isMouseTrackingActive

    /**
     * 发一个滚轮事件。**编码交给模拟器**（它会按协商好的 SGR/X10 模式生成），
     * 我们只表达「向上/向下滚」。
     */
    fun sendMouseWheel(up: Boolean, col: Int = 1, row: Int = 1) {
        emulator.sendMouseEvent(
            if (up) TerminalEmulator.MOUSE_WHEELUP_BUTTON else TerminalEmulator.MOUSE_WHEELDOWN_BUTTON,
            col,
            row,
            true,
        )
    }

    /**
     * 一次「点击」：按下 + 抬起。
     *
     * 远端开了鼠标上报时才有意义——tmux 的鼠标选中、vim 的 `:set mouse=a` 都靠它。
     * 坐标是**终端格**（1 起），不是像素。
     */
    fun sendMouseClick(col: Int, row: Int) {
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, col, row, true)
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, col, row, false)
    }

    private val buffer: TerminalBuffer get() = emulator.screen

    /** 第 [y] 行（0 起，屏幕内）的文本，去掉行尾空白。 */
    fun line(y: Int): String =
        buffer.getSelectedText(0, y, columns, y).trimEnd()

    /** 当前可见屏幕的全部行。 */
    fun lines(): List<String> = (0 until screenRows).map(::line)

    /** 含回滚缓冲的全文。 */
    fun transcript(): String = buffer.transcriptText

    /**
     * 回滚缓冲里有多少行可看。
     *
     * ⚠️ **备用屏（vim/less/htop 的 TUI）没有回滚缓冲**——滚动得靠发方向键，
     * 见 [TerminalEmulator] 的使用约定与 docs/terminal-pipe-design.md。
     */
    val scrollbackRows: Int get() = if (isAlternateBuffer) 0 else buffer.activeTranscriptRows

    fun reset() = emulator.reset()

    // ---- 渲染用：逐格访问（不再分配对象，供 View 每帧调用）----

    /**
     * 行号换算：`row` 是「屏幕相对」的——0 是当前可见区的第一行，
     * **负数表示回滚缓冲**（-1 是上一行）。越界时返回 null。
     */
    private fun rowOrNull(row: Int): com.termux.terminal.TerminalRow? =
        if (row < -scrollbackRows || row >= screenRows) null else runCatching { buffer.getRow(row) }.getOrNull()

    /**
     * 写进渲染缓冲：把第 [row] 行的字符拷进 [dest]，返回实际字符数。
     * 复用同一个 `CharArray` 可以避免每帧分配。
     */
    fun copyRowChars(row: Int, dest: CharArray): Int {
        val line = rowOrNull(row) ?: return 0
        val n = minOf(line.spaceUsed, dest.size)
        System.arraycopy(line.mText, 0, dest, 0, n)
        return n
    }

    /** 第 [row] 行第 [col] 列对应的字符在行字符数组里的起始下标（宽字符会占两列）。 */
    fun cellStartIndex(row: Int, col: Int): Int = rowOrNull(row)?.findStartOfColumn(col) ?: 0

    /** 第 [row] 行第 [col] 列这个**格子**的起止字符下标；空区间表示这是宽字符的延续列。 */
    fun cellCharRange(row: Int, col: Int): IntRange {
        if (rowOrNull(row) == null) return IntRange.EMPTY
        val start = cellStartIndex(row, col)
        val end = cellStartIndex(row, col + 1)
        return start until end
    }

    fun cellStyle(row: Int, col: Int): Long = rowOrNull(row)?.getStyle(col) ?: 0L

    companion object {
        const val DEFAULT_TRANSCRIPT_ROWS = 1000

        /** 模拟器要的Client客户端回调里，我们只关心「屏幕变了」和日志；其余用不上。 */
        private val NO_OP_CLIENT = object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession?) = Unit
            override fun onTitleChanged(changedSession: TerminalSession?) = Unit
            override fun onSessionFinished(finishedSession: TerminalSession?) = Unit
            override fun onCopyTextToClipboard(session: TerminalSession?, text: String?) = Unit
            override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
            override fun onBell(session: TerminalSession?) = Unit
            override fun onColorsChanged(session: TerminalSession?) = Unit
            override fun onTerminalCursorStateChange(state: Boolean) = Unit
            override fun getTerminalCursorStyle(): Int? = null
            override fun logError(tag: String?, message: String?) = Unit
            override fun logWarn(tag: String?, message: String?) = Unit
            override fun logInfo(tag: String?, message: String?) = Unit
            override fun logDebug(tag: String?, message: String?) = Unit
            override fun logVerbose(tag: String?, message: String?) = Unit
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
            override fun logStackTrace(tag: String?, e: Exception?) = Unit
        }
    }
}
