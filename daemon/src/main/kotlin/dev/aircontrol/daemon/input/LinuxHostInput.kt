package dev.aircontrol.daemon.input

import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Robot
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/**
 * **Linux 端的输入注入** ✓✓（2026-09-26 加）。
 *
 * ## 为什么可以放心用 AWT ✗
 * macOS 那边**刻意不用 AWT** ✗（`Toolkit` 一初始化，这个 JVM 就在 macOS 上注册成前台 App ✓，
 * 一个跑在别人电脑上的后台Server服务端不该抢前台 ✓）。**Linux 上没这个副作用** ✓ ——
 * `Robot` 只是连 X11 ✓，所以这里用它最省事 ✓（零原生代码 ✓）。
 *
 * ## 走的是 X11 ✓
 * `Robot` 在 **X11** 下可用 ✓；**Wayland** 下（没走 XWayland 时）会拿不到屏幕/注入不了 ✗ ——
 * 那种情况会**如实报** ✗✓（见 [why] 那段 ✓），而不是静默失败 ✓。
 *
 * ## 打字只保证 ASCII ✓（中文暂不支持 ✗，如实写在能力位里 ✓）
 * `Robot` 只能按**键码** ✓，所以走的是"字符 → 键码"那条路 ✓（和 Windows 端同一种 ✓）。
 * 想打任意 Unicode 得**临时改键映射**（xdotool 那种做法 ✓），属于后续工作 ✓ ——
 * 现在**明确说清**只支持 ASCII ✓，比"看着能用、打不出中文"强 ✓。
 */
internal class LinuxHostInput : HostInput {

    /** 屏幕点数；拿不到（headless / Wayland / DISPLAY 没设）就是 null ✓。 */
    private val size: Pair<Int, Int>? = runCatching {
        if (GraphicsEnvironment.isHeadless()) return@runCatching null
        val d = Toolkit.getDefaultToolkit().screenSize
        if (d.width > 0 && d.height > 0) d.width to d.height else null
    }.getOrNull()

    private val robot: Robot? = runCatching {
        if (size == null) return@runCatching null
        Robot()
    }.getOrNull()

    /** 不可用时，**为什么**（一句能照做的话 ✓）。 */
    private val why: String = when {
        // ⚠️ **把判据本身也报出来** ✓✓（2026-09-26 加）：不然"没有图形界面"这句话
        // 用户没法核对 ✗（到底是没 DISPLAY ✓、还是 Xvfb 没起来 ✓、还是 JVM 被 headless 了 ✓）。
        // ⭐ **服务器上最常见的原因，直接查出来说清楚** ✓✓（2026-09-26 在 lefi 上实测过 ✓）：
        //   装了 **headless 版 JDK** ✗ → 缺 `libawt_xawt.so` ✓ → JVM **强制 headless** ✓
        //   （`DISPLAY` 明明设了 ✓、Xvfb 也在跑 ✓，可 `isHeadless()` 照样是 true ✓）。
        //   这是一句**用户能照着做**的话 ✓，比"没有图形界面"强太多 ✓。
        GraphicsEnvironment.isHeadless() -> buildString {
            append("这台机器没有图形界面（服务器）—— Linux 的注入需要 X11 桌面 ✓")
            append("（判据：isHeadless()=true ✓、DISPLAY=[")
            append(System.getenv("DISPLAY") ?: "空")
            append("] ✓）")
            if (!hasXawtLib()) {
                append("\n⚠️ **多半是装了 headless 版 JDK** ✗ —— 缺 `libawt_xawt.so` ✓。")
                append("装完整版就好：`dnf install java-17-openjdk` ✓ / `apt install openjdk-17-jre` ✓")
                append("（本机实测：装上完整 JDK 后**立刻可用** ✓）。")
            }
        }
        size == null -> "拿不到屏幕尺寸 ✓（DISPLAY 没设？或者跑在 Wayland 下 ✗）"
        robot == null -> "建不出 AWT Robot ✗（连不上 X11 ✓）"
        else -> ""
    }

    override val click: HostInput.Capability =
        if (robot != null) HostInput.Capability.ok("可以点击（X11 ✓）")
        else HostInput.Capability.no(why)

    override val text: HostInput.Capability =
        if (robot != null) HostInput.Capability.ok("可以输入文字 ✓（**只支持 ASCII** ✗ —— 中文暂不支持 ✓）")
        else HostInput.Capability.no(why)

    override val displaySize: Pair<Int, Int>? get() = size

    private fun px(nx: Double, ny: Double): Pair<Int, Int>? {
        val (w, h) = size ?: return null
        return (nx.coerceIn(0.0, 1.0) * w).toInt() to (ny.coerceIn(0.0, 1.0) * h).toInt()
    }

    private fun buttonMask(button: HostInput.Button): Int = when (button) {
        HostInput.Button.LEFT -> InputEvent.BUTTON1_DOWN_MASK
        HostInput.Button.RIGHT -> InputEvent.BUTTON3_DOWN_MASK
        HostInput.Button.MIDDLE -> InputEvent.BUTTON2_DOWN_MASK
    }

    override fun tap(nx: Double, ny: Double, button: HostInput.Button) {
        val r = robot ?: return
        val (x, y) = px(nx, ny) ?: return
        runCatching {
            r.mouseMove(x, y)
            val mask = buttonMask(button)
            r.mousePress(mask)
            r.mouseRelease(mask)
        }
    }

    override fun mouseMove(nx: Double, ny: Double, button: HostInput.Button) {
        val r = robot ?: return
        val (x, y) = px(nx, ny) ?: return
        runCatching { r.mouseMove(x, y) }
    }

    override fun mouseDown(nx: Double, ny: Double, button: HostInput.Button) {
        val r = robot ?: return
        val (x, y) = px(nx, ny) ?: return
        runCatching { r.mouseMove(x, y); r.mousePress(buttonMask(button)) }
    }

    override fun mouseUp(nx: Double, ny: Double, button: HostInput.Button) {
        val r = robot ?: return
        val (x, y) = px(nx, ny) ?: return
        runCatching { r.mouseMove(x, y); r.mouseRelease(buttonMask(button)) }
    }

    override fun scroll(nx: Double, ny: Double, dyNorm: Double) {
        val r = robot ?: return
        val (x, y) = px(nx, ny) ?: return
        val h = size?.second ?: return
        val notches = (HostInput.scrollPixels(dyNorm, h) / 40).let { if (it == 0) (if (dyNorm > 0) 1 else -1) else it }
        runCatching { r.mouseMove(x, y); r.mouseWheel(notches) }
    }

    override fun typeText(value: String) {
        val r = robot ?: return
        if (value.isEmpty()) return
        for (ch in value) {
            val stroke = keyStrokeFor(ch) ?: continue          // 认不出的字符**就不动** ✓（不猜 ✗）
            runCatching {
                stroke.second.forEach { r.keyPress(it) }
                r.keyPress(stroke.first)
                r.keyRelease(stroke.first)
                stroke.second.reversed().forEach { r.keyRelease(it) }
            }
        }
    }

    override fun key(name: String, mods: List<String>) {
        val r = robot ?: return
        val code = keyCode(name) ?: return
        val held = mods.mapNotNull { modifierCode(it) }
        runCatching {
            held.forEach { r.keyPress(it) }
            r.keyPress(code); r.keyRelease(code)
            held.reversed().forEach { r.keyRelease(it) }
        }
    }

    override fun knowsKey(name: String): Boolean = keyCode(name) != null

    /** 光标自检 ✓：挪 5 像素、读回来、再挪回去 ✓（和 macOS / Windows 同一套判据 ✓）。 */
    override fun cursorSelfTest(): String {
        val r = robot ?: return "光标自检：没有图形界面，跳不过去 ✗（$why）"
        val (w, h) = size ?: return "光标自检：拿不到屏幕尺寸 ✗"
        return runCatching {
            val before = MouseInfo.getPointerInfo()?.location ?: return@runCatching "光标自检：读不到光标 ✗"
            val delta = 5
            val tx = if (before.x + delta < w) before.x + delta else before.x - delta
            r.mouseMove(tx, before.y)
            Thread.sleep(40)
            val after = MouseInfo.getPointerInfo()?.location
            r.mouseMove(before.x, before.y)
            val moved = after != null &&
                kotlin.math.abs(after.x - tx) <= 3 && kotlin.math.abs(after.y - before.y) <= 3
            "[daemon] 注入自检：光标 (${before.x},${before.y}) → 期望 ($tx,${before.y}) → " +
                "实测 (${after?.x},${after?.y}) → ${if (moved) "真能注入 ✓" else "投不进去 ✗"}"
        }.getOrElse { "光标自检：抛了 ✗（${it::class.simpleName}）" }
    }

    /**
     * **"这会儿前台是谁"** ✓✓（2026-09-26 加 —— 补上 Linux 这一格 ✓）。
     *
     * 为什么必须有它 ✗：`text` / `key` 的落点**由系统前台决定** ✗，
     * 而用户以为"字会进我在 AirControl 里看到的那个终端" ✓。
     * 实测（两次对照 ＋ 一次受控实验，见 `docs/testing.md` §27）：
     * 前台是终端 ⇒ 命令真的执行了 ✓；前台是浏览器 ⇒ 同一段代码把那串命令**打进了浏览器** ✗。
     *
     * ⇒ 有了这行日志 ✓：以后任何"注入了却没反应 / 注进了别处"，
     *   第一眼看日志就知道**前台是谁** ✓ —— 与 macOS / Windows 那两格同一个目的 ✓。
     *
     * 实现：X11 下问 `_NET_ACTIVE_WINDOW` 拿到窗口 id ✓，再取它的标题 ✓。
     * 为什么用 `xprop` 子进程 ✗ —— 与 macOS 那份用 `osascript` 同一个思路 ✓：
     * **不引入新依赖** ✓（`xprop` 属于 `x11-utils`，桌面发行版基本都有 ✓）、**不写原生代码** ✓，
     * 而这件事**一个 attach 只问一次** ✓ ⇒ 一个子进程的代价可以接受 ✓。
     *
     * ⚠️ **Wayland 下拿不到** ✗（`xprop` 读的是 X11 的 root 属性 ✓）⇒ 返回空串 ✓（**不冒充** ✓，
     *    与 [why] 那段对本平台局限的处理方式一致 ✓）。
     *
     * @return 一行人能读的说明 ✓；拿不到就返回空串 ✓（调用方会跳过这一行 ✓）。
     */
    /** `foregroundInfo()` 的缓存（与 macOS 那份同一个理由：状态帧会被反复推 ✓）。 */
    private var fgCachedAt = 0L
    private var fgCached = ""

    override fun foregroundInfo(): String {
        // ⚠️ **必须缓存** ✗✓（2026-09-26）：状态帧四个推送点，其中一个跟着推流反复触发 ✓
        // ⇒ 不缓存就每帧起一个 `xprop` 子进程 ✗。5 秒 TTL 够用 ✓。
        val now = System.currentTimeMillis()
        if (now - fgCachedAt < 5000L && fgCachedAt != 0L) return fgCached
        fgCached = queryForeground()
        fgCachedAt = now
        return fgCached
    }

    private fun queryForeground(): String {
        if (size == null) return "" // headless / Wayland / DISPLAY 没设 ⇒ 没有"前台窗口"可言 ✓
        return runCatching {
            val rootLine = xprop("-root", "_NET_ACTIVE_WINDOW")
            // 形如：`_NET_ACTIVE_WINDOW(WINDOW): window id # 0x3400007`
            val id = Regex("0x[0-9a-fA-F]+").find(rootLine)?.value ?: return@runCatching ""
            val nameLine = xprop("-id", id, "_NET_WM_NAME", "WM_NAME")
            // 形如：`_NET_WM_NAME(UTF8_STRING) = "Firefox"` 或 `WM_NAME(STRING) = "Firefox"`
            val title = Regex("\"([^\"]*)\"").find(nameLine)?.groupValues?.get(1)
            // ⚠️ 这一族字符串是【给用户看的】✗✓（`Main.kt:2198` 塞进状态帧 ⇒ App 原样显示 ✓）
            //   ⇒ **不许带 `**` 和 `✓`／`✗`** ✓ —— 理由见 `MacHostInput.queryForeground` 那段 ✓。
            if (title.isNullOrBlank()) {
                // 有窗口但读不到标题：也别说空话 —— 至少把 id 报出来。
                "前台窗口：窗口 $id（标题读不到）—— 键盘会注进这里"
            } else {
                "前台窗口：$title —— 键盘会注进这里，" +
                    "不是你在 AirControl 里看到的那个终端"
            }
        }.getOrElse { "" } // 拿不到就别冒充 ✓（调用方会跳过这一行 ✓）
    }

    /** 跑一次 `xprop`，拿它的输出 ✓（超时 2 秒 ✓，拿不到就空串 ✓）。 */
    private fun xprop(vararg args: String): String = runCatching {
        val p = ProcessBuilder(listOf("xprop") + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        out
    }.getOrDefault("")


    /** **这个 JVM 有没有 X11 版的 AWT 库** ✓（headless 版 JDK 就是缺它 ✓）。 */
    private fun hasXawtLib(): Boolean = runCatching {
        val home = System.getProperty("java.home") ?: return@runCatching true
        val candidates = listOf("lib/libawt_xawt.so", "lib/amd64/libawt_xawt.so", "jre/lib/amd64/libawt_xawt.so")
        candidates.any { java.io.File(home, it).isFile }
    }.getOrDefault(true)   // 查不出来就**不吓人** ✓（别把"不确定"说成"缺库" ✗）



    override fun close() {}

    private companion object {
        /** 字符 → (主键码, 需要按住的修饰键) ✓。**认不出就返回 null** ✓ —— 猜比不动更坏 ✗。 */
        fun keyStrokeFor(ch: Char): Pair<Int, List<Int>>? {
            val shift = listOf(KeyEvent.VK_SHIFT)
            return when {
                ch in 'a'..'z' -> KeyEvent.VK_A + (ch - 'a') to emptyList()
                ch in 'A'..'Z' -> KeyEvent.VK_A + (ch - 'A') to shift
                ch in '0'..'9' -> KeyEvent.VK_0 + (ch - '0') to emptyList()
                else -> when (ch) {
                    ' ' -> KeyEvent.VK_SPACE to emptyList()
                    '\n' -> KeyEvent.VK_ENTER to emptyList()
                    '\t' -> KeyEvent.VK_TAB to emptyList()
                    '-' -> KeyEvent.VK_MINUS to emptyList()
                    '_' -> KeyEvent.VK_MINUS to shift
                    '=' -> KeyEvent.VK_EQUALS to emptyList()
                    '+' -> KeyEvent.VK_EQUALS to shift
                    '[' -> KeyEvent.VK_OPEN_BRACKET to emptyList()
                    ']' -> KeyEvent.VK_CLOSE_BRACKET to emptyList()
                    '\\' -> KeyEvent.VK_BACK_SLASH to emptyList()
                    ';' -> KeyEvent.VK_SEMICOLON to emptyList()
                    ':' -> KeyEvent.VK_SEMICOLON to shift
                    '\'' -> KeyEvent.VK_QUOTE to emptyList()
                    ',' -> KeyEvent.VK_COMMA to emptyList()
                    '.' -> KeyEvent.VK_PERIOD to emptyList()
                    '/' -> KeyEvent.VK_SLASH to emptyList()
                    '?' -> KeyEvent.VK_SLASH to shift
                    '!' -> KeyEvent.VK_1 to shift
                    '@' -> KeyEvent.VK_2 to shift
                    '#' -> KeyEvent.VK_3 to shift()
                    '$' -> KeyEvent.VK_4 to shift()
                    '%' -> KeyEvent.VK_5 to shift()
                    '^' -> KeyEvent.VK_6 to shift()
                    '&' -> KeyEvent.VK_7 to shift()
                    '*' -> KeyEvent.VK_8 to shift()
                    '(' -> KeyEvent.VK_9 to shift()
                    ')' -> KeyEvent.VK_0 to shift()
                    else -> null
                }
            }
        }
        fun shift() = listOf(KeyEvent.VK_SHIFT)

        fun keyCode(name: String): Int? = when (name.lowercase()) {
            "enter", "return" -> KeyEvent.VK_ENTER
            "tab" -> KeyEvent.VK_TAB
            "escape", "esc" -> KeyEvent.VK_ESCAPE
            "space" -> KeyEvent.VK_SPACE
            "backspace" -> KeyEvent.VK_BACK_SPACE
            "delete" -> KeyEvent.VK_DELETE
            "up" -> KeyEvent.VK_UP
            "down" -> KeyEvent.VK_DOWN
            "left" -> KeyEvent.VK_LEFT
            "right" -> KeyEvent.VK_RIGHT
            "home" -> KeyEvent.VK_HOME
            "end" -> KeyEvent.VK_END
            "pageup" -> KeyEvent.VK_PAGE_UP
            "pagedown" -> KeyEvent.VK_PAGE_DOWN
            else -> if (name.length == 1) keyStrokeFor(name[0])?.first else null
        }

        fun modifierCode(name: String): Int? = when (name.lowercase()) {
            "ctrl", "control" -> KeyEvent.VK_CONTROL
            "shift" -> KeyEvent.VK_SHIFT
            "alt", "option" -> KeyEvent.VK_ALT
            "meta", "cmd", "super" -> KeyEvent.VK_META
            else -> null
        }
    }
}
