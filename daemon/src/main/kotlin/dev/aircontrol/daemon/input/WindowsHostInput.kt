package dev.aircontrol.daemon.input

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Union

/**
 * Windows 的输入注入：**JNA 直调 `user32!SendInput`**。
 *
 * ## 为什么是 SendInput（而不是 `java.awt.Robot`）
 *
 * 和 macOS 那份同样的两条理由 ✓（见 [MacHostInput] 的注释 ✓）：
 * ① `Robot` 要求 AWT 初始化完成 ✗ —— 无桌面的服务进程里直接废 ✓；
 * ② **Robot 打中文要靠键盘布局** ✗，而 `SendInput` 的 `KEYEVENTF_UNICODE` 把
 *    UTF-16 码元直接塞进事件里 ✓，**完全不经过键盘布局** ✓ —— 这正是"打得出字"那条判据要的 ✓。
 *
 * ## ⚠️ 这里最要命的东西是**结构对齐** ✗✓
 *
 * `INPUT` 是个"`DWORD type` + 一个 union"的结构 ✓，在 **x64 上是 40 字节**、x86 上 28 ✓
 *（union 里最宽的是 `MOUSEINPUT`，含一个 `ULONG_PTR dwExtraInfo` ✓ → 8 字节对齐 ✓）。
 * 填错 `cbSize` 或字段偏移错位时 ✗，**`SendInput` 不报错、只是什么都不发生** ✓✓ ——
 * 于是用户看到的是"点了没反应" ✓，和 macOS 缺辅助功能权限时一模一样地难查 ✓。
 * 所以：① [WindowsHostInput.inputSize] 把尺寸暴露出来 ✓，有**确定性单测**钉住 40 ✓；
 * ② **每次都检查 `SendInput` 的返回值** ✓ —— 但**它不是"落地了"的证据** ✗✓（2026-09-25 实测纠正 ✓）。
 *    它只说"我**排进队列**了" ✓ —— 排在后面被 **UIPI / 完整性级别 / 会话规则**丢掉 ✗，
 *    返回值照样是满的 ✓✓。实测经过：对面桌面上弹着一个**更高完整性级别**的防火墙对话框 ✓，
 *    我们的点击**全部被丢掉** ✗，而返回值、日志一切正常 ✓ —— 我照"没报错就是成功"推了一轮 ✗，
 *    最后是**基线**（什么都不点连读三次光标 ✓）把它戳穿的 ✓。
 *    → 所以这里的返回值只能**排除明显失败**（返回 0 ✓）；**要证明落地，只能让目标端自己报** ✓✓
 *      （和项目里那条老规矩是同一句 ✓：`key-reporter` / 帧 / 文件 ✓，都不是我们这边说了算 ✓）。
 *
 * ## 能力面（诚实报 ✓）
 *
 * `click` / `text` 都报可用 ✓（鼠标 + Unicode 都做了 ✓）；`permissionSettings` 为 null ✓
 * —— Windows 这边没有"去设置里开个开关"这一步 ✓（除非对方窗口是**更高完整性级别**的 ✗，
 * 那时 UIPI 会拦掉 ✓，而那是 [inject] 的返回值能看出来的 ✓）。
 */
internal class WindowsHostInput : HostInput {

    private interface User32 : Library {
        fun SendInput(cInputs: Int, pInputs: Array<Input>, cbSize: Int): Int
        fun GetSystemMetrics(nIndex: Int): Int
        /** 前台窗口 ✓（**注意**：从 SSH 会话里问会得到 0 ✓ —— 见 [foregroundInfo] 的注释 ✓）。 */
        fun GetForegroundWindow(): Pointer?
        fun GetWindowThreadProcessId(hWnd: Pointer?, lpdwProcessId: com.sun.jna.ptr.IntByReference?): Int
        /** 窗口标题（**必须用 W 版** ✓ —— A 版是 ANSI，中文会乱 ✓）。 */
        fun GetWindowTextW(hWnd: Pointer?, lpString: CharArray, nMaxCount: Int): Int
    }

    /** `MOUSEINPUT` ✓（x64：4+4+4+4+8 = 24 字节 ✓）。 */
    @Structure.FieldOrder("dx", "dy", "mouseData", "dwFlags", "time", "dwExtraInfo")
    open class MouseInput : Structure() {
        @JvmField var dx: Int = 0
        @JvmField var dy: Int = 0
        @JvmField var mouseData: Int = 0
        @JvmField var dwFlags: Int = 0
        @JvmField var time: Int = 0
        @JvmField var dwExtraInfo: Long = 0
    }

    /** `KEYBDINPUT` ✓（x64：2+2+4+4+8 = 24 字节，带 2 字节填充 ✓）。 */
    @Structure.FieldOrder("wVk", "wScan", "dwFlags", "time", "dwExtraInfo")
    open class KeybdInput : Structure() {
        @JvmField var wVk: Short = 0
        @JvmField var wScan: Short = 0
        @JvmField var dwFlags: Int = 0
        @JvmField var time: Int = 0
        @JvmField var dwExtraInfo: Long = 0
    }

    /** `INPUT` 的那个 union ✓（只要声明成 Union，JNA 会按最宽的成员算大小 ✓）。 */
    @Structure.FieldOrder("mi", "ki")
    open class InputUnion : Union() {
        @JvmField var mi: MouseInput? = null
        @JvmField var ki: KeybdInput? = null
    }

    /** `INPUT` ✓：`type` + union ✓。**x64 上必须是 40** ✓（见类注释 ✓）。 */
    @Structure.FieldOrder("type", "u")
    open class Input : Structure() {
        @JvmField var type: Int = 0
        @JvmField var u: InputUnion? = null
    }

    private val user32: User32? = runCatching {
        Native.load("user32", User32::class.java)
    }.getOrNull()

    private val loadError: String? = if (user32 == null) "载入 user32.dll 失败（不在 Windows 上跑？）" else null

    /** 结构尺寸 —— 单测钉的就是它 ✓（x64 40 / x86 28 ✓）。 */
    val inputSize: Int get() = Input().size()

    override val click: HostInput.Capability
        get() = loadError?.let { HostInput.Capability.no(it) }
            ?: HostInput.Capability.ok("Windows SendInput（鼠标 ✓）")

    override val text: HostInput.Capability
        get() = loadError?.let { HostInput.Capability.no(it) }
            ?: HostInput.Capability.ok("Windows SendInput + KEYEVENTF_UNICODE（任意 Unicode ✓，不经过键盘布局 ✓）")

    override val displaySize: Pair<Int, Int>?
        get() {
            val u = user32 ?: return null
            val w = runCatching { u.GetSystemMetrics(SM_CXSCREEN) }.getOrDefault(0)
            val h = runCatching { u.GetSystemMetrics(SM_CYSCREEN) }.getOrDefault(0)
            return if (w > 0 && h > 0) w to h else null
        }

    // ── 鼠标 ────────────────────────────────────────────────────────────────
    // 坐标：`MOUSEEVENTF_ABSOLUTE` 要的是**归一化到 0..65535** 的值 ✓
    //（不是像素 ✓ —— 这点和 macOS 的"逻辑点"又不一样 ✓，各家有各家的坑 ✓）。

    private fun absOf(n: Double, extent: Int): Int =
        (n.coerceIn(0.0, 1.0) * 65535.0).toInt().coerceIn(0, 65535)

    private fun mouse(flags: Int, nx: Double, ny: Double, data: Int = 0) {
        val lib = user32 ?: return
        val (w, h) = displaySize ?: return
        val arr = contiguous(1)
        arr[0].apply {
            type = INPUT_MOUSE
            this.u = InputUnion().apply {
                mi = MouseInput().apply {
                    dx = absOf(nx, w)
                    dy = absOf(ny, h)
                    mouseData = data
                    dwFlags = flags
                }
            }
        }
        inject(arr, "鼠标 0x${flags.toString(16)}")
    }

    override fun tap(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE, nx, ny)
        val (down, up) = when (button) {
            HostInput.Button.LEFT -> MOUSEEVENTF_LEFTDOWN to MOUSEEVENTF_LEFTUP
            HostInput.Button.RIGHT -> MOUSEEVENTF_RIGHTDOWN to MOUSEEVENTF_RIGHTUP
            HostInput.Button.MIDDLE -> MOUSEEVENTF_MIDDLEDOWN to MOUSEEVENTF_MIDDLEUP
            else -> MOUSEEVENTF_LEFTDOWN to MOUSEEVENTF_LEFTUP
        }
        mouse(down or MOUSEEVENTF_ABSOLUTE, nx, ny)
        mouse(up or MOUSEEVENTF_ABSOLUTE, nx, ny)
    }

    override fun mouseDown(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE, nx, ny)
        mouse(downFlag(button) or MOUSEEVENTF_ABSOLUTE, nx, ny)
    }

    override fun mouseMove(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE, nx, ny)
    }

    override fun mouseUp(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(upFlag(button) or MOUSEEVENTF_ABSOLUTE, nx, ny)
    }

    override fun scroll(nx: Double, ny: Double, dyNorm: Double) {
        val (_, h) = displaySize ?: return
        // 正数 = 向上 ✓（与 macOS 那份保持一致 ✓）：Windows 的 wheel 正 delta 也是"向上滚" ✓
        val delta = HostInput.scrollPixels(dyNorm, h) * WHEEL_DELTA_PER_PIXEL
        mouse(MOUSEEVENTF_WHEEL or MOUSEEVENTF_ABSOLUTE, nx, ny, delta)
    }

    private fun downFlag(button: HostInput.Button) = when (button) {
        HostInput.Button.LEFT -> MOUSEEVENTF_LEFTDOWN
        HostInput.Button.RIGHT -> MOUSEEVENTF_RIGHTDOWN
        HostInput.Button.MIDDLE -> MOUSEEVENTF_MIDDLEDOWN
        else -> MOUSEEVENTF_LEFTDOWN
    }

    private fun upFlag(button: HostInput.Button) = when (button) {
        HostInput.Button.LEFT -> MOUSEEVENTF_LEFTUP
        HostInput.Button.RIGHT -> MOUSEEVENTF_RIGHTUP
        HostInput.Button.MIDDLE -> MOUSEEVENTF_MIDDLEUP
        else -> MOUSEEVENTF_LEFTUP
    }

    // ── 键盘 ────────────────────────────────────────────────────────────────

    override fun key(name: String, mods: List<String>) {
        val vk = virtualKey(name) ?: return
        val modVks = mods.mapNotNull { virtualKey(it) }
        modVks.forEach { keyEvent(it, up = false) }
        keyEvent(vk, up = false)
        keyEvent(vk, up = true)
        modVks.reversed().forEach { keyEvent(it, up = true) }
    }

    private fun keyEvent(vk: Int, up: Boolean) {
        val arr = contiguous(1)
        arr[0].apply {
            type = INPUT_KEYBOARD
            this.u = InputUnion().apply {
                ki = KeybdInput().apply {
                    wVk = vk.toShort()
                    dwFlags = if (up) KEYEVENTF_KEYUP else 0
                }
            }
        }
        inject(arr, "键 vk=$vk${if (up) "（抬）" else ""}")
    }

    /**
     * **连续内存的结构体数组** ✓✓ —— 这是 JNA 的硬要求 ✗✓。
     *
     * 实测（2026-09-25，真机）：直接用 Kotlin 的 `arrayOf(Input(), Input(), …)` 传进去，
     * JNA 会抛
     * `IllegalArgumentException: Structure array elements must use contiguous memory
     *  (bad backing address at Structure array index 1)` ✓ ——
     * 因为 Kotlin 数组里的每个元素都是**各自 new 出来的** ✗，内存不连续 ✓。
     * 表现极具迷惑性 ✓：**单元素时不报错** ✓（点击/按键/滚轮都好好的 ✓），
     * 只有**一次多个**（比如打一串字 ✓）才炸 ✗ —— 而炸的后果被 `getOrDefault(-1)`
     * 吞成了一句"-1/12 条" ✓，看起来像"环境不给注入" ✗，其实是我们的 bug ✓。
     * 正解就是 JNA 自己的 [Structure.toArray] ✓：它**一次分配连续内存** ✓。
     */
    private fun contiguous(n: Int): Array<Input> =
        @Suppress("UNCHECKED_CAST")
        (Input().toArray(n) as Array<Input>).also { it.forEach { one -> one.write() } }

    /**
     * **任意 Unicode** ✓ —— 每个 UTF-16 码元一条事件 ✓（代理对拆两条 ✓，`wScan` 放码元本身 ✓，
     * `wVk` 必须是 0 ✓）。这就是 macOS 那边 `CGEventKeyboardSetUnicodeString` 的对等物 ✓。
     */
    override fun typeText(value: String) {
        val lib = user32 ?: return
        if (value.isEmpty()) return
        // ⚠️ 必须是**连续内存** ✓（见 [contiguous] 的注释 ✓）—— 一次分配 `2 × 字符数` 个 ✓
        val events = contiguous(value.length * 2)
        var i = 0
        for (ch in value) {
            fillUnicode(events[i++], ch.code, up = false)
            fillUnicode(events[i++], ch.code, up = true)
        }
        inject(events, "文字 ${value.length} 个字符")
    }

    private fun fillUnicode(target: Input, code: Int, up: Boolean) {
        target.type = INPUT_KEYBOARD
        target.u = InputUnion().apply {
            ki = KeybdInput().apply {
                wVk = 0
                wScan = code.toShort()
                dwFlags = KEYEVENTF_UNICODE or (if (up) KEYEVENTF_KEYUP else 0)
            }
        }
        target.write()
    }

    /**
     * 调一次 `SendInput` ✓ —— **返回值要查，但它证明不了"落地"** ✗✓（见类注释 ✓）。
     *
     * - 返回 **0**：明显失败 ✓（窗口完整性更高 UIPI ✗、没有交互式会话 ✗、被 `BlockInput` 挡住 ✗）→ 报出来 ✓
     * - 返回**条数**：只能说"**排队**成功" ✓ —— **之后仍可能被丢掉** ✗（实测：更高完整性的窗口在前台时 ✓，
     *   点击全被丢 ✓，而这里一切正常 ✓）
     *
     * 所以这里**绝不打印"成功"** ✗ —— 只打印**失败** ✓。要证明落地，只能让目标端自己报 ✓✓。
     */
    private fun inject(inputs: Array<Input>, what: String) {
        val lib = user32 ?: return
        inputs.forEach { it.write() }
        // ⚠️ **异常也要看见** ✓✓：原来这里是 `getOrDefault(-1)` ✗ —— 它把 JNA 抛出来的
        // 参数错误吞成了一句"-1/12 条" ✓，于是"为什么没插进去"反而更难查 ✓
        //（2026-09-25 实测：文字那条一次 12 个 INPUT 就抛了 ✓，而点击/按键/滚轮/拖拽都好好的 ✓）。
        var thrown: String? = null
        val sent = runCatching { lib.SendInput(inputs.size, inputs, inputs[0].size()) }
            .onFailure { thrown = "${it::class.simpleName}: ${it.message}" }
            .getOrDefault(-1)
        if (sent != inputs.size) {
            lastInjectionFailure = "SendInput 只插进去 $sent/${inputs.size} 条（$what）" +
                (thrown?.let { "；调用本身抛了：$it" } ?: "") +
                "—— 常见原因：目标窗口完整性级别更高（UIPI）、或没有交互式桌面会话" +
                (if (thrown != null) "；也可能是结构/参数不对（这是我们的 bug，不是环境问题）" else "")
        } else {
            lastInjectionFailure = null
        }
    }

    /** 见 [HostInput.lastInjectionFailure] ✓ —— 由执行端打印出来给用户看 ✓，不闷着 ✗。 */
    override var lastInjectionFailure: String? = null
        private set

    /**
     * **"这会儿前台是谁"** ✓✓（2026-09-25 加，见 [HostInput.foregroundInfo] 的注释 ✓）。
     *
     * 为什么这条对 Windows 特别重要 ✓：实测过 `SendInput` **返回值是满的** ✓ 而事件**一条没落地** ✗，
     * 候选原因是"UIPI / 完整性级别 / **会话规则**" ✓ —— 而"这个会话到底有没有可交互的前台桌面"
     * 以前**完全看不见** ✗（从 SSH 里问只会得到 `Idle(0)` ✓，窗口站按会话分 ✓）。
     * 现在执行端会在 `/screen attach` 那一行把它打出来 ✓ → 下次一眼就能分清**环境**还是**代码** ✓。
     */
    override fun foregroundInfo(): String = runCatching {
        val lib = user32 ?: return@runCatching "前台=**问不了**（user32 没加载 ✓）"
        val hwnd = lib.GetForegroundWindow()
        if (hwnd == null || com.sun.jna.Pointer.nativeValue(hwnd) == 0L) {
            // ⚠️ **这本身就是一条结论** ✓：没有前台窗口 → `SendInput` 没有可投递的目标 ✓
            //（锁屏 / 无交互桌面 / 会话被断开 ✓）—— 那就不该再去猜"是不是结构体写错了" ✗。
            return@runCatching "前台=**没有**（0）—— 这个会话没有可交互的前台窗口 ✗，" +
                "注入会被系统丢掉（锁屏 / 无桌面 / 会话断开都可能）"
        }
        val pidRef = com.sun.jna.ptr.IntByReference()
        lib.GetWindowThreadProcessId(hwnd, pidRef)
        val buf = CharArray(256)
        lib.GetWindowTextW(hwnd, buf, buf.size)
        val title = String(buf).substringBefore('\u0000').take(60)
        "前台=pid ${pidRef.value} 标题「$title」"
    }.getOrElse {
        // ⚠️⚠️ **问不到也要说出来** ✗✓（2026-09-25 修，被自己坑了一次 ✓）：
        // 第一版拿不到时返回**空串** ✓，而调用方写的是 `takeIf { isNotEmpty() }` ✗ →
        // **整行都不打** ✓ —— 真机上就出现了"这行诊断根本没出现" ✓✓，
        // 和它要诊断的那个毛病（**静默失败** ✗）一模一样 ✓。诊断工具自己静默，是最讽刺的一种 ✓。
        "前台=**问不到**（${it::class.simpleName}: ${it.message}）"
    }

    override val permissionSettings: String? = null

    companion object {
        /**
         * 键名 → **Windows 虚拟键码**（VK_*）✓。
         *
         * 与 macOS 那份 [MacHostInput] 认的名字**保持一套** ✓ —— 客户端不需要知道对面是什么系统 ✓
         *（协议里传的是"TAB"/"UP"这种名字 ✓，不是码 ✓）。
         * 认不出的名字返回 null ✓ → [key] 直接不发 ✓（多按一个不认识的键不该让整次操作失败 ✗）。
         */
        internal fun virtualKey(name: String): Int? {
            val n = name.trim().uppercase()
            return when (n) {
                "ESC", "ESCAPE" -> 0x1B
                "TAB" -> 0x09
                "ENTER", "RETURN" -> 0x0D
                "SPACE" -> 0x20
                "BACKSPACE", "BS" -> 0x08
                "DELETE", "DEL" -> 0x2E
                "UP" -> 0x26
                "DOWN" -> 0x28
                "LEFT" -> 0x25
                "RIGHT" -> 0x27
                "HOME" -> 0x24
                "END" -> 0x23
                "PAGEUP", "PGUP" -> 0x21
                "PAGEDOWN", "PGDN" -> 0x22
                "SHIFT" -> 0x10
                "CTRL", "CONTROL" -> 0x11
                "ALT", "OPTION", "OPT" -> 0x12
                "CMD", "COMMAND", "META", "SUPER" -> 0x5B  // 左 Win 键 ✓（Mac 那边是 command ✓，这边给个等价物 ✓）
                else -> when {
                    n.length == 1 && n[0] in 'A'..'Z' -> n[0].code            // 字母：VK 就是 ASCII 大写 ✓
                    n.length == 1 && n[0] in '0'..'9' -> n[0].code            // 数字：同上 ✓
                    n.startsWith("F") && n.drop(1).toIntOrNull() in 1..12 ->
                        n.drop(1).toInt() + 0x6F                              // F1 = 0x70 ✓
                    else -> null
                }
            }
        }

        private const val INPUT_MOUSE = 0
        private const val INPUT_KEYBOARD = 1

        private const val MOUSEEVENTF_MOVE = 0x0001
        private const val MOUSEEVENTF_LEFTDOWN = 0x0002
        private const val MOUSEEVENTF_LEFTUP = 0x0004
        private const val MOUSEEVENTF_RIGHTDOWN = 0x0008
        private const val MOUSEEVENTF_RIGHTUP = 0x0010
        private const val MOUSEEVENTF_MIDDLEDOWN = 0x0020
        private const val MOUSEEVENTF_MIDDLEUP = 0x0040
        private const val MOUSEEVENTF_WHEEL = 0x0800
        private const val MOUSEEVENTF_ABSOLUTE = 0x8000

        private const val KEYEVENTF_KEYUP = 0x0002
        private const val KEYEVENTF_UNICODE = 0x0004

        private const val SM_CXSCREEN = 0
        private const val SM_CYSCREEN = 1

        /** Windows 的滚轮一格 = 120 ✓；我们按"每像素多少"折算 ✓（见 [HostInput.scrollPixels] ✓）。 */
        private const val WHEEL_DELTA_PER_PIXEL = 120 / 100

        /** 这个类只能在 Windows 上真正工作 ✓ —— 单测里用得上 ✓。 */
        val onWindows: Boolean get() = Platform.isWindows()
    }
}
