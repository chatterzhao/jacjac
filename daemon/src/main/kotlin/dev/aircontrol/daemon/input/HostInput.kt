package dev.aircontrol.daemon.input

/**
 * 往**宿主桌面**注入输入（点击 / 打字）。
 *
 * ## 为什么是「归一化坐标」而不是像素
 *
 * Client客户端看到的画面经过**两次缩放**：daemon 采集时按 `maxWidth` 缩过一次，
 * Client客户端显示时又缩过一次。所以传绝对像素**必然错位**，而且是那种"大概偏一点、
 * 越往边角越偏"的错 —— 最难查。
 *
 * 让Client客户端传 **0..1 的归一化坐标**（相对它看到的那一帧），由各平台自己换算到
 * **本平台的坐标空间**：缩放差异自然消掉，连 `Capturer` 都不用改。
 *
 * ## 能力必须可上报，不能"点了没反应"
 *
 * 注入输入是要**权限**的（macOS 的辅助功能）。没授权时如果只是静默失败，
 * 用户只会觉得"这个功能是坏的"。所以每一项能力都带 [Capability.reason]，
 * 上层据此**隐藏或置灰**对应操作，并把原因显示出来。
 * 这与 `integration-strategy.md` §4「能力必须在界面上可见」是同一条规矩。
 */
interface HostInput : AutoCloseable {

    /** 能不能点。 */
    val click: Capability

    /** 能不能打字（任意 Unicode，含中文）。 */
    val text: Capability

    /**
     * **上一次注入到底成没成** ✓✓（`null` = 正常 ✓）。
     *
     * 为什么要它在接口上 ✓：`SendInput` / `CGEventPost` 这类 API **失败时不抛异常** ✗ ——
     * `SendInput` 返回 0（一条都没插进去）✓、macOS 缺辅助功能权限时**什么都不发生** ✓，
     * 两种都表现为"点了没反应" ✓ —— 本项目最难查的一类问题 ✓。
     * 所以实现里查出来的原因，**必须有一条路能到用户眼前** ✓；只存在实现里等于没查 ✗
     *（2026-09-24 自审时发现：Windows 那份写了失败原因却**没有任何人读** ✗✓）。
     */
    val lastInjectionFailure: String? get() = null

    /**
     * **"这会儿前台是谁"** —— 只用来**诊断** ✓✓（2026-09-25 加，Windows 那次真机验证逼出来的 ✓）。
     *
     * ## 为什么需要它
     *
     * Windows 上实测到一个很难查的现象 ✓：`SendInput` **返回值是满的** ✓（"排队成功" ✓），
     * 而事件**一条都没落地** ✗ —— 类注释里写的候选是"**UIPI / 完整性级别 / 会话规则**" ✓。
     * 但光有候选没法判 ✓：**连"这台机器有没有可交互的前台桌面"都不知道** ✗。
     *
     * ⚠️ 一个观测上的坑 ✓：**从 SSH 会话里问是问不出来的** ✗✓ ——
     * 实测 `GetForegroundWindow()` 在 SSH 里返回 `Idle(0)` ✓（窗口站按会话分 ✓）。
     * 所以这个问题**只能在Server服务端进程里问** ✓，然后把答案写进日志 ✓。
     *
     * 有了它 ✓：以后任何"注入了却没反应"，第一眼看日志就知道是
     * **环境**（前台是 0 / 是个锁屏 ✓）还是**我们的代码** ✓ —— 这正是本项目最花时间的那类分叉 ✓。
     *
     * @return 一行人能读的说明 ✓；不支持的平台返回空串 ✓（不冒充 ✓）。
     */
    open fun foregroundInfo(): String = ""

    /**
     * **注入自检**：读一次光标 → 发一次"移动" → 再读一次 ✓✓（2026-09-26 加）。
     *
     * 为什么这条比"返回值"值钱 ✗✓：`SendInput` 返回"排队了几条" ✓，
     * **不证明落地** ✗（真机实测：返回值是满的 ✓，光标一动没动 ✗）。
     * 而"发之前光标在哪、发之后在哪"是**系统自己给的事实** ✓ —— 骗不了人 ✓。
     *
     * 支持的平台返回一句话 ✓；不支持的返回空串 ✓ → 那行就不打 ✓（不冒充 ✓）。
     */
    open fun cursorSelfTest(): String = ""

    /**
     * **请系统弹"屏幕录制"授权框** ✓✓（2026-09-25 加）。
     *
     * 非 macOS 上没有任何东西可申请 ✓ → 返回 false ✓（调用方会退回到"打开设置页"那条老路 ✓）。
     */
    fun requestScreenCaptureAccess(): Boolean = false

    /**
     * **请系统弹"辅助功能"授权框** ✓✓（2026-09-25 加，和 [requestScreenCaptureAccess] 对称 ✓）。
     *
     * 非 macOS 上返回 false ✓（调用方会退回到"打开设置页"那条老路 ✓）。
     */
    fun promptAccessibility(): Boolean = false

    /**
     * 在归一化位置 (nx, ny) 点一下。两者都在 0..1。
     *
     * 越界的值由实现自己夹住 —— **不抛异常**：Client客户端算法有点小偏差不该让
     * 整条连接出错。
     */
    fun tap(nx: Double, ny: Double, button: Button = Button.LEFT)

    /** 打一段文字。**任意 Unicode**，不依赖宿主的键盘布局。 */
    fun typeText(value: String)

    /**
     * 拖拽的三段：按下 → 按住移动 → 松开（坐标都归一化）。
     *
     * 为什么不给一个 `drag(from, to)` 的"一步到位"接口：真拖拽**中间必须持续报位置** ——
     * 很多控件（窗口标题栏、滑杆、画布）是靠**移动事件**判断"用户在拖"，
     * 只发一个起点和一个终点，它们收到的只是"点了一下然后松手" ✗。
     *
     * 默认实现什么都不做（不支持的平台继承它），与 [scroll] 同一条理由：
     * 能力位已经说清了能不能注入，这里再抛异常只会把尽力而为的通道变成会断的通道。
     */
    fun mouseDown(nx: Double, ny: Double, button: Button = Button.LEFT) {}

    /** 按住移动。[button] 要与 [mouseDown] 时一致（否则 macOS 那边就不是同一个拖拽）。 */
    fun mouseMove(nx: Double, ny: Double, button: Button = Button.LEFT) {}

    /** 松开。 */
    fun mouseUp(nx: Double, ny: Double, button: Button = Button.LEFT) {}

    /**
     * 按一个**具名按键**（`escape` / `return` / `tab` / `up` / `left` …）到宿主的当前焦点。
     *
     * 为什么要有它：`text` 那条路只能"打出一串字符" —— **方向键、ESC、回车这些
     * 在多数应用里不是字符，是命令**（菜单、列表选择、对话框按钮）✗。
     * 用 `CGEventKeyboardSetUnicodeString` 塞 `\u001b` 之类的做法不可靠：
     * 能不能生效取决于那个应用怎么读键盘。
     *
     * ⚠️ **认不出的名字一律什么都不做**（各平台实现自己判）—— 名字拼错了就"没反应"，
     * 绝不能退化成"随便按一个键"：macOS 的虚拟键码 `0` 是 `a`，
     * 往别人的对话框里凭空打一个 `a` 比不生效坏得多 ✗。
     */
    /**
     * [mods] 是**同时按住的修饰键**（`shift` / `ctrl` / `alt` / `cmd`，大小写不敏感）。
     *
     * 为什么要带修饰键：`Shift+Tab`、`Ctrl+C`、`Cmd+W` 这些**根本不是一个键** ——
     * 不带修饰键发出去，对面收到的是完全不同的操作 ✗
     *（`Shift+Tab` 与 `Tab` 在 TUI 里常常是**相反方向** ✗）。
     */
    fun key(name: String, mods: List<String> = emptyList()) {}

    /**
     * 这个实现**认得**这个名字吗 ✓？
     *
     * 认不得时 [key] 会**什么都不做** ✓ —— 所以日志必须如实说"认不出" ✓，
     * 否则它就成了一句**会撒谎的日志** ✗，比没有日志更糟 ✓
     *（2026-09-25 实测踩过 ✓：Ctrl+A **真的按下去了** ✓，日志却写"认不出这个名字，什么都没做" ✗）。
     *
     * ⚠️ ⚠️ **故意"问实现"，不抄名单** ✗✓：
     * 名单抄一份就会漂一份 ✓ —— 本项目已经为此被咬过一次 ✓（当时漏了字母和数字 ✓），
     * 现在由 [ScreenKeyNameTest] 直接钉**实现** ✓；这里再抄就是把同一份知识放三处 ✗。
     *
     * 默认 `true` ✓ = "不声明就是都认" ✓（只有真做了键码表的实现才需要覆盖它 ✓）。
     */
    fun knowsKey(name: String): Boolean = true

    /**
     * 在归一化位置 (nx, ny) **滚动**。[dyNorm] 是"**要看后面的内容**"方向的量，
     * 以**帧高的比例**表示（0.5 = 往下翻半屏）。
     *
     * 为什么是比例而不是像素：与 [tap] 同一条理由 —— 画面被缩过两次，
     * Client客户端只知道"我看到的这一屏的百分之几"，Server服务端才知道那在本机是多少像素。
     *
     * 默认实现是**什么都不做**（不支持的平台继承它）：能力位（[click]）已经
     * 说清了能不能注入，这里再抛异常只会把一条尽力而为的通道变成会断的通道。
     */
    fun scroll(nx: Double, ny: Double, dyNorm: Double) {}

    /** 宿主屏幕的尺寸（注入坐标空间里的，给日志用）。 */
    val displaySize: Pair<Int, Int>?

    /**
     * 缺权限时**一键打开就能解决**的那个设置页；没有这种页面就是 `null`。
     *
     * 为什么要上报它：缺「辅助功能」的用户得自己去 系统设置 → 隐私与安全性 →
     * 辅助功能 里找那个开关，很容易找不到就放弃 ✗。既然Server服务端**已经知道**缺什么，
     * 就该把用户直接送到那一页。
     *
     * 但**只在这一页真能解决问题时才给** —— 别的失败原因（这台机器没有图形界面、
     * 这个平台还没做注入）给它一个「去开权限」按钮，等于让用户白跑一趟 ✗。
     * 这条判据由Client客户端拿去决定按钮显不显示（`integration-strategy.md` §4）。
     */
    val permissionSettings: String? get() = null

    override fun close() {}

    enum class Button { LEFT, RIGHT, MIDDLE }

    /** 一项能力：能不能做，以及不能做的原因（给人看）。 */
    data class Capability(val available: Boolean, val reason: String) {
        companion object {
            fun ok(what: String) = Capability(true, what)
            fun no(why: String) = Capability(false, why)
        }
    }

    companion object {
        /** 一次滚动最多允许滚多少像素（约两屏）—— 见 [scrollPixels] 的注释。 */
        const val MAX_SCROLL_PIXELS = 2000

        /**
         * 修饰键名 → macOS 的 `CGEventFlags` 位（`NSEvent.ModifierFlags`）。
         *
         * 数值取自 Apple 头文件（不是猜的）：`shift = 1<<17`、`control = 1<<18`、
         * `option = 1<<19`、`command = 1<<20`。
         *
         * **纯函数**，所以能单测 ✓。认不出的名字**忽略**（不报错 ——
         * 多一个不认识的修饰键不该让整次按键失败 ✗）。
         */
        fun modifierMask(mods: List<String>): Long {
            var mask = 0L
            for (m in mods) {
                mask = mask or when (m.trim().lowercase()) {
                    "shift" -> 1L shl 17
                    "ctrl", "control" -> 1L shl 18
                    "alt", "option", "opt" -> 1L shl 19
                    "cmd", "command", "meta", "super" -> 1L shl 20
                    else -> 0L
                }
            }
            return mask
        }

        /**
         * Client客户端给的"帧内比例" → 本机要滚多少像素。**纯函数，单独测**。
         *
         * - `dyNorm = 0.5` 且屏高 956 → 478 像素（半屏）；
         * - **夹在 ±[MAX_SCROLL_PIXELS]**：Client客户端手滑或对面算法出错时，
         *   一次滚几千像素会把用户的窗口"跳"到不知哪里去 —— 那是**看不见的破坏**；
         * - `NaN` 也当 0（坏数据不该变成"滚到天边"）。
         */
        fun scrollPixels(dyNorm: Double, height: Int): Int {
            if (dyNorm.isNaN() || height <= 0) return 0
            val pixels = dyNorm * height
            if (pixels.isNaN()) return 0
            return pixels.coerceIn(
                -MAX_SCROLL_PIXELS.toDouble(),
                MAX_SCROLL_PIXELS.toDouble(),
            ).toInt()
        }

        /**
         * **"光标真的挪过去了吗"** —— 纯函数，单独测 ✓（2026-09-25 加）。
         *
         * ## 为什么要把它单独拎出来
         *
         * 注入自检的第一版在这儿栽过 ✗：位移只有 **1 像素**、判定却写成
         * "**和目标的距离 < 2**" ✓ → `|473-474| = 1 < 2` ✓ → **明明没动，却判成"真能注入"** ✗✓
         *（假阳性 ✓，害得"能力位会说谎"这个毛病又多活了一轮 ✓）。
         *
         * ## 判据（写清楚，免得再写反）
         *
         * **看"离起点走了多远"，不看"离目标多近"** ✓：
         * 只要**任一轴**离起点走了至少 `delta - 1` ✓ 就算真的挪动了 ✓；
         * 反过来，"离目标很近"这件事，在 `delta` 很小时**根本区分不出"没动"** ✗✓。
         *
         * @param delta 我们**期望**它挪多少（自检里是 5 像素 ✓）
         */
        fun injectionMoved(
            beforeX: Double,
            beforeY: Double,
            afterX: Double,
            afterY: Double,
            delta: Double,
        ): Boolean {
            // ⚠️ **`delta` 太小就一律判"没动"** ✗✓（2026-09-25 修，是被自己的单测抓出来的 ✓）：
            // 原来只写了 `>= delta - 1` ✓ → `delta = 1` 时阈值成了 **0** ✓ →
            // **一步都没走也满足** ✗✓（假阳性原封不动地又活了一遍 ✓）。
            // 位移不到 2 像素的探针**本来就证明不了任何事** ✓ —— 与其给个不可靠的结论，
            // 不如老实说"这次没验出来" ✓（自检里用的就是 5 像素 ✓）。
            if (delta < 2.0) return false
            val dx = kotlin.math.abs(afterX - beforeX)
            val dy = kotlin.math.abs(afterY - beforeY)
            return maxOf(dx, dy) >= delta - 1.0
        }

        /**
         * 按平台挑一个实现。
         *
         * **不支持的平台返回 [UnsupportedHostInput]**，而不是 null ——
         * 那样上层还要判空；而"不支持"本身也是一种要说清楚的能力状态。
         *
         * ⚠️ 目前只做了 macOS。Windows 的 `SendInput` 要定义带联合体的
         * `INPUT` 结构，**64 位下的对齐**必须真机验过才敢放出来 ——
         * 布局错了会往系统里灌乱七八糟的输入，比"没有这功能"坏得多。
         * 所以宁可先诚实地说"还没有"。
         */
        fun create(): HostInput {
            val os = System.getProperty("os.name").orEmpty()
            return when {
                os.startsWith("Mac", ignoreCase = true) -> MacHostInput()
                // Windows：JNA 直调 `user32!SendInput` ✓（2026-09-24 做的 ✓）
                // —— 之前这里是一句"还没做，INPUT 结构在 64 位下要真机验对齐" ✓，
                // 而那个"真机"现在有了 ✓：结构尺寸有**确定性单测**钉住 ✓（见 WindowsHostInputTest ✓），
                // 注入是否真的生效由 `SendInput` 的**返回值**兜底 ✓（返回 0 = 没插进去 ✓ → 明确报 ✓）。
                os.startsWith("Windows", ignoreCase = true) -> WindowsHostInput()
                // Linux ✓（2026-09-26 加）：走 `java.awt.Robot`（X11 ✓）。
                // Linux 上没有 macOS 那种"AWT 会抢前台"的副作用 ✓，所以用它最省事 ✓。
                // 没有图形界面（服务器 / Wayland / 没 DISPLAY）时，它会**如实报**为什么 ✗✓。
                os.startsWith("Linux", ignoreCase = true) -> LinuxHostInput()
                else -> UnsupportedHostInput(
                    "当前平台（$os）还没做输入注入。",
                )
            }
        }
    }
}

/** 这个平台还没实现注入 —— 但**把原因说清楚**，而不是静默不可用。 */
class UnsupportedHostInput(private val why: String) : HostInput {
    override val click = HostInput.Capability.no(why)
    override val text = HostInput.Capability.no(why)
    override fun tap(nx: Double, ny: Double, button: HostInput.Button) = Unit
    override fun typeText(value: String) = Unit
    override val displaySize: Pair<Int, Int>? = null
}
