package dev.aircontrol.daemon.input

import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * macOS 的输入注入：**JNA 直调 CoreGraphics**。
 *
 * ## 为什么不用 Robot
 *
 * `java.awt.Robot` 确实也能点、也能打字，但：
 * ① 它要求 AWT 初始化完成（无桌面/服务器上直接废）；
 * ② 它打中文要靠键盘映射，不可靠。
 * 而我们要的是**任意 Unicode**，`CGEventKeyboardSetUnicodeString` 就是为这个存在的 ——
 * 它把一串 UTF-16 直接塞进事件里，**完全不经过键盘布局**。
 *
 * ## ⚠️ 需要「辅助功能」权限 —— 和屏幕录制**不是同一个**
 *
 * 这是本项目里第二个 TCC 授权，很容易被误当成"上次已经给过了"。
 * 没授权时 `CGEventPost` **不会报错，只是什么也不发生** ——
 * 于是用户看到的是"点了没反应"，最难查。所以这里先问 [AXIsProcessTrusted]，
 * 不通过就把能力标成不可用并**说明去哪开**。
 *
 * ## 坐标：用「点」而不是像素
 *
 * CGEvent 的坐标是**逻辑点**（Retina 上是像素的一半）。Client客户端传的是相对画面的
 * 归一化坐标，所以只要乘上屏幕的**点数**就对了 —— 与采集是 1x 还是 2x 无关。
 */
internal class MacHostInput : HostInput {

    internal interface CoreGraphicsLib : Library {
        fun CGEventCreate(source: Pointer?): Pointer?
        /**
         * ⚠️⚠️ **必须用 `CGPoint` 结构体，而且调用前一定要 `write()`** ✓✓
         *（2026-09-26 定案 —— 两轮实测合起来才看清 ✓）：
         *
         * · 拆成两个 `Double` 传（以为"两个 double 反正走寄存器、ABI 等价"✗）→
         *   实测 `CGEventCreateMouseEvent` **直接返回 null** ✗✓（事件根本没造出来 ✓）。
         * · 用结构体但不 `write()` → 实测事件**是造出来了** ✓ 但**坐标是错的** ✗
         *  （本项目早先就记过："点 (500,400) 落到了 **(500,0)**" ✗ —— **y 丢了** ✓✓）。
         *
         * 两条合起来就是答案 ✓：**JNA 默认不会把 `Structure` 的字段写进本地内存**
         *（`autoWrite` 默认关 ✗✓）—— 系统读到的是**未初始化内存** ✓，
         * 于是 y 是 0 ✗、或者干脆造不出事件 ✗。
         * → 所以：**签名照 C 的写 ✓，但每次调用前显式 `write()`** ✓✓（见 [mouseEvent] ✓）。
         */
        fun CGEventCreateMouseEvent(
            source: Pointer?,
            mouseType: Int,
            mouseCursorPosition: CGPoint.ByValue,
            mouseButton: Int,
        ): Pointer?        /** ⚠️ 这个符号**不一定存在** ✓ —— 调用处必须 runCatching 兜住 ✓（缺符号会抛 ✗）。 */
        fun CGEventSetType(event: Pointer?, type: Int)

        fun CGEventPost(tap: Int, event: Pointer?)

        /**
         * **直接把光标挪过去** ✓✓ —— 用它：`CGWarpMouseCursorPosition` ✓。
         * 返回 0 表示成功 ✓。它是**另一条路径** ✓：**不经过事件队列** ✓ →
         * 自检里拿它当对照 ✓，就能分清"是事件发不出去"✗ 还是"光标根本不让动"✗ ✓。
         */
        fun CGWarpMouseCursorPosition(x: Double, y: Double): Int
        fun CGEventCreateKeyboardEvent(source: Pointer?, virtualKey: Short, keyDown: Boolean): Pointer?

        /**
         * 造一个事件源。**传 null 也能发事件**，但某些键（方向键）的解释会不一样 ✗ ——
         * 实测记录见 [key]。
         *
         * `kCGEventSourceStateHIDSystemState` = 1。
         */
        fun CGEventSourceCreate(stateID: Int): Pointer?
        fun CGEventKeyboardSetUnicodeString(event: Pointer?, stringLength: Long, unicodeString: CharArray)

        /**
         * 滚轮事件。**用 `…Event2` 这个名字**：原始那个是 **C 可变参数**函数
         * （`…, int32_t wheel1, ...`），JNA 绑可变参数很别扭；`Event2` 是 Apple
         * 提供的**定参**版本（正好接受 3 个轴），绑起来干净。
         */
        fun CGEventCreateScrollWheelEvent2(
            source: Pointer?,
            units: Int,
            wheelCount: Int,
            wheel1: Int,
            wheel2: Int,
            wheel3: Int,
        ): Pointer?

        /** 把事件挪到指定位置 —— 滚动事件**打在哪个窗口上由光标位置决定**。 */
        // 同上 ✓：用结构体、但调用前要 write() ✓（见 [mouseEvent] ✓）
        fun CGEventSetLocation(event: Pointer?, location: CGPoint.ByValue)

        /**
         * **读当前光标位置** ✓✓（2026-09-25 加，为了做"注入自检" ✓）。
         *
         * 为什么需要它 ✓：`AXIsProcessTrusted()` 说"已授权"**不等于事件真能投进去** ✗✓ ——
         * `CGEventPost` 在没授权时**不报错、只是什么也不发生** ✓（本文件第 24 行的原话 ✓）。
         * 结果是：界面显示"屏幕控制：已授权" ✓，用户点了却毫无反应 ✗（"看起来成功了" ✓）。
         * 自检的办法就是**真的投一个无害事件、再读回来看有没有生效** ✓✓。
         *
         * ⚠️ 返回的是**按值**的 `CGPoint` ✓ —— 和 [CGDisplayBounds] 一样，
         * `CGPoint` 必须带 `Structure.ByValue` ✓（少了的后果见本文件的注释 ✓）。
         */
        fun CGEventGetLocation(event: Pointer?): CGPoint.ByValue

        /**
         * 给事件设修饰位（`CGEventFlags` 是 `uint64_t`，JNA 里用 `Long`）。
         *
         * ⚠️ 与方向键那次的区别：**这次有位级之外的行为证据** ——
         * 带上 shift 之后，Client客户端收到的字节从 `b'\t'`（TAB）变成 `b'\x1b' b'[' b'Z'`
         * （Shift+Tab 的转义序列 ✓），说明这一位**真的被对面看见了** ✓。
         */
        fun CGEventSetFlags(event: Pointer?, flags: Long)

        /** 主显示器 ID；配合 [CGDisplayBounds] 拿屏幕尺寸（**不经过 AWT**，见 [screen] 的注释）。 */
        fun CGMainDisplayID(): Int

        /** 显示器的边界（点）。返回结构体**按值**，所以 [CGRect] 也必须是 `ByValue`。 */
        fun CGDisplayBounds(display: Int): CGRect

        fun CFRelease(cf: Pointer?)

        /**
         * **请系统弹"屏幕录制"授权框** ✓✓（2026-09-25 加 —— 这是"开关亮了却匹配不上"的正解 ✓）。
         *
         * 原来我们只会**打开设置页** ✗（`CGPreflightScreenCaptureAccess()` 只**查** ✓）——
         * 而 app 是**临时签名（adhoc）** ✓ → **每重新构建一次 cdhash 就变** ✗ →
         * TCC 里那条旧记录**匹配不上新二进制** ✗ → 用户看到"开关明明亮着" ✓，
         * 系统却回 `Failed to match existing code requirement` ✗✓（真机日志原话 ✓）。
         *
         * 这个 API 让**系统自己**弹一次框 ✓ —— 用户点「允许」之后，记下来的就是
         * **当前这个二进制** ✓✓ → 从此匹配得上 ✓。
         */
        fun CGRequestScreenCaptureAccess(): Boolean
    }

    private interface ApplicationServicesLib : Library {
        /** 有没有「辅助功能」授权。 */
        fun AXIsProcessTrusted(): Boolean

        /**
         * **带"要不要弹框问一次"的版本** ✓✓（2026-09-25 加）。
         *
         * 和屏幕录制**同一个病** ✗：app 是临时签名 ✓ → TCC 里那条旧记录**匹配不上新二进制** ✗ →
         * 日志里是 `Failed to match existing code requirement … kTCCServiceAccessibility` ✓，
         * 而用户在系统设置里看到的却是"**开关亮着**" ✗✓（他不会知道"那条记录是旧版本的" ✓）。
         * 传 `{kAXTrustedCheckOptionPrompt: true}` 过去 ✓ → **系统自己弹框** ✓ → 用户点允许之后，
         * 记下来的就是**当前这个二进制** ✓✓。
         */
        fun AXIsProcessTrustedWithOptions(options: Pointer?): Boolean

    }

    /**
     * 只用它搭一个 `{kAXTrustedCheckOptionPrompt: true}` 的字典 ✓（别的不碰 ✓）。
     *
     * `keys` / `values` 都是**指针数组** ✓ —— JNA 传数组时必须是**连续内存** ✓（这个坑踩过 ✓）。
     * `keyCallBacks` / `valueCallBacks` 传 null = 用 CFString 的默认回调 ✓，正是我们要的 ✓。
     */
    private interface CoreFoundationLib : Library {
        fun CFDictionaryCreate(
            allocator: Pointer?,
            keys: Pointer?,
            values: Pointer?,
            numValues: Long,
            keyCallBacks: Pointer?,
            valueCallBacks: Pointer?,
        ): Pointer?

        fun CFRelease(cf: Pointer?)
    }

    /**
     * CGPoint 按值传参 —— 字段顺序与类型必须与 C 一致。
     *
     * ⚠️ **`Structure.ByValue` 这两个字不能少** —— C 的原型是
     * `CGEventCreateMouseEvent(src, type, CGPoint pos, button)`，**结构体是按值传的**；
     * 而 JNA 默认**按引用**传结构体（塞一个指针过去）。
     *
     * 少了它会是什么样（2026-09-22 真机踩到，而且**很难看出来**）：
     * `CGEventCreateMouseEvent` **照样返回一个非空事件**（不报错）✗，
     * `CGEventPost` 也照样"成功"，但坐标是错的 —— 实测点 (500, 400) 落到了 **(500, 0)**：
     * **Y 被吃掉，X 恰好蒙对**。于是现象是"点了没反应/点错地方"，
     * 而一路上的日志、能力上报、坐标换算**全都是对的** ✓。
     * 探针（`/tmp/ProbeMouse.java` 那一版）加上 `ByValue` 之后，光标一次就落到 (500, 400) ✓。
     *
     * ⚠️ 另外**不要再写显式构造函数**：`class CGPoint : Structure()` 已经调过
     * `Structure()`，再写一个 `constructor() : super()` 会报
     * "Supertype initialization is impossible without a primary constructor"。
     * 赋值用 `CGPoint().apply { … }`。
     */
    /**
     * ⚠️⚠️ **按值传/按值返回的结构体，必须写成 JNA 的规范形式** ✓✓
     *（2026-09-26 定案，代价是三轮实测 ✓）：
     *
     * **JNA 认的是"名字正好叫 `ByValue` 的嵌套子类"** ✓ — 给外层类挂
     * `Structure.ByValue` **接口** ✗、或者起个别的名字（`CGPointByValue` ✗）**都不算数** ✓。
     *
     * 判据（同一个进程、同一次启动 ✓）：
     * · 接口形式 → `CGEventCreateMouseEvent` **返回 NULL** ✗（事件没造出来 ✓ →
     *   `post()` 见 null 直接 return ✓ → **什么也不发生、也不报错** ✓✓ "调用成功、系统毫无动静" ✓）
     * · 而 `CGWarpMouseCursorPosition`（参数是两个 double ✓）和 `CGEventCreate(null)`（无参 ✓）
     *   **都正常** ✓ → 差别**只在按值结构体这条路** ✓✓
     * · 把外层类的 `ByValue` 摘掉 → `CGEventGetLocation` 的**返回值**也坏了 ✗
     *   （光标读成 `(0,0)` ✓ —— 说明**返回**方向同样要靠它 ✓）
     */
    @Structure.FieldOrder("x", "y")
    open class CGPoint : Structure() {
        @JvmField var x: Double = 0.0
        @JvmField var y: Double = 0.0

        /** 按值传/按值返回时用这个 ✓（JNA 按**类名**识别 ✓）。 */
        class ByValue : CGPoint(), Structure.ByValue
    }

    @Structure.FieldOrder("width", "height")
    class CGSize : Structure(), Structure.ByValue {
        @JvmField var width: Double = 0.0
        @JvmField var height: Double = 0.0
    }

    @Structure.FieldOrder("origin", "size")
    class CGRect : Structure(), Structure.ByValue {
        @JvmField var origin: CGPoint = CGPoint()
        @JvmField var size: CGSize = CGSize()
    }

    internal val cg: CoreGraphicsLib? = runCatching {
        Native.load("CoreGraphics", CoreGraphicsLib::class.java)
    }.getOrNull()

    private val appServices: ApplicationServicesLib? = runCatching {
        Native.load("ApplicationServices", ApplicationServicesLib::class.java)
    }.getOrNull()

    /**
     * 屏幕点数；拿不到（无桌面）就是 null。
     *
     * ⚠️ **不走 AWT**（原来是 `Toolkit.getDefaultToolkit().screenSize`）。两个原因：
     * ① **AWT 一初始化，这个 JVM 就在 macOS 上注册成一个前台 App**（`lsappinfo` 里能看到
     *    一个叫 `MainKt` 的 App，菜单栏也会切过去）✗ —— 一个跑在别人电脑上的后台Server服务端
     *    不该抢前台；
     * ② AWT 依赖 WindowServer 连接，在"服务/SSH 会话"里可能直接卡住或降级
     *    （设计文档 §6.1 记过同一类坑）。
     *
     * `CGDisplayBounds(CGMainDisplayID())` 就是同一份信息，且**只在 CoreGraphics 里**。
     * 今天这台机器上两者都是 1470x956（换完实测一致 ✓）。
     */
    internal val screen: Pair<Int, Int>? = runCatching {
        val lib = cg ?: return@runCatching null
        val bounds = lib.CGDisplayBounds(lib.CGMainDisplayID())
        val w = bounds.size.width.toInt()
        val h = bounds.size.height.toInt()
        if (w > 0 && h > 0) w to h else null
    }.getOrNull()

    /**
     * 有没有「辅助功能」授权 —— **每次现问** ✓✓（2026-09-30 改，用户真机反馈逼出来的 ✓）。
     *
     * ⚠️⚠️ **原来它是一个 `val`（构造时算一次）** ✗✓ —— 那正是用户报的那个 bug 的根因 ✓：
     * 原话「权限的**重新检测**按钮**根本不能准确检测权限状态**」✓。
     * 因为重测这条路最后都会撞上 [probeInjection] 里那句 `if (!trusted) return false` ✗ ——
     * **问都不问系统一声** ✓，直接拿"启动那一刻"的答案回答 ✓ ⇒ 用户后来给的权限
     * **永远看不见** ✗✓。
     *
     * ⚠️ 它和 [recheckInjection] 的 KDoc 里写的那条（`by lazy` 缓存）**是同一个病的两处** ✗✓：
     * 2026-09-26 那次修掉了"**自检结果**"的缓存 ✓，**漏了它依赖的这个输入** ✗✓ ——
     * 结果就是"自检确实重跑了 ✓，但它一进门就被一个陈旧的开关挡回去"✓。
     * **教训**：修缓存类 bug 时，要顺着"这个判断依赖谁"再往上捋一层 ✗，别只修看得见的那一个 ✓。
     *
     * 代价（如实记 ✓）：`AXIsProcessTrusted()` 是**进程内**的一次 TCC 查询 ✓（不是每次都走 XPC ✓），
     * 微秒级 ✓ ⇒ 这里**不需要缓存** ✓。注入路径（拖动时每次移动都会问 ✓）也扛得住 ✓。
     *
     * ⚠️ 注意它**只覆盖辅助功能** ✓：屏幕录制那条走的是原生 `CGPreflightScreenCaptureAccess()` ✓，
     * 而**那个 API 的结果被 macOS 按进程缓存** ✗ ⇒ 那一行**在进程内刷不出来** ✓，
     * 只能靠重启Server服务端 ✓（界面上要如实说，见 [Capability] 那条 ✓）。
     */
    internal fun isTrusted(): Boolean =
        runCatching { appServices?.AXIsProcessTrusted() == true }.getOrDefault(false)

    /**
     * ⭐ **错峰重试注入自检** ✓✓（2026-09-26 加，全部有实测判据 ✓）。
     *
     * 现象（同一进程、同一段代码 ✓）：**启动那一刻**造鼠标事件会返回 null ✗，
     * 而**启动几秒之后**同样的调用就正常 ✓（自二分里 V2/V8 都验证过 ✓，与线程无关 ✓）。
     * 短重试（4 次 / 200 毫秒）**不够** ✗ —— 实测仍是 null ✓。
     *
     * 所以：**过一会儿再试几次，成功就停** ✓。代价是每次重试会让光标**轻轻动 5 像素** ✓
     *（自检就是这么设计的 ✓），所以次数**有上限** ✓（最多 4 次 ✓），一旦成功立刻停 ✓。
     */
    init {
        if (screen != null) {
            Thread {
                for (wait in longArrayOf(5_000L, 10_000L, 20_000L, 30_000L)) {
                    try {
                        Thread.sleep(wait)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                    if (injectionVerifiedCache == true) return@Thread
                    recheckInjection()
                }
            }.apply { isDaemon = true; name = "aircontrol-inject-recheck" }.start()
        }
    }

    override val displaySize: Pair<Int, Int>? get() = screen

    /**
     * 缺辅助功能时，系统设置里的**就是这一页**能解决问题。
     *
     * 已经授权了就没有"要开的开关"，返回 null —— 免得Client客户端在那儿摆一个
     * 按了也没用的按钮。
     */
    /**
     * **请系统弹"屏幕录制"授权框** ✓✓（2026-09-25 加，覆盖 [HostInput] 的默认实现 ✓）。
     *
     * 关键点 ✓：它让系统在**当前这个二进制**上重新记一次授权 ✓ —— 临时签名的 app
     * 只能靠 cdhash 被认出来 ✗，而 cdhash 一构建就变 ✓，所以"打开设置页让人去拨开关"
     * 对旧记录是**没用**的 ✗（真机日志：`Failed to match existing code requirement` ✓）。
     */

    /**
     * **请系统弹"辅助功能"授权框** ✓✓（2026-09-25 加，和屏幕录制那边对称 ✓）。
     *
     * `AXIsProcessTrusted()` 只**查** ✗，查出来 false 时我们以前只会 `open` 设置页 ✗ ——
     * 而用户在那儿看到的是**旧记录**（临时签名换了 cdhash ✓）→ 怎么拨都没用 ✗✓。
     * 这里让**系统自己弹框** ✓ → 记的是**当前这个二进制** ✓✓。
     */
    override fun promptAccessibility(): Boolean = runCatching {
        val asLib = NativeLibrary.getInstance("ApplicationServices")
        val cfLib = NativeLibrary.getInstance("CoreFoundation")
        val key = asLib.getGlobalVariableAddress("kAXTrustedCheckOptionPrompt").getPointer(0)
        val truth = cfLib.getGlobalVariableAddress("kCFBooleanTrue").getPointer(0)
        // ⚠️ 两个"指针数组"必须各占一块**连续内存** ✓（JNA 传数组的经典坑 ✓）
        val keys = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, key) }
        val values = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, truth) }
        val cf = Native.load("CoreFoundation", CoreFoundationLib::class.java)
        val dict = cf.CFDictionaryCreate(null, keys, values, 1L, null, null) ?: return@runCatching false
        val ok = appServices?.AXIsProcessTrustedWithOptions(dict) ?: false
        runCatching { cf.CFRelease(dict) }
        ok
    }.getOrDefault(false)

    override fun requestScreenCaptureAccess(): Boolean = runCatching {
        cg?.CGRequestScreenCaptureAccess() ?: false
    }.getOrDefault(false)

    override val permissionSettings: String?
        // ⚠️⚠️ **"已授权"不等于"这一页没用"** ✗✓（2026-09-26 修，手工走查发现 ✓）：
        // 原来写的是 `if (trusted) null else …` ✗ —— 于是**只要 `AXIsProcessTrusted()` 说 true** ✓，
        // 这一页的地址就被吞成 null ✓。可我们现在**正处在**那个反例上 ✓✓：
        // `trusted == true` ✓（系统说已授权），**而注入实测投不进去** ✗ →
        // 能力位如实报不可用 ✓ → 界面于是给出「去开权限」✓ → **而它手里是 null** ✗ →
        // 点了只能弹一句"Server服务端没给这一页的地址" ✓（一条**死胡同** ✓，正是用户最需要出路的时候 ✗）。
        // 现在：**永远把地址交出去** ✓ —— 用不用它由调用方决定 ✓
        //（`Main.kt` 只在能力**不可用**时才取这一项 ✓）。
        get() = ACCESSIBILITY_SETTINGS_URL

    /** 认不认得这个名字 ✓ —— 直接问那张键码表 ✓（[macKeyCode] ✓），**不另抄一份** ✗。 */
    override fun knowsKey(name: String): Boolean = macKeyCode(name) != null

    /**
     * **注入自检** ✓✓（2026-09-25 加 —— 治"能力位会说谎" ✓，这是真机实测逼出来的 ✓）。
     *
     * ## 为什么要它
     *
     * `AXIsProcessTrusted()` 说"已授权"**不等于事件真投得进去** ✗✓：
     * `CGEventPost` 在没授权时**不报错、只是什么也不发生** ✓（本文件第 24 行的原话 ✓）。
     * 实测就是这样 ✓：能力位报 `available=true` ✓，而 TextEdit 的**滚动条纹丝不动** ✗
     *（判据是一个确定的数字：`scroll bar` 的值 ✓）。
     *
     * ## 办法：真投一个、再读回来
     *
     * 把光标往右挪 **1 像素** ✓ → 读回来看它动没动 ✓ → **再挪回去** ✓（不留痕迹 ✓）。
     * 1 像素的抖动肉眼几乎不可见 ✓，但"动没动"这件事**只有真投递成功才会发生** ✓✓。
     *
     * ⚠️ **`by lazy`**：只做一次 ✓ —— 因为能力位会被**每 2 秒**问一次（Server服务端窗口的刷新 ✓），
     * 每次都抖光标就太过分了 ✗。授权变化要重启Server服务端才生效 ✓，所以"每进程一次"正好 ✓。
     *
     * @return `true` 真能注入 ✓ / `false` 系统说行但试了不行 ✗ / `null` 这台机器没有图形界面或库没加载 ✓
     */
    /** 上次自检的结果 ✓（见 [injectionVerified] 的注释 ✓）。 */
    @Volatile
    private var injectionVerifiedCache: Boolean? = null

    /**
     * **强制重新自检一次** ✓✓（2026-09-26 加 —— 用户实测逼出来的 ✓）。
     *
     * 原来这里是 `by lazy` ✗：**一个进程只算一次** ✓ —— 于是用户**后来才给的权限**
     * **永远不会生效** ✗✓（实测：给完权限、点「重新检测」，界面**还是"没有权限"** ✓）。
     * 而且它还**连带废掉了自动重启** ✗：`PermissionWatch` 靠"`allOk` 从 false 变 true"来决定重启 ✓，
     * 自检不变 → `allOk` 永远 false → **重启永远不触发** ✓。
     *
     * ⚠️ 为什么不能每次刷新都自检 ✗：它会**把光标挪 5 像素再挪回来** ✓ ——
     * 每 2 秒抖一次用户的光标是不可接受的 ✗✓。所以：**只在用户明确要求时做** ✓
     *（窗口点「重新检测」→ 放一个 `recheck` 信令文件 → 服务下一轮看到就调这里 ✓）。
     */
    internal fun recheckInjection(): Boolean? {
        val r = runCatching { probeInjection() }.getOrNull()
        injectionVerifiedCache = r
        return r
    }

    internal val injectionVerified: Boolean?
        get() = injectionVerifiedCache ?: recheckInjection()

    internal fun probeInjection(): Boolean? =
        runCatching {
            val lib = cg ?: return@runCatching null
            val bounds = screen ?: return@runCatching null
            if (!isTrusted()) return@runCatching false
            val current = lib.CGEventGetLocation(lib.CGEventCreate(null))
            if (current.x <= 0.0 && current.y <= 0.0) return@runCatching null
            // ⚠️ **位移要够大、判定要拿"起点"比** ✗✓（2026-09-25 修，第一版在这儿栽了 ✓）：
            // 第一版挪 **1 像素**、判定写成"和**目标**差 < 2" ✓ → `|473-474| = 1 < 2` ✓ →
            // **明明没动也判成"真能注入"** ✗✓（假阳性 ✓，而且日志把实测坐标打出来了 ✓，
            // 是那句"真能注入"和实测数字自相矛盾才露的馅 ✓）。
            // 现在：**挪 5 像素** ✓（够判定 ✓、肉眼几乎看不出 ✓），判定用**离起点走了多远** ✓。
            val delta = 5.0
            val target = CGPoint().apply {
                x = if (current.x + delta < bounds.first) current.x + delta else current.x - delta
                y = current.y
            }
            // ⭐⭐ **逐段自白** ✓✓（2026-09-26 加）：光标到底动没动，前面已经排除了权限、
            // 启动身份、常量、tap、签名 ✓（同一条启动路径里 Swift 能注入 ✓）——
            // 剩下的可能就是"**JNA 究竟把什么递给了系统**" ✗，所以把中间量全打出来 ✓。
            val ev = mouseEvent(lib, kCGEventMouseMoved, target, 0)
            val evPoint = if (ev != null) lib.CGEventGetLocation(ev) else null
            println(
                "[daemon] 注入自白：事件=${if (ev == null) "**null（根本没造出来）**" else "非 null ✓"}" +
                    "；事件里的坐标=(${evPoint?.x?.toInt()},${evPoint?.y?.toInt()})" +
                    "；期望=(${target.x.toInt()},${target.y.toInt()})",
            )
            post(lib, ev)
            Thread.sleep(40)
            val after = lib.CGEventGetLocation(lib.CGEventCreate(null))
            // 对照路径 ✓：`CGWarpMouseCursorPosition`（不经过事件队列 ✓）
            val warpRc = lib.CGWarpMouseCursorPosition(target.x, target.y)
            Thread.sleep(40)
            val afterWarp = lib.CGEventGetLocation(lib.CGEventCreate(null))
            val warpMoved = HostInput.injectionMoved(current.x, current.y, afterWarp.x, afterWarp.y, delta)
            println(
                "[daemon] 注入对照：CGWarpMouseCursorPosition 返回=$warpRc" +
                    "（0=成功 ✓）→ 实测 (${afterWarp.x.toInt()},${afterWarp.y.toInt()}) → " +
                    if (warpMoved) "**它动了 ✓ → 所以锅在「发事件」那一步** ✗" else "它也没动 ✗ → 锅在更底层 ✗",
            )
            if (warpMoved) {
                // 挪回去 ✓（用同一条路径 ✓）
                lib.CGWarpMouseCursorPosition(current.x, current.y)
                Thread.sleep(30)
            }
            // 挪回去 ✓（不管成没成，都试着恢复原样 ✓）
            post(lib, mouseEvent(lib, kCGEventMouseMoved, current, 0))
            // ⚠️⚠️ **判定改成"离目标多近"** ✓✓（2026-09-26 改，实测逼出来的 ✓）：
            // 原来的 `injectionMoved` 是拿"**离起点走没走开**"判的 ✓ —— 实测出现过
            // 实测 `(559,810)`、目标 `(560,809)`（**只差 1 像素** ✓✓）却被判成"没动" ✗
            // （因为离起点才 ~4 像素 ✓）。**判据写歪了，就会把"能用"说成"不能用"** ✗✓。
            // 现在：**落在目标 ±3 像素内就算成功** ✓（这才直接对应"事件到没到它该到的地方" ✓）。
            val moved = kotlin.math.abs(after.x - target.x) <= 3.0 &&
                kotlin.math.abs(after.y - target.y) <= 3.0
            println(
                "[daemon] 注入自检：光标 (${current.x.toInt()},${current.y.toInt()}) → " +
                    "期望 (${target.x.toInt()},${target.y.toInt()}) → 实测 (${after.x.toInt()},${after.y.toInt()})" +
                    " → ${if (moved) "真能注入 ✓" else "投不进去 ✗（系统说已授权，但事件不生效 ✓）"}",
            )
            moved
        }.getOrNull()

    // ⚠️⚠️ **必须是 `get()`，不能是 `val =`** ✗✓（2026-09-26 修，实测逼出来的 ✓）：
    // 写成 `val … = when {…}` 时，它在**构造那一刻**就算完了 ✓ —— 而那一刻自检还没成功 ✗
    //（进程头几秒造不出鼠标事件 ✓）→ 于是能力位**永远**停在"不可用" ✗，
    // 哪怕 5 秒后自检已经翻成"真能注入 ✓"也没用 ✗✓。改成自定义 getter 后**每次读都重算** ✓。
    override val click: HostInput.Capability
        get() = when {
        cg == null -> HostInput.Capability.no("加载 CoreGraphics 失败")
        screen == null -> HostInput.Capability.no("这台机器没有图形界面")
        !isTrusted() -> HostInput.Capability.no(
            // ⚠️ **两个名字都写** ✓✓（2026-09-30 改，用户真机反馈 ✓）：macOS 27 里这一页
            // 已经从「辅助功能」改名成「**设备控制和数据访问**」✓ —— 只写旧名字的话，
            // 用户照着去设置里**根本找不到** ✗（而这条文案的全部意义就是让他找得到 ✓）。
            "缺「辅助功能」权限（macOS 27 起这一页叫「**设备控制和数据访问**」✓；" +
                "和屏幕录制不是同一个 ✓）：" +
                "系统设置 → 隐私与安全性 → 辅助功能（或「设备控制和数据访问」）→ 勾上 AirControl ✓。" +
                "⚠️ 要是**列表里已经有一条 AirControl 而且是亮的** ✓，那多半是**旧构建**留下的 ✗" +
                "（我们没买证书 ✓，系统只能按「这一个二进制」认 ✓）→ **选中它按 － 删掉** ✓，" +
                "再按 ＋ 把**当前**这个加回来 ✓，然后**重启Server服务端** ✓。",
        )
        // ⚠️⚠️ **自检说了算** ✓✓（2026-09-26 **三次修正** ✓ —— 前两次都错在同一件事上 ✗）
        //
        // 第一版：拿自检直接判 `available=false` ✓；第二版："真机验过它是假阴性" ✗ → 改成只写进理由 ✓。
        // **两次都不对** ✗，而且错法值得记 ✓：**拿两个不同进程上下文的证据互相比** ✗✓ ——
        //   · 说"假阴性"的那个证据（`ScreenKeyLiveTest` 收到 `b'\t'`/`b'\r'`/`b'\x1b'` ✓）
        //     是**测试**跑出来的 ✓，而测试是从**有「辅助功能」权限的 shell** 里跑的 ✓；
        //   · Server服务端是从 **ssh / 终端** 里跑的 ✗ —— macOS 的授权按**启动它的那个 App** 算 ✓，
        //     两者**根本不是同一个身份** ✗✓，一个能进、一个进不去，**一点都不矛盾** ✓。
        //
        // 2026-09-26 的对照实验（同一台 Mac ✓、同一个 tap `cghidEventTap` ✓）：
        //   · 从有权限的进程发 → **有效** ✓（光标 738,584 → 200,320 ✓）
        //   · 从本Server服务端发   → **无效** ✗（而 `AXIsProcessTrusted()` 说"已授权" ✗✓）
        // → 所以自检**不是假阴性** ✗，它报的正是**这个进程真投不进去** ✓ —— 那正是用户要面对的事实 ✓。
        //
        // **教训（比修法更值钱）** ✓：判据说"不行"时，先问**它是在哪个上下文里说的** ✗，
        // 别急着给它贴"假阴性"的标签 ✓ —— 贴错了，用户就再也看不到真正的原因了 ✗。
        injectionVerified == false -> HostInput.Capability.no(
            // ⚠️ **第一行要能独立成句** ✗✓（2026-09-26 加）：Server服务端只显示**首行** ✓，
            // 细节留给悬停 ✓ —— 见 AdminWindow.capsRow ✓。
            "点击**实测投不进去** ✗（系统说「已授权」，而**系统设置里 AirControl 那条也是开的**）\n" +
                "⚠️ 所以这**不是权限问题** —— 2026-09-26 逐页截图核对过：辅助功能里 " +
                "AirControl / 终端 / VS Code **全是开的**；录屏与系统录音里终端和 VS Code 开着，" +
                "而且**画面确实采得到**。两处权限都对，事件却仍然不生效。\n" +
                "真凶在**我们自己的调用链**上 ✗ —— 下一步：加一个 macOS 版的注入自二分" +
                "（照 Windows 那次的 `--inject-probe` 做法），看断在哪一步。",
        )
        else -> HostInput.Capability.ok("可以点击")
    }

    // ⚠️⚠️ **必须是 `get()`，不能是 `val =`** ✗✓（2026-09-26 修，实测逼出来的 ✓）：
    // 写成 `val … = when {…}` 时，它在**构造那一刻**就算完了 ✓ —— 而那一刻自检还没成功 ✗
    //（进程头几秒造不出鼠标事件 ✓）→ 于是能力位**永远**停在"不可用" ✗，
    // 哪怕 5 秒后自检已经翻成"真能注入 ✓"也没用 ✗✓。改成自定义 getter 后**每次读都重算** ✓。
    override val text: HostInput.Capability
        get() = when {
        cg == null -> HostInput.Capability.no("加载 CoreGraphics 失败")
        !isTrusted() -> HostInput.Capability.no(
            "缺「辅助功能」权限：系统设置 → 隐私与安全性 → 辅助功能" +
                "（macOS 27 起叫「设备控制和数据访问」✓）",
        )
        // 同 `click` ✓ —— **自检说了算** ✓（理由与那次的对照实验都写在上面 ✓）。
        injectionVerified == false -> HostInput.Capability.no(
            "输入文字**实测投不进去** ✗（系统说「已授权」，设置里那条也是开的）\n" +
                "同上：**不是权限问题** ✓ —— 真凶在我们自己的调用链上 ✓（待用自二分定位 ✓）。",
        )
        else -> HostInput.Capability.ok("可以输入文字（任意 Unicode，不依赖键盘布局）")
    }

    // CoreGraphics 的事件类型常量
    internal val kCGEventLeftMouseDown = 1
    internal val kCGEventLeftMouseUp = 2
    internal val kCGEventRightMouseDown = 3
    internal val kCGEventRightMouseUp = 4
    internal val kCGEventMouseMoved = 5
    internal val kCGEventLeftMouseDragged = 6
    internal val kCGEventRightMouseDragged = 7
    internal val kCGEventOtherMouseDragged = 27
    internal val kCGEventOtherMouseDown = 25
    internal val kCGEventOtherMouseUp = 26
    private val kCGHIDEventTap = 0
    internal val kCGSessionEventTap = 1

    /** `CGScrollEventUnit`：0 = 像素（连续，跟触控板一致），1 = 行。 */
    private val kCGScrollEventUnitPixel = 0

    override fun tap(nx: Double, ny: Double, button: HostInput.Button) {
        val lib = cg ?: return
        val (w, h) = screen ?: return
        if (!isTrusted()) return

        val (x, y) = mapNormalized(nx, ny, w, h)
        val point = CGPoint().apply { this.x = x; this.y = y }

        val (downType, upType, buttonId) = when (button) {
            HostInput.Button.LEFT -> Triple(kCGEventLeftMouseDown, kCGEventLeftMouseUp, 0)
            HostInput.Button.RIGHT -> Triple(kCGEventRightMouseDown, kCGEventRightMouseUp, 1)
            HostInput.Button.MIDDLE -> Triple(kCGEventOtherMouseDown, kCGEventOtherMouseUp, 2)
        }

        // 先搬光标：直接把 down/up 打在某个坐标上，多数应用收得到，
        // 但**悬停态**（按钮高亮、菜单展开）不会更新 —— 先来一个 moved 才像真人。
        post(lib, mouseEvent(lib, kCGEventMouseMoved, point, buttonId))
        post(lib, mouseEvent(lib, downType, point, buttonId))
        post(lib, mouseEvent(lib, upType, point, buttonId))
    }

    /**
     * 滚轮：在 (nx, ny) 处滚动 [dyNorm] × 屏幕高 那么多像素。
     *
     * 两个容易错的点：
     * ① **滚动事件打在哪个窗口上，由光标位置决定** —— 所以先 `CGEventSetLocation`
     *    把事件挪到手指所在的位置，而不是让它在当前光标处滚（用户看的是 A 窗口、
     *    滚的却是 B 窗口，那是最让人恼火的一种错）；
     * ② **方向**：`wheel1` 是"往上滚"（看更早的内容）为正。而Client客户端传的 dyNorm 是
     *    "要往下看"为正（拖动手势的自然语义）→ 这里要**取负**。
     */
    override fun scroll(nx: Double, ny: Double, dyNorm: Double) {
        val lib = cg ?: return
        val (w, h) = screen ?: return
        if (!isTrusted()) return

        val pixels = HostInput.scrollPixels(dyNorm, h)
        if (pixels == 0) return
        val (x, y) = mapNormalized(nx, ny, w, h)
        val point = CGPoint().apply { this.x = x; this.y = y }
        val event = lib.CGEventCreateScrollWheelEvent2(
            null,
            kCGScrollEventUnitPixel,   // 连续像素（与触控板一致），不是"一格一格"
            1,
            -pixels,                   // ← 取负：见上面第 ② 条
            0,
            0,
        )
        if (event == null) return
        run { val v = CGPoint.ByValue().also { it.x = point.x; it.y = point.y }; v.write(); lib.CGEventSetLocation(event, v) }
        post(lib, event)
    }

    /**
     * 拖拽三段。**中间那段用 `…MouseDragged` 而不是 `…MouseMoved`** ——
     * 这是 macOS 的语义：带按键的移动是 dragged，不带的才是 moved。
     * 用错了的表现很典型：窗口标题栏"拖不动"（它只认 dragged），
     * 而普通悬停/命中测试却还是好的 ✗。
     */
    override fun mouseDown(nx: Double, ny: Double, button: HostInput.Button) =
        postMouse(dragTypeFor(button, down = true), nx, ny, button)

    override fun mouseMove(nx: Double, ny: Double, button: HostInput.Button) =
        postMouse(dragTypeFor(button, down = false), nx, ny, button)

    override fun mouseUp(nx: Double, ny: Double, button: HostInput.Button) =
        postMouse(upTypeFor(button), nx, ny, button)

    /** down / dragged 各自的事件类型（`button` 决定用左/右/中那一套）。**internal 是为了能单测** —— 见 `ScreenInputTest` 里那条守卫。 */
    internal fun dragTypeFor(button: HostInput.Button, down: Boolean): Int = when (button) {
        HostInput.Button.LEFT -> if (down) kCGEventLeftMouseDown else kCGEventLeftMouseDragged
        HostInput.Button.RIGHT -> if (down) kCGEventRightMouseDown else kCGEventRightMouseDragged
        HostInput.Button.MIDDLE -> if (down) kCGEventOtherMouseDown else kCGEventOtherMouseDragged
    }

    internal fun upTypeFor(button: HostInput.Button): Int = when (button) {
        HostInput.Button.LEFT -> kCGEventLeftMouseUp
        HostInput.Button.RIGHT -> kCGEventRightMouseUp
        HostInput.Button.MIDDLE -> kCGEventOtherMouseUp
    }

    /** 按一个鼠标事件到指定归一化位置（三条路径共用）。 */
    private fun postMouse(type: Int, nx: Double, ny: Double, button: HostInput.Button) {
        val lib = cg ?: return
        val (w, h) = screen ?: return
        if (!isTrusted()) return
        val (x, y) = mapNormalized(nx, ny, w, h)
        val point = CGPoint().apply { this.x = x; this.y = y }
        val buttonId = when (button) {
            HostInput.Button.LEFT -> 0
            HostInput.Button.RIGHT -> 1
            HostInput.Button.MIDDLE -> 2
        }
        post(lib, mouseEvent(lib, type, point, buttonId))
    }

    /**
     * 具名按键 → 注入。键码表与"认不出就不动"的规矩都在 [macKeyCode]（纯函数，单独测）。
     */
    override fun key(name: String, mods: List<String>) {
        val lib = cg ?: return
        if (!isTrusted()) return
        val code = macKeyCode(name) ?: return
        // 具名按键**实测是好的**（2026-09-23，判据是终端里逐字节记录器写出来的字节，
        // 见 `ScreenKeyLiveTest`）：
        //   TAB → b'\t' ✓   ENTER → b'\r' ✓   SPACE → b' ' ✓
        //   BACKSPACE → b'\x7f' ✓   ESC → b'\x1b' ✓
        //   UP/DOWN/LEFT/RIGHT → b'\x1b' b'[' b'A'/'B'/'C'/'D' ✓（完整三段 ✓）
        //
        // ⚠️ 记一笔**当时的误判**，因为它很典型：第一版测量把每个键的窗口设成 500ms，
        // 方向键**只读到 `b'\x1b'`** —— 看起来就像"方向键被对面当成了 ESC"（在 TUI 里
        // 那等于取消/退出，危害完全相反 ✗）。我据此试过"事件源 + 5 组标志位"，
        // **全都没用**，还差点留下"看起来修好了"的代码 ✗。
        // 真相是**窗口太短**：终端把 `ESC [ A` 分几次送出来，500ms 正好切在中间 ✗。
        // 教训：**判据是字节流时，测量窗口宁可多等，不要切序列** ✓。
        //（所以这里也没有留下任何标志位代码 —— 原来的写法本来就是对的 ✓。）
        //
        // 修饰键（Shift/Ctrl/Alt/Cmd）：**必须在事件上显式设位** ——
        // 只把修饰键单独按下去是没用的，修饰键的意义就是"和别的键一起" ✗。
        val mask = HostInput.modifierMask(mods)
        fun event(down: Boolean) = lib.CGEventCreateKeyboardEvent(null, code.toShort(), down).also {
            if (mask != 0L) lib.CGEventSetFlags(it, mask)
        }
        // down + up 成对：只发 down 会变成"一直按着"
        post(lib, event(true))
        post(lib, event(false))
    }

    /**
     * 帧内比例 → 本机要滚多少**像素**。**纯函数，单独测**（在 companion 里）。
     *
     * 为什么必须夹住上界：Client客户端一次手势可能累计出很大的值（手滑、或对面算法出错），
     * 而一次滚几千像素会让用户的窗口"跳"到不知哪去 —— **看不见的破坏**。
     * 夹在 ±2000 像素（约两屏）以内：再快的手势也够用，出错也不会失控。
     */

    /**
     * 打一段字。
     *
     * 关键在 `CGEventKeyboardSetUnicodeString`：把整段文本一次塞进事件，
     * **不经过键盘布局**。所以中文、emoji、非美式键盘全都没问题 ——
     * 用"模拟按键序列"的做法这三样全废。
     */
    override fun typeText(value: String) {
        val lib = cg ?: return
        if (!isTrusted() || value.isEmpty()) return

        // ⚠️ 用 UTF-16 的 code unit 数，**不是** Kotlin 的 String.length 概念差异
        //（Java/Kotlin 的 Char 就是 UTF-16 code unit，所以这里正好一致）。
        // 但 emoji 这类代理对会被拆成两个 code unit —— CGEvent 能正确处理
        //（UniChar 本来就是 UTF-16）。
        val units = value.toCharArray()
        for (down in listOf(true, false)) {
            val event = lib.CGEventCreateKeyboardEvent(null, 0, down) ?: continue
            lib.CGEventKeyboardSetUnicodeString(event, units.size.toLong(), units)
            post(lib, event)
        }
    }

    /**
     * ⭐ **macOS 版注入自二分** ✓✓（2026-09-26 加 —— 照 Windows 那次的五段式 ✓）。
     *
     * 为什么要有它 ✗：Server服务端的鼠标注入**什么也不发生、也不报错** ✓，
     * 而候选成因长得都一样（权限 / 桌面 / ABI / 写法 / tap ✓）。
     * 一次运行把**所有候选写法**都试一遍 ✓，用**系统给的事实**（光标到底动没动 ✓）判谁通谁不通 ✓。
     *
     * ⚠️ 它会**真的挪光标** ✓ —— 只在用户主动跑 `daemon --inject-probe` 时执行 ✓，不放进常规路径 ✓。
     */
    /**
     * **"这会儿前台是谁"** ✓✓（2026-09-26 加 —— 补上 macOS 这一格 ✓）。
     *
     * 为什么必须有它 ✗：`text` / `key` 走的是 `CGEventPost` ⇒ 落点**由系统前台决定** ✗，
     * 而用户以为"字会进我在 AirControl 里看到的那个终端" ✓。
     * 实测（两次对照，见 `docs/testing.md` §27）：前台是 Terminal ⇒ 终端里真的执行了 ✓；
     * 前台是 Safari ⇒ 同一段代码把那串命令**打进了浏览器** ✗。
     *
     * ⇒ 有了这行日志 ✓：以后任何"注入了却没反应 / 注进了别处"，
     *   第一眼看日志就知道**前台是谁** ✓ —— 与 Windows 那格同一个目的 ✓。
     *
     * 实现：起一个 `osascript` 子进程问系统 ✓。为什么不走 JNA/AppKit ✗ ——
     * 那要额外加载 AppKit 框架 ＋ `objc_msgSend`，而这件事**一个 attach 只问一次** ✓，
     * 一个子进程的代价可以接受 ✓（也【不引入新依赖】✓）。
     *
     * @return 一行人能读的说明 ✓；拿不到就返回空串 ✓（**不冒充** ✓ —— 调用方会跳过这一行 ✓）。
     */
    /** `foregroundInfo()` 的缓存（见下 ✓）。 */
    private var fgCachedAt = 0L
    private var fgCached = ""

    override fun foregroundInfo(): String {
        // ⚠️⚠️ **必须缓存** ✗✓（2026-09-26 加）：
        // 状态帧有【四个推送点】，其中一个（首帧成功时）会**跟着推流反复触发** ✓ ——
        // 不缓存的话，每帧都起一个 `osascript` 子进程 ✗ ⇒ 几秒内几十个进程 ✓。
        // 5 秒的 TTL：够用来回答"这会儿前台是谁"✓（用户切窗口后最多 5 秒反映过来 ✓），
        // 又不会把Server服务端拖垮 ✓。
        val now = System.currentTimeMillis()
        if (now - fgCachedAt < 5000L && fgCachedAt != 0L) return fgCached
        fgCached = queryForeground()
        fgCachedAt = now
        return fgCached
    }

    internal fun queryForeground(): String {
        return try {
            val p = ProcessBuilder(
                "osascript", "-e",
                "tell application \"System Events\" to get name of first " +
                    "application process whose frontmost is true",
            ).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            if (out.isEmpty()) {
                ""
            } else {
                // ⚠️⚠️ **这段字是【给用户看的** ✗✓**】** —— `Main.kt:2198` 把它塞进状态帧 ✓，
                //   App 那一行**原样显示** ✓（`ConsolePage.kt` 的 `screenForeground` ✓）
                //   ⇒ **不许带 markdown 的 `**`** ✗：它不会被渲染 ✓，会**原样露出星号** ✓
                //   （2026-10-02 在 iOS 的 App Store 截图上就是这么露的 ✗✓）；
                //   `✓`／`✗` 那套是**文档**的记号 ✗，同样别带到这儿 ✓。
                "前台窗口：$out —— 键盘会注进这里，" +
                    "不是你在 AirControl 里看到的那个终端"
            }
        } catch (e: Exception) {
            "" // 拿不到就别冒充 ✓（调用方会跳过这一行 ✓）
        }
    }

    /**
     * **注入自检**：读一次光标 → 挪 5 像素 → 再读一次 ✓✓（2026-09-26 加 —— 补上 macOS 这一格 ✓）。
     *
     * 为什么这条比"返回值"值钱 ✗✓（`HostInput.kt:62-68` 的原话）：
     * 返回值只证明"排队了几条" ✓，**不证明落地** ✗
     *（真机实测过：返回值是满的 ✓，光标一动没动 ✗）。
     * 而"发之前光标在哪、发之后在哪"是**系统自己给的事实** ✓ —— 骗不了人 ✓。
     *
     * 与 [probeInjection] 的分工 ✓：那个是**启动时**跑一次、把中间量全打出来（逐段自白 ✓）；
     * 这个是**每次 `/screen` attach** 都跑 ✓ ⇒ 于是【每次连上都自证"我点得动、我打得了字"】✓，
     * 不必再手动去跑 `--inject-probe` ✓。
     *
     * 判定用**公共的** [HostInput.injectionMoved] ✓（挪 5 像素、比"离起点走了多远" ✓）——
     * 不在这里另写一套 ✗：本项目已经被"抄一份名单、漂一份"咬过一次 ✓（见 `key` 分支的注释 ✓）。
     *
     * @return 一行人能读的说明 ✓；拿不到就返回空串 ✓（**不冒充** ✓）。
     */
    override fun cursorSelfTest(): String {
        return try {
            val lib = cg ?: return ""
            val bounds = screen ?: return ""
            if (!isTrusted()) return "光标自检：**没有辅助功能权限** ✗ ⇒ 点不动也打不了字 ✓"
            val before = lib.CGEventGetLocation(lib.CGEventCreate(null))
            if (before.x <= 0.0 && before.y <= 0.0) return ""
            val delta = 5.0
            val target = CGPoint().apply {
                x = if (before.x + delta < bounds.first) before.x + delta else before.x - delta
                y = before.y
            }
            val rc = lib.CGWarpMouseCursorPosition(target.x, target.y)
            Thread.sleep(40)
            val after = lib.CGEventGetLocation(lib.CGEventCreate(null))
            // ⚠️ 挪回去 ✓ —— 自检不该在用户屏幕上留痕 ✓。
            lib.CGWarpMouseCursorPosition(before.x, before.y)
            val moved = HostInput.injectionMoved(before.x, before.y, after.x, after.y, delta)
            "光标自检：(${before.x.toInt()},${before.y.toInt()})" +
                " → 期望 (${target.x.toInt()},${target.y.toInt()})" +
                " → 实测 (${after.x.toInt()},${after.y.toInt()})" +
                "（rc=$rc）→ " +
                if (moved) "**真能注入** ✓" else "**没动** ✗（点了也不会有反应）"
        } catch (e: Exception) {
            "" // 拿不到就别冒充 ✓
        }
    }

    fun injectionProbe(): String {
        val lib = cg ?: return "注入自二分：加载 CoreGraphics 失败 ✗"
        val (w, h) = screen ?: return "注入自二分：拿不到屏幕尺寸 ✗"
        fun cur(): CGPoint? = runCatching { lib.CGEventGetLocation(lib.CGEventCreate(null)) }.getOrNull()
        fun at(): String = cur()?.let { "(${it.x.toInt()},${it.y.toInt()})" } ?: "(读不到 ✗)"
        fun moved(tx: Double, ty: Double): String = cur()?.let {
            if (kotlin.math.abs(it.x - tx) <= 2 && kotlin.math.abs(it.y - ty) <= 2) "✓ 动了" else "✗ 没动"
        } ?: "✗ 读不到"
        val sb = StringBuilder()
        sb.append("── macOS 注入自二分 ──\n")
        sb.append("屏幕 ${w}x$h；trusted=${isTrusted()}\n")
        sb.append("起点：").append(at()).append("\n")

        // ── 先验证【结构体内存到底写对没有】✓✓ —— 这条能把两种成因彻底分开 ✓
        val chk = CGPoint.ByValue().also { it.x = 12.5; it.y = 34.5 }
        chk.write()
        val bx = chk.pointer.getDouble(0L); val by = chk.pointer.getDouble(8L)
        sb.append("V0 结构体内存：x=$bx y=$by → ")
            .append(if (bx == 12.5 && by == 34.5) "写对了 ✓ ⇒ 若事件仍为 null，锅在 ABI ✗\n"
                    else "**没写对** ✗ ⇒ 锅在 write/映射 ✗\n")

        // ── V1 对照：warp（两个 double ✓，已知可用 ✓）
        lib.CGWarpMouseCursorPosition(300.0, 300.0); Thread.sleep(120)
        val rc1 = lib.CGWarpMouseCursorPosition(320.0, 320.0); Thread.sleep(120)
        sb.append("V1 CGWarpMouseCursorPosition(320,320) rc=$rc1 → ").append(at()).append(' ').append(moved(320.0, 320.0)).append("\n")

        // ── V2 结构体造事件（当前产品用的写法 ✗）
        val pt = CGPoint().also { it.x = 340.0; it.y = 340.0 }
        val v2 = runCatching { mouseEvent(lib, kCGEventMouseMoved, pt, 0) }.getOrNull()
        sb.append("V2 CGEventCreateMouseEvent(结构体) → ").append(if (v2 == null) "**null** ✗" else "非 null ✓").append('\n')
        if (v2 != null) { post(lib, v2); Thread.sleep(150); sb.append("     post 后 ").append(at()).append(' ').append(moved(340.0, 340.0)).append("\n") }

        // ── V3 CGEventCreate(null)（无参 ✓ 已知可用 ✓）
        val v3 = runCatching { lib.CGEventCreate(null) }.getOrNull()
        sb.append("V3 CGEventCreate(null) → ").append(if (v3 == null) "null ✗" else "非 null ✓").append('\n')

        // ── V4 键盘事件（全标量 ✓ 已知可用 ✓）
        val v4 = runCatching { lib.CGEventCreateKeyboardEvent(null, 0x30.toShort(), true) }.getOrNull()
        sb.append("V4 CGEventCreateKeyboardEvent(标量) → ").append(if (v4 == null) "null ✗" else "非 null ✓").append('\n')
        if (v4 != null) { post(lib, v4); val d = runCatching { lib.CGEventCreateKeyboardEvent(null, 0x30.toShort(), false) }.getOrNull(); if (d != null) post(lib, d) }

        // ── V5 滚轮（全标量 ✓ 产品在用的另一条 ✓）
        val v5 = runCatching { lib.CGEventCreateScrollWheelEvent2(null, 1, 1, 3, 0, 0) }.getOrNull()
        sb.append("V5 CGEventCreateScrollWheelEvent2(标量) → ").append(if (v5 == null) "null ✗" else "非 null ✓").append('\n')

        // ── V6 ⭐ 用 V3 造出来的事件，标量设类型 + 结构体设坐标（绕开 CreateMouseEvent ✗）
        if (v3 != null) {
            val setType = runCatching { lib.CGEventSetType(v3, kCGEventMouseMoved); "调用了 ✓" }
                .getOrElse { "**这个符号不存在** ✗（${it::class.simpleName}）" }
            sb.append("V6a CGEventSetType → ").append(setType).append('\n')
            val loc = CGPoint.ByValue().also { it.x = 360.0; it.y = 360.0 }
            val setLoc = runCatching { loc.write(); lib.CGEventSetLocation(v3, loc); "调用了 ✓" }
                .getOrElse { "抛了 ✗（${it::class.simpleName}）" }
            sb.append("V6b CGEventSetLocation → ").append(setLoc).append('\n')
            post(lib, v3); Thread.sleep(150)
            sb.append("     post 后 ").append(at()).append(' ').append(moved(360.0, 360.0)).append("\n")
        }

        // ── V7 换一个 tap 发 V2 那个事件（若 V2 造出来了 ✓）
        if (v2 != null) {
            val p2 = CGPoint().also { it.x = 380.0; it.y = 380.0 }
            val e2 = runCatching { mouseEvent(lib, kCGEventMouseMoved, p2, 0) }.getOrNull()
            if (e2 != null) { runCatching { lib.CGEventPost(kCGSessionEventTap, e2); lib.CFRelease(e2) }; Thread.sleep(150) }
            sb.append("V7 用 kCGSessionEventTap 发 → ").append(at()).append(' ').append(moved(380.0, 380.0)).append("\n")
        }
        // ── V8 ⭐ **线程假设** ✓✓：启动时那次自检跑在"状态快照线程"上 ✗、拿到的却是 null ✗，
        //         而同一个进程里主线程的 V2 是好的 ✓ —— 所以把同一段代码**放到别的线程**再跑一次 ✓。
        //         通了 ⇒ 锅在"哪条线程"✓；一样好 ⇒ 线程无关 ✓（那再看时序 ✓）。
        val fromOther = java.util.concurrent.atomic.AtomicReference<String>("(没跑)")
        val t = Thread {
            val pt2 = CGPoint().also { it.x = 420.0; it.y = 420.0 }
            val e = runCatching { mouseEvent(lib, kCGEventMouseMoved, pt2, 0) }.getOrNull()
            fromOther.set(if (e == null) "**null** ✗（这条线程上造不出来 ✓）" else {
                post(lib, e); Thread.sleep(150)
                "非 null ✓ → " + at() + " " + moved(420.0, 420.0)
            })
        }
        t.isDaemon = true; t.start(); t.join(2000)
        sb.append("V8 在另一条线程上造同样的事件 → ").append(fromOther.get()).append('\n')

        // 收尾：挪回去一点 ✓
        lib.CGWarpMouseCursorPosition(600.0, 400.0)
        return sb.toString()
    }

    /** post 完就把事件释放掉 —— CoreGraphics 是 CF 引用计数，不释放会漏。 */
    /**
     * **造鼠标事件** ✓✓ —— 唯一正确姿势：**先把结构体写进本地内存，再调** ✓。
     *
     * 为什么非要这一句 `write()` ✗：JNA 的 `Structure.autoWrite` **默认是关的** ✗✓，
     * 而 `CGPoint` 是**按值**传的 ✓ → 不写的话，系统读到的是**未初始化内存** ✓
     *（实测：y 变成 0 ✗、或者事件直接造不出来 ✓）。这条是 2026-09-26 用两轮实测定下来的 ✓。
     */
    internal fun mouseEvent(lib: CoreGraphicsLib, type: Int, pt: CGPoint, button: Int): Pointer? {
        // ⭐⭐ **一个进程里的"第一次"会失败 —— 所以要重试** ✓✓
        //（2026-09-26 定案，全部是同一进程内的实测 ✓）：
        //   · 启动早期那次注入自检（进程里的**第一次**造鼠标事件）→ **返回 null** ✗
        //   · 几秒后，**同一段代码**在**主线程**上 → 非 null ✓、光标真的动了 ✓
        //   · **同一段代码**在**另一条线程**上 → 非 null ✓、光标真的动了 ✓（所以与线程无关 ✗）
        //   · 无参的 `CGEventCreate(null)` / 纯标量的键盘事件 / `CGWarpMouseCursorPosition`
        //     **第一次就好** ✓ → 只有"按值结构体造鼠标事件"这一条有"首次失败"的毛病 ✓
        // ⇒ 结论：**首次调用不可信，重试即可** ✓（这也解释了那个"假阴性"悬案 ✓）。
        repeat(4) { attempt ->
            val v = CGPoint.ByValue().also { it.x = pt.x; it.y = pt.y }
            v.write()                // ⭐ 显式写进本地内存 ✓（autoWrite 默认关 ✗）
            val e = lib.CGEventCreateMouseEvent(null, type, v, button)
            if (e != null) return e
            if (attempt < 3) Thread.sleep(50)
        }
        return null
    }

    internal fun post(lib: CoreGraphicsLib, event: Pointer?) {
        if (event == null) return
        try {
            lib.CGEventPost(kCGHIDEventTap, event)
        } finally {
            lib.CFRelease(event)
        }
    }

    companion object {
        /**
         * macOS「辅助功能」那一页的深链。
         *
         * 用深链而不是让用户自己点三层菜单：缺权限是**用户一定会撞到**的一步，
         * 而"找不到那个开关"就是这个功能最常见的死法。
         */
        /**
         * 具名按键 → **macOS 虚拟键码**（`kVK_*`）。纯函数，单独测。
         *
         * ⚠️ **认不出就返回 `null`，绝不返回 0**：macOS 的键码 `0` 是 `a` ——
         * 名字拼错时"往用户对话框里打一个 a"比"没反应"坏得多 ✗。
         *
         * 名字与Client客户端键条上那套（终端通道用的同一套）保持一致。
         */
        fun macKeyCode(name: String): Int? = when (name.uppercase()) {
            "ESC", "ESCAPE" -> 53
            "TAB" -> 48
            "ENTER", "RETURN" -> 36
            "SPACE" -> 49
            "BACKSPACE", "DELETE" -> 51        // macOS 的 Delete 键 = 退格
            "FORWARDDELETE" -> 117
            "UP" -> 126
            "DOWN" -> 125
            "LEFT" -> 123
            "RIGHT" -> 124
            "HOME" -> 115
            "END" -> 119
            "PAGEUP" -> 116
            "PAGEDOWN" -> 121
            "F1" -> 122
            "F2" -> 120
            "F3" -> 99
            "F4" -> 118
            "F5" -> 96
            "F6" -> 97
            "F7" -> 98
            "F8" -> 100
            "F9" -> 101
            "F10" -> 109
            "F11" -> 103
            "F12" -> 111
            // 字母与数字：**只有配上修饰键才有意义**（Ctrl+C、Cmd+W…）。
            //
            // 为什么现在才加：给 TUI 用的快捷键基本都在这一片 —— `Ctrl+C`（中断）、
            // `Ctrl+D`（EOF）、`Ctrl+Z`（挂起）、`Cmd+W`（关窗）✓。
            // 光按一个字母打不出字（打字走 `text` 那条 Unicode 路 ✓），
            // 所以这些键**离开修饰键没用** —— 但配上就是真快捷键 ✓。
            //
            // 数值是 macOS 的 ANSI 虚拟键码（**不是按字母表顺序** —— 由键盘物理排布决定 ✗）：
            "A" -> 0; "S" -> 1; "D" -> 2; "F" -> 3; "H" -> 4; "G" -> 5; "Z" -> 6; "X" -> 7
            "C" -> 8; "V" -> 9; "B" -> 11; "Q" -> 12; "W" -> 13; "E" -> 14; "R" -> 15
            "Y" -> 16; "T" -> 17; "O" -> 31; "U" -> 32; "I" -> 34; "P" -> 35; "L" -> 37
            "J" -> 38; "K" -> 40; "N" -> 45; "M" -> 46
            // 数字键（顶排）：同上，也不是顺序的
            "1" -> 18; "2" -> 19; "3" -> 20; "4" -> 21; "5" -> 23
            "6" -> 22; "7" -> 26; "8" -> 28; "9" -> 25; "0" -> 29
            else -> null
        }

        const val ACCESSIBILITY_SETTINGS_URL =
            "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility"

        /**
         * 归一化坐标 → 屏幕点。**纯函数，单独测**。
         *
         * 这里最容易出的错是**边界**：Client客户端在屏幕最右边点一下，
         * 归一化值可能是 `1.0`，乘上宽度得到 `w` —— 那是屏幕**外面**一像素，
         * 点不到任何东西。所以右/下边界要夹到 `w-1` / `h-1`。
         *
         * 越界一律夹住**不抛**：Client客户端有点小偏差（甚至手滑传个 1.2）
         * 不该让整条连接出错，顶多点到边缘。
         */
        fun mapNormalized(nx: Double, ny: Double, width: Int, height: Int): Pair<Double, Double> {
            val x = (nx.coerceIn(0.0, 1.0) * width).coerceIn(0.0, (width - 1).toDouble())
            val y = (ny.coerceIn(0.0, 1.0) * height).coerceIn(0.0, (height - 1).toDouble())
            return x to y
        }
    }

    /** 排障用：把当前状态串成一行，启动时打出来。 */
    fun diagnostics(): String =
        "click=${click.available}(${click.reason}) text=${text.available} " +
            "trusted=${isTrusted()} screen=${screen?.let { "${it.first}x${it.second}" } ?: "无"}"
}
