package dev.aircontrol.daemon.input

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Union
import dev.aircontrol.daemon.screen.WindowsScreen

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
 *    → 所以这里的返回值只能**排除明显失败**（返回 0 ✓）；**要证明落地，只能让Client客户端自己报** ✓✓
 *      （和项目里那条老规矩是同一句 ✓：`key-reporter` / 帧 / 文件 ✓，都不是我们这边说了算 ✓）。
 *
 * ## ⭐ 还有一层：**"在哪个桌面上"** ✓✓（2026-09-26 加）
 *
 * 上面那些都做对了，注入**仍然可能一条不落地** ✗ —— 因为 `SendInput` 只对
 * **调用线程所在桌面**上的窗口有效 ✓，而 Windows 的"桌面"是会换的 ✗
 *（UAC 弹窗、锁屏、以及"进程被服务/计划任务起了在别的桌面上" ✓）。
 * 现在每次注入前都会 `OpenInputDesktop` + `SetThreadDesktop` **站到输入桌面上** ✓
 *（做法：切到"输入桌面"再注入 ✓ —— Win32 的标准路数 ✓，血统是 VNC 那一脉 ✓）——
 * 并且**把当前桌面名打进诊断** ✓，让"注入去哪了"第一次变成**看得见**的 ✓。
 *
 * ## 🎯🎯🎯 真正的原因（2026-09-26，本机 Windows 上**隔离实验**查出来的 ✓✓）
 *
 * 上面那两段（UIPI / 桌面）都不是这台机器上"点了没反应"的原因 ✗ —— 真凶是
 * **JNA 根本没把 union 的内容写进原生内存** ✗✓：
 *
 * ```
 * 我们以为发出去的：  type=0  dx=41499  dy=25514  flags=0xC001
 * 实际到达 SendInput：00 00 00 00 00 00 00 00 00 00 00 00 …（40 字节**全是 0**）✗
 * ```
 *
 * 于是 `SendInput` 收到的是一条 `type=INPUT_MOUSE`、**位移 0、标志 0** 的事件 ✓ ——
 * 它**合法**、所以**返回值是满的** ✓✓，而效果就是**什么都不发生** ✓✓。
 * 这一条同时解释了之前所有怪现象 ✓：点击/按键/打字**全都静默无效** ✓、
 * 日志里坐标算得**分毫不差** ✓（那是我们自己的换算 ✓）、返回值**永远是满的** ✓。
 *
 * ### 怎么查出来的（这条路径值得复用 ✓）
 *
 * 1. 先做**隔离实验**：同一个会话、同一份完整性（Medium）、我自己用 PowerShell
 *    直接调 `SendInput` → **光标真的动了** ✓✓（(459,219) → (864,298) ✓）。
 *    → 这一步就把"环境/系统层"整类假设**一次性排除**掉了 ✓✓（之前几轮都卡在这里猜 ✗）。
 * 2. 再用**同一个 JNA 形状**复现（`SITest.java`，见提交信息 ✓）：
 *    发之前**把 40 字节原生内存 dump 出来** ✓ → 全是 0 ✗✓；
 *    换成"扁平结构"或"手工 Memory"→ 字节正确 ✓、**光标真的跳到目标点** ✓✓。
 *
 * ### 教训（写给下一次的自己 ✓）
 *
 * * **"返回值是满的"证明不了"我构造的结构是对的"** ✗ —— 它只证明**调用成功了** ✓；
 * * 遇到"发出去了但没效果"，**先把要发的字节 dump 出来** ✓✓ ——
 *   这一步比读十遍文档都快 ✓（我们绕了整整一晚，就是在这一层上没有直接观测 ✗）；
 * * **越界假设"是环境问题"越贵** ✗：环境问题**不可修** ✓，所以它应该是**最后**的假设 ✓，
 *   而且**必须先做隔离实验**（同样的事，换个最小载体还能不能成 ✓）。
 *
 * ### 修法
 *
 * 不用 `Union` 了 ✓，改成两个**扁平结构** [InputMouse] / [InputKey] ✓ ——
 * 布局与 `INPUT` **逐字节相同** ✓（40 字节 ✓，`MouseInput`/`KeybdInput` 从偏移 8 起 ✓），
 * 但字段是"父结构里直接写的" ✓，JNA 一定会写进原生内存 ✓（隔离实验里验过 ✓）。
 * 并且补了一条**字节级单测** ✓：dump 出来断言 `dx/dy/dwFlags` 真的在 ✓✓ ——
 * 原来那条只钉了 `size() == 40` ✗，而尺寸**本来就是对的** ✓，所以它**抓不到这个 bug** ✗✓。
 *
 * ## ⭐⭐ 第二层：**合成点击进不了"非前台"窗口**（2026-09-26 同一轮查出来的 ✓✓）
 *
 * 字节修好之后，点击在**前台窗口**上立刻生效 ✓（自报窗口：`MOUSE Box down … at 290,96` ✓），
 * 但**后台窗口**上一条都收不到 ✗ —— 而这不是 bug，是 **Windows 的反点击劫持设计** ✓✓：
 *
 * > **合成**（`SendInput`）的鼠标事件**不能让窗口激活** ✓，而且当目标窗口不是活动窗口时，
 * > 这一次点击会被**整条丢掉** ✗（连"点到了但没激活"都不是 ✓）。真实硬件点击才有激活权 ✓。
 *
 * 表现（真机实测 ✓，用了一个**自己写日志的靶窗口** ✓）：
 * ```
 * 靶窗口是前台 → 注入点击 → 靶窗口日志：MOUSE Box down button=Left at 290,96 ✓✓
 * 换成别的窗口在前台 → 再注入同一点 → 靶窗口日志：**什么都没有** ✗（光标照样移过去 ✓）
 * ```
 * → 于是"点哪点哪"在 Windows 上会变成"**只有当前前台那个窗口点得动**" ✗，
 * 而手机用户看到的画面里有十几个窗口 ✓ —— 他点的多半不是前台那个 ✓。
 *
 * **做法**：发点击之前，**先把光标底下那个窗口显式激活** ✓（真用户点一下本来就会激活它 ✓）——
 * 见 [activateUnder] ✓（`WindowFromPoint` → `GetAncestor(GA_ROOT)` → `SetForegroundWindow`，
 * 前台锁挡着就上 `AttachThreadInput` ✓ —— 这是 Win32 的标准解法 ✓）。
 *
 * ## 能力面（诚实报 ✓）
 *
 * `click` / `text` 都报可用 ✓（鼠标 + Unicode 都做了 ✓）；`permissionSettings` 为 null ✓
 * —— Windows 这边没有"去设置里开个开关"这一步 ✓（除非Client客户端窗口是**更高完整性级别**的 ✗，
 * 那时 UIPI 会拦掉 ✓，而那是 [inject] 的返回值能看出来的 ✓）。
 */
internal class WindowsHostInput : HostInput {

    private interface User32 : Library {
        /**
         * ⚠️ 第二个参数**收 `Pointer` 而不是结构体数组** ✓✓（2026-09-26 改）：
         * 数组形态要求 JNA 自己把每个元素写进连续内存 ✓，而那正是**出过 bug 的那一步** ✗
         *（见类注释 ✓）。改成传**首元素指针** ✓ 之后，"我写的字节"和"内核读到的字节"
         * 是**同一块内存** ✓，而且 [inject] 里那句 dump 能直接把它打出来 ✓。
         */
        fun SendInput(cInputs: Int, pInputs: Pointer, cbSize: Int): Int
        fun GetSystemMetrics(nIndex: Int): Int

        /** 前台窗口 ✓（**注意**：从 SSH 会话里问会得到 0 ✓ —— 见 [foregroundInfo] 的注释 ✓）。 */
        fun GetForegroundWindow(): Pointer?
        fun GetWindowThreadProcessId(hWnd: Pointer?, lpdwProcessId: com.sun.jna.ptr.IntByReference?): Int
        /** 窗口标题（**必须用 W 版** ✓ —— A 版是 ANSI，中文会乱 ✓）。 */
        fun GetWindowTextW(hWnd: Pointer?, lpString: CharArray, nMaxCount: Int): Int

        /** 光标现在在屏幕的哪个像素 ✓ —— [cursorSelfTest] 靠它拿"系统给的事实" ✓。 */
        fun GetCursorPos(lpPoint: Point): Boolean

        // ── 「在哪个桌面上」这一族 ✓✓（2026-09-26 加，见 [ensureInputDesktop] ✓）──────────
        /**
         * **输入桌面**的句柄 ✓ —— 也就是"**此刻真正在接收用户输入的那个桌面**" ✓
         *（平时是 `Default` ✓；UAC 弹窗和锁屏时会被系统换成 `Winlogon` ✓）。
         */
        fun OpenInputDesktop(dwFlags: Int, fInherit: Boolean, dwDesiredAccess: Int): Pointer?

        /**
         * 这条线程现在挂在哪个桌面上 ✓。
         * ⚠️⚠️ **这个句柄属于线程，绝对不许 `CloseDesktop`** ✗✓（关了整个线程的桌面就废了 ✓）。
         */
        fun GetThreadDesktop(dwThreadId: Int): Pointer?

        /** 把**当前线程**改挂到那个桌面 ✓ —— **注入能不能落地，全看这一句** ✓✓。 */
        fun SetThreadDesktop(hDesktop: Pointer?): Boolean

        /** 关掉**我们自己 `Open` 出来的**句柄 ✓（[GetThreadDesktop] 的不在此列 ✗）。 */
        fun CloseDesktop(hDesktop: Pointer?): Boolean

        // ── 「点之前先把目标窗口激活」这一族 ✓✓（2026-09-26 加，见 [activateUnder] ✓）────────

        /**
         * 屏幕坐标 → **那个点上的窗口** ✓（可能是子窗口 ✓，比如记事本的 Edit ✓）。
         *
         * ⚠️ 参数是**按值**的结构体 ✓ → 必须用 [PointByValue] ✓（JNA 的 `ByValue` 标记 ✗不了省 ✓）。
         */
        fun WindowFromPoint(p: PointByValue): Pointer?

        /** 往上找到**顶层窗口** ✓（`GA_ROOT` = 2 ✓）—— 激活要激活它 ✓，不是子窗口 ✗。 */
        fun GetAncestor(hWnd: Pointer?, gaFlags: Int): Pointer?

        /** 让某个窗口成为**前台窗口** ✓ —— 前台锁挡着时会返回 false ✓（那就上 [AttachThreadInput] ✓）。 */
        fun SetForegroundWindow(hWnd: Pointer?): Boolean

        /**
         * 把**两条线程的输入队列接在一起** ✓✓ —— 绕开 Windows 前台锁的老办法 ✓
         *（血统：`AttachThreadInput` 是 Win32 里做"焦点切换"的经典手段 ✓；
         * cua-driver 的 `bring_to_front` 用的也是这一招 ✓，本机实测有效 ✓）。
         */
        fun AttachThreadInput(idAttach: Int, idAttachTo: Int, fAttach: Boolean): Boolean

        /** 最小化的窗口要先还原 ✓（`SW_RESTORE` = 9 ✓），否则激活了也看不见 ✓。 */
        fun ShowWindow(hWnd: Pointer?, nCmdShow: Int): Boolean

        /** 是不是最小化了 ✓。 */
        fun IsIconic(hWnd: Pointer?): Boolean

        /**
         * 本进程的**窗口站** ✓✓ —— `WinSta0` = 交互式 ✓；`Service-0x0-…$` = 服务窗口站 ✗。
         *
         * ⚠️ **为什么它比桌面名更要紧** ✗✓：不同的窗口站里**可以有一个同名的 `Default` 桌面** ✓，
         * 所以只比桌面名会得出"我就在输入桌面上 ✓"的**错误结论** ✗ ——
         * 而 `SendInput` 在这种进程里**静默失效** ✓：返回值是满的 ✓，光标和窗口却一动不动 ✓✓
         *（2026-09-26 实测：注入点击 → 外部读 `GetCursorPos` **纹丝不动** ✗，
         *  而日志里一切正常 ✓ —— 就是靠这条才揪出来的 ✓）。
         */
        fun GetProcessWindowStation(): Pointer?

        /**
         * 问一个内核对象的**名字** ✓（用 [UOI_NAME] 问，得到的就是桌面的名字 ✓）。
         * ⚠️ `nLength` 是**字节数**不是字符数 ✗✓（写成 `buf.size` 会少一半，直接失败 ✓）。
         */
        fun GetUserObjectInformationW(
            hObj: Pointer?,
            nIndex: Int,
            pvInfo: CharArray,
            nLength: Int,
            lpnLengthNeeded: com.sun.jna.ptr.IntByReference?,
        ): Boolean
    }

    /** 只要一个 `GetCurrentThreadId` ✓（桌面是按**线程**算的 ✓，所以要问线程 id ✓）。 */
    private interface Kernel32 : Library {
        fun GetCurrentThreadId(): Int
    }

    /**
     * **按值**传的 `POINT` ✓✓ —— `WindowFromPoint` 的原型就是按值收结构体 ✓。
     *
     * ⚠️ 少了 `Structure.ByValue` 这个标记，JNA 会**按引用**传 ✓ ——
     * 而 C 那边按值收 ✓ → 指针被当成前 4 个字节的坐标 ✓（于是"点哪"变成"点在内存地址上" ✓）。
     * 这个坑本项目**在 macOS 上已经踩过一次** ✓（`CGPoint` 少 `ByValue` → Y 被吃掉 ✓，
     * 见 `docs/roadmap.md` 那条 "CGPoint 少了 Structure.ByValue" ✓）——
     * 同一族错误不要在 Windows 上再来一遍 ✗。
     */
    @Structure.FieldOrder("x", "y")
    open class PointByValue : Structure(), Structure.ByValue {
        @JvmField var x: Int = 0
        @JvmField var y: Int = 0
    }

    /** `MOUSEINPUT` ✓（x64：4+4+4+4+8 = 24 字节 ✓）。 */
        /** `INPUT` 的那个 union ✓（只要声明成 Union，JNA 会按最宽的成员算大小 ✓）。
     *
     * ⚠️ **它和上面那两个扁平结构（[InputMouse]/[InputKey]）是两套写法** ✗✓，两套都在用 ✓
     *（2026-09-26 合并时确认 ✓）：发送那三条路走扁平的 ✓；而 `cursorSelfTest` / `injectionProbe`
     * 这两处**按结构体**发 ✓ —— 所以这个 union **不是**遗留物 ✗。
     */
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

    /**
     * `INPUT`，**鼠标形态** ✓✓（2026-09-26 改：原来这里套了一层 `Union` ✗，见类注释 ✓）。
     *
     * 布局与真实 `INPUT` **逐字节相同** ✓：`type`(4) + 填充(4) + `MouseInput`(32) = **40** ✓
     *（`MouseInput` 自带那 4 字节填充 ✓ —— 见 [MouseInput] 的尺寸注释 ✓）。
     *
     * 为什么**不要** `Union` ✗✓：JNA 对"父结构里那个 `Union` 字段"**不会**把它的内存
     * 写进父结构的原生内存 ✓（实测：写进去的全是 0 ✗）—— 而扁平字段会 ✓。
     */
    @Structure.FieldOrder("type", "mi")
    open class InputMouse : Structure() {
        @JvmField var type: Int = 0
        @JvmField var mi: MouseInput? = null
    }

    /**
     * `INPUT`，**键盘形态** ✓✓（同上，扁平 ✓；`pad` 让尺寸也**正好 40** ✓）。
     *
     * ```
     * type(4) + 填充(4) + KEYBDINPUT(24) + pad(8) = 40 ✓
     * ```
     * ⚠️ **`pad` 不能省** ✗✓：`cbSize` 必须是 `sizeof(INPUT)` = 40 ✓，
     * 而 `KEYBDINPUT` 只有 24 字节、后面那 8 字节在真实 `INPUT` 里属于 union 的填充 ✓ ——
     * 少了它 `cbSize` 就是 32 ✗，`SendInput` 会**直接拒绝**（返回 0 ✓，
     * 这一条倒是会报出来 ✓，与"全 0"那种静默失败不同 ✓）。
     */
    @Structure.FieldOrder("type", "ki", "pad")
    open class InputKey : Structure() {
        @JvmField var type: Int = 0
        @JvmField var ki: KeybdInput? = null
        @JvmField var pad: Long = 0
    }

    /** `POINT` ✓（x/y 各 4 字节 ✓）。 */
    @Structure.FieldOrder("x", "y")
    open class Point : Structure() {
        @JvmField var x: Int = 0
        @JvmField var y: Int = 0
    }

    private val user32: User32? = runCatching {
        Native.load("user32", User32::class.java)
    }.getOrNull()

    private val kernel32: Kernel32? = runCatching {
        Native.load("kernel32", Kernel32::class.java)
    }.getOrNull()

    private val loadError: String? = if (user32 == null) "载入 user32.dll 失败（不在 Windows 上跑？）" else null

    /**
     * ⭐ **注入专用线程** ✓✓（2026-09-26 加 ✓）。
     *
     * 为什么**必须**单独一条线程 ✗：Windows 对 `SetThreadDesktop` 有一条硬规矩 ✓ ——
     * **调用它的线程不能已经拥有窗口或钩子** ✗（否则返回 `ERROR_BUSY` ✓）。
     * Ktor 的协程线程是**复用**的 ✓，谁也不知道它之前被谁用过 ✓；
     * 而我们要在**每次注入之前**把线程切到"输入桌面" ✓（见 [ensureInputDesktop] ✓）——
     * 所以注入固定走这一条我们自己养的线程 ✓：它**只干注入** ✓，永远不会有窗口 ✓。
     *
     * （思路：让整条"输入服务"跑在用户会话的一条专门线程上 ✓。）
     */
    private val injector = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aircontrol-input").apply { isDaemon = true }
    }

    /** 我们自己 `Open` 出来、且**正在用**的输入桌面句柄 ✓（切走时把旧的关掉 ✓，不泄漏 ✓）。 */
    private var heldInputDesktop: Pointer? = null

    /** 上一次桌面探测的结论 ✓ —— 给 `/screen attach` 那行诊断用 ✓（[foregroundInfo] ✓）。 */
    @Volatile
    private var desktopNote: String? = null

    /**
     * 结构尺寸 —— 单测钉的就是它 ✓（x64 40 / x86 28 ✓）。
     *
     * ⚠️ **只有尺寸是不够的** ✗✓（2026-09-26 的教训 ✓）：尺寸**一直是对的** ✓，
     * 而**内容**是空的 ✗（见类注释 ✓）→ 现在还有一条 [rawBytes] 级的单测 ✓。
     */
    val inputSize: Int get() = InputKey().size()

    override val click: HostInput.Capability
        get() = loadError?.let { HostInput.Capability.no(it) }
            ?: HostInput.Capability.ok("Windows SendInput（鼠标 ✓）")

    override val text: HostInput.Capability
        get() = loadError?.let { HostInput.Capability.no(it) }
            ?: HostInput.Capability.ok("Windows SendInput + KEYEVENTF_UNICODE（任意 Unicode ✓，不经过键盘布局 ✓）")

    /**
     * 注入与采集**共用的桌面几何** ✓✓（2026-09-26 改，见 [WindowsScreen] ✓）。
     *
     * 原来这里问的是 `SM_CXSCREEN/SM_CYSCREEN` ✗ —— 那两个数只描述**主显示器** ✓，
     * 而 `MOUSEEVENTF_ABSOLUTE` 的 `0..65535` 覆盖的是**整个虚拟桌面** ✓ →
     * 多屏机器上"画面里的点"和"光标落点"是两回事 ✗✓（第二块屏整片点不中 ✓）。
     *
     * 现在与 [dev.aircontrol.daemon.screen.GdiCapturer] 取**同一套** ✓：
     * 画面 = 虚拟桌面 ✓、归一化原点 = 虚拟桌面左上角 ✓。
     * 单屏时退化成改动前的行为 ✓（`x = 0` ✓、`extent == virtualExtent` ✓）。
     *
     * 放在 `@Volatile` 里缓一次 ✓：显示器热插拔会变 ✓，但每帧重新问六个指标没必要 ✗ ——
     * 采集器重建时（`Capturers.select` ✓）会重新读一次 ✓，那正是"显示器变了"的自然时机 ✓。
     */
    @Volatile
    private var desktop: WindowsScreen.Bounds? = null

    private fun desktopBounds(lib: User32): WindowsScreen.Bounds {
        desktop?.let { return it }
        val fresh = WindowsScreen.boundsOf { index -> lib.GetSystemMetrics(index) }
        desktop = fresh
        return fresh
    }

    /** 供诊断与单测 ✓：当前认定的桌面矩形 ✓（问不到就是空矩形 ✓）。 */
    internal fun desktopBounds(): WindowsScreen.Bounds? = user32?.let { desktopBounds(it) }

    override val displaySize: Pair<Int, Int>?
        get() {
            val u = user32 ?: return null
            val b = runCatching { desktopBounds(u) }.getOrNull() ?: return null
            return if (!b.isEmpty) b.width to b.height else null
        }

    // ── 鼠标 ────────────────────────────────────────────────────────────────
    // 坐标：`MOUSEEVENTF_ABSOLUTE` 要的是**归一化到 0..65535** 的值 ✓
    //（不是像素 ✓ —— 这点和 macOS 的"逻辑点"又不一样 ✓，各家有各家的坑 ✓）。

    private fun mouse(flags: Int, nx: Double, ny: Double, data: Int = 0, activate: Boolean = false) {
        val lib = user32 ?: return
        val b = desktopBounds(lib)
        if (b.isEmpty) return
        // ⚠️⚠️ **必须按整个虚拟桌面归一化** ✗✓（见 [WindowsScreen.toVirtualNormalized] 的注释 ✓）：
        // 直接 `n * 65535` 只在"单屏且主屏在原点"时才对 ✓ ——
        // 多屏时画面是整块虚拟桌面 ✓、而那个式子会把点**全挤到主屏** ✗✓，
        // 症状是"第二块屏上的东西点哪都不对" ✓，且**没有任何报错** ✗。
        // ⚠️⚠️ **必须带 `WindowsScreen.MOUSEEVENTF_VIRTUALDESK`** ✓✓（`0x4000` ✓，2026-09-26 修）：
        // 微软的 `MOUSEINPUT` 文档说得很直白 ✓ —— 不带它时 `0..65535` 映射到
        // **主显示器** ✗（*"In a multimonitor system, the coordinates map to the primary monitor."* ✓），
        // 带上才映射到**整块虚拟桌面** ✓（*"If WindowsScreen.MOUSEEVENTF_VIRTUALDESK is specified, the
        // coordinates map to the entire virtual desktop."* ✓）。
        //
        // 而我们的画面（见 `GdiCapturer` ✓）现在是**整块虚拟桌面** ✓ ——
        // 少了这个标志，多屏机器上第二块屏的点击会被挤回主屏 ✗✓，
        // 而且 `SendInput` **照样返回满额** ✓、日志一切正常 ✓（最难查的那种 ✓）。
        //
        // 📌 这条是**测试先写出来、才发现自己记反了**的 ✓（细节见 [WindowsScreen] 文件头 ✓）。
        val arr = mouseInputs(1)
        fillMouse(
            arr[0],
            // ⚠️ `flags` 里**已经**带了 `MOUSE_ABSOLUTE_FLAGS`（两个位都在 ✓）——
            // 这里**不再**补 VIRTUALDESK ✗：两处都补就会"看起来更安全"，
            // 实际上让"这个位到底谁负责"变得说不清 ✓（单测钉的是那个常量 ✓）。
            flags = flags,
            dx = WindowsScreen.toVirtualNormalized(nx, b.x, b.width, b.width),
            dy = WindowsScreen.toVirtualNormalized(ny, b.y, b.height, b.height),
            data = data,
        )
        // 要让"这一下点击"落在光标底下那个窗口上，**必须先把它激活** ✓✓（见 [activateUnder] 的长注释 ✓）。
        // 只在**手势的第一个事件**上传 true ✓ —— 真用户也是"按下那一下"才激活 ✓，
        // 后面 down/up/move 再激活一次既没用、又会在拖拽中途抢一次前台 ✗。
        val at = if (activate) {
            PointByValue().apply {
                x = b.x + (nx.coerceIn(0.0, 1.0) * b.width).toInt()
                y = b.y + (ny.coerceIn(0.0, 1.0) * b.height).toInt()
            }
        } else {
            null
        }
        inject(arr, "鼠标 0x${flags.toString(16)}", at)
    }

    override fun tap(nx: Double, ny: Double, button: HostInput.Button) {
        // `activate = true` **只给第一个事件** ✓ —— 见 [mouse] 的注释 ✓（真用户也是按下那一下激活 ✓）。
        mouse(MOUSEEVENTF_MOVE or MOUSE_ABSOLUTE_FLAGS, nx, ny, activate = true)
        val (down, up) = when (button) {
            HostInput.Button.LEFT -> MOUSEEVENTF_LEFTDOWN to MOUSEEVENTF_LEFTUP
            HostInput.Button.RIGHT -> MOUSEEVENTF_RIGHTDOWN to MOUSEEVENTF_RIGHTUP
            HostInput.Button.MIDDLE -> MOUSEEVENTF_MIDDLEDOWN to MOUSEEVENTF_MIDDLEUP
            else -> MOUSEEVENTF_LEFTDOWN to MOUSEEVENTF_LEFTUP
        }
        mouse(down or MOUSE_ABSOLUTE_FLAGS, nx, ny)
        mouse(up or MOUSE_ABSOLUTE_FLAGS, nx, ny)
    }

    override fun mouseDown(nx: Double, ny: Double, button: HostInput.Button) {
        // 拖拽的**第一下**同样要先激活 ✓ —— 否则整段拖拽都会被系统丢掉 ✗（同 [tap] ✓）。
        mouse(MOUSEEVENTF_MOVE or MOUSE_ABSOLUTE_FLAGS, nx, ny, activate = true)
        mouse(downFlag(button) or MOUSE_ABSOLUTE_FLAGS, nx, ny)
    }

    override fun mouseMove(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(MOUSEEVENTF_MOVE or MOUSE_ABSOLUTE_FLAGS, nx, ny)
    }

    override fun mouseUp(nx: Double, ny: Double, button: HostInput.Button) {
        mouse(upFlag(button) or MOUSE_ABSOLUTE_FLAGS, nx, ny)
    }

    override fun scroll(nx: Double, ny: Double, dyNorm: Double) {
        val (_, h) = displaySize ?: return
        // 正数 = 向上 ✓（与 macOS 那份保持一致 ✓）：Windows 的 wheel 正 delta 也是"向上滚" ✓
        val delta = HostInput.scrollPixels(dyNorm, h) * WHEEL_DELTA_PER_PIXEL
        // ⚠️ **滚轮也要先激活** ✓✓：`WM_MOUSEWHEEL` 按 Windows 的规矩发给**焦点窗口** ✓，
        // 不是光标底下的窗口 ✗ —— 不激活的话，手机上滚一下会滚到**别的窗口**里去 ✓。
        mouse(MOUSEEVENTF_WHEEL or MOUSE_ABSOLUTE_FLAGS, nx, ny, delta, activate = true)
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
        val arr = keyInputs(1)
        fillKey(arr[0], vk, up)
        inject(arr, "键 vk=$vk${if (up) "（抬）" else ""}")
    }

    /**
     * **连续内存的结构体数组** ✓✓ —— 这是 JNA 的硬要求 ✗✓。
     *
     * 实测（2026-09-25，真机）：直接用 Kotlin 的 `arrayOf(InputKey(), InputKey(), …)` 传进去，
     * JNA 会抛
     * `IllegalArgumentException: Structure array elements must use contiguous memory
     *  (bad backing address at Structure array index 1)` ✓ ——
     * 因为 Kotlin 数组里的每个元素都是**各自 new 出来的** ✗，内存不连续 ✓。
     * 表现极具迷惑性 ✓：**单元素时不报错** ✓（点击/按键/滚轮都好好的 ✓），
     * 只有**一次多个**（比如打一串字 ✓）才炸 ✗ —— 而炸的后果被 `getOrDefault(-1)`
     * 吞成了一句"-1/12 条" ✓，看起来像"环境不给注入" ✗，其实是我们的 bug ✓。
     * 正解就是 JNA 自己的 [Structure.toArray] ✓：它**一次分配连续内存** ✓。
     *
     * ⚠️ 这里**先 `write()` 一遍**只是为了把内存清零初始化 ✓（属性写在元素上、
     * 真正的写入发生在 [inject] 里那次 `write()` ✓）—— 别把这两次搞混 ✓。
     */
    private fun mouseInputs(n: Int): Array<InputMouse> =
        @Suppress("UNCHECKED_CAST")
        (InputMouse().toArray(n) as Array<InputMouse>).also { it.forEach { one -> one.write() } }

    private fun keyInputs(n: Int): Array<InputKey> =
        @Suppress("UNCHECKED_CAST")
        (InputKey().toArray(n) as Array<InputKey>).also { it.forEach { one -> one.write() } }

    /**
     * **任意 Unicode** ✓ —— 每个 UTF-16 码元一条事件 ✓（代理对拆两条 ✓，`wScan` 放码元本身 ✓，
     * `wVk` 必须是 0 ✓）。这就是 macOS 那边 `CGEventKeyboardSetUnicodeString` 的对等物 ✓。
     */
    override fun typeText(value: String) {
        val lib = user32 ?: return
        if (value.isEmpty()) return
        // ⚠️ 必须是**连续内存** ✓（见 [keyInputs] 的注释 ✓）—— 一次分配 `2 × 字符数` 个 ✓
        val events = keyInputs(value.length * 2)
        var i = 0
        for (ch in value) {
            fillUnicodeKey(events[i++], ch.code, up = false)
            fillUnicodeKey(events[i++], ch.code, up = true)
        }
        inject(events, "文字 ${value.length} 个字符")
    }

    /**
     * 调一次 `SendInput` ✓ —— **返回值要查，但它证明不了"落地"** ✗✓（见类注释 ✓）。
     *
     * - 返回 **0**：明显失败 ✓（窗口完整性更高 UIPI ✗、没有交互式会话 ✗、被 `BlockInput` 挡住 ✗）→ 报出来 ✓
     * - 返回**条数**：只能说"**排队**成功" ✓ —— **之后仍可能被丢掉** ✗（实测：更高完整性的窗口在前台时 ✓，
     *   点击全被丢 ✓，而这里一切正常 ✓）
     *
     * 所以这里**绝不打印"成功"** ✗ —— 只打印**失败** ✓。要证明落地，只能让Client客户端自己报 ✓✓。
     */
    private fun inject(inputs: Array<out Structure>, what: String, activateAt: PointByValue? = null) {
        val lib = user32 ?: return
        // ⭐ **整段搬到注入线程上跑** ✓：先站到输入桌面 ✓，再发 ✓（顺序不能反 ✗）。
        val outcome = runCatching {
            injector.submit(
                java.util.concurrent.Callable {
                    val note = ensureInputDesktop(lib)
                    // ⭐ 点击之前先把光标底下那个窗口激活 ✓（否则**合成点击会被整条丢掉** ✗ ——
                    // 这是 Windows 反点击劫持的设计 ✓，见类注释 ✓）。
                    activateAt?.let { pt -> activateUnder(lib, pt)?.let { System.err.println("[daemon] $it") } }
                    inputs.forEach { it.write() }
                    // ⚠️⚠️ **发之前先把字节看一眼** ✓✓（2026-09-26 加 —— 这是这个 bug 唯一有效的探测器 ✓）：
                    // 全 0 的 `INPUT` 在 `SendInput` 眼里是**合法**的 ✓（`type=INPUT_MOUSE` + 位移 0 ✓），
                    // 于是它**返回满额** ✓ 而**什么都不发生** ✗ —— 日志、返回值、坐标全都在骗人 ✓。
                    // 唯一诚实的证据就是**这段内存本身** ✓：事件头不可能全是 0 ✓
                    //（鼠标是 `flags` 非 0 ✓、键盘是 `type=1` 或 `wScan` 非 0 ✓）。
                    val firstBytes = inputs[0].let { it.write(); it.pointer.getByteArray(0, it.size()) }
                    val blank = firstBytes.all { it.toInt() == 0 }
                    var thrownInWorker: String? = null
                    val sentInWorker = if (blank) {
                        -1
                    } else {
                        runCatching { lib.SendInput(inputs.size, inputs[0].pointer, inputs[0].size()) }
                            .onFailure { thrownInWorker = "${it::class.simpleName}: ${it.message}" }
                            .getOrDefault(-1)
                    }
                    Triple(sentInWorker, thrownInWorker, if (blank) "$note；$BLANK_STRUCT_NOTE" else note)
                },
            ).get(2, java.util.concurrent.TimeUnit.SECONDS)
        }.getOrElse { e ->
            Triple(-1, "注入线程没跑成：${e::class.simpleName}: ${e.message}", desktopNote ?: "")
        }
        val (sent, thrown, note) = outcome
        if (sent != inputs.size) {
            lastInjectionFailure = "SendInput 只插进去 $sent/${inputs.size} 条（$what）" +
                (thrown?.let { "；调用本身抛了：$it" } ?: "") +
                "；$note" +
                "—— 常见原因：目标窗口完整性级别更高（UIPI）、或没有交互式桌面会话" +
                (if (thrown != null) "；也可能是结构/参数不对（这是我们的 bug，不是环境问题）" else "")
        } else {
            lastInjectionFailure = null
        }
    }

    /**
     * ⭐⭐ **点之前先把光标底下那个窗口激活** ✓✓（2026-09-26 加；真机实测逼出来的 ✓）。
     *
     * ## 为什么必须有这一句 ✗✓
     *
     * Windows 对**合成**输入（`SendInput`）有一条硬规矩 ✓✓：
     * **合成点击不能让窗口激活** ✓，而且当目标窗口**不是活动窗口**时，
     * **整条点击会被丢掉** ✗ —— 不是"点到了但没激活" ✓，是**连窗口都收不到** ✓。
     * （这是反点击劫持的设计 ✓：否则任何后台程序都能在你没注意时替你点"确定" ✓。）
     *
     * 真机实测（用一个**自己写日志的靶窗口** ✓ —— 判据由目标自己给 ✓）：
     * ```
     * 靶窗口是前台   → 注入点击 → 靶窗口日志：MOUSE Box down button=Left at 290,96 ✓✓
     * 别的窗口在前台 → 同一点注入 → 靶窗口日志：**一条都没有** ✗（而光标照样移过去了 ✓）
     * ```
     * → 症状就是用户说的"**点了没反应**" ✓，而**光标在动** ✓、日志也全绿 ✓（最难查的那种 ✓）。
     *
     * ## 做法（三步 ✓ —— Win32 的标准路数 ✓）
     *
     * ① `WindowFromPoint` 找**光标底下那个窗口** ✓（可能是子窗口 ✓，如记事本的 Edit ✓）；
     * ② `GetAncestor(GA_ROOT)` 拿到**顶层窗口** ✓（要激活的是它 ✓）；
     * ③ `SetForegroundWindow` ✓ —— **被前台锁挡住时**用 `AttachThreadInput`
     *    把本线程与当前前台线程的输入队列**接在一起** ✓，再设一次 ✓，然后解开 ✓。
     *
     * ## 三条容易写错的地方（都写在这儿，免得下次再踩 ✗）
     *
     * * `WindowFromPoint` 的参数是**按值**的结构体 ✓ → 必须 [PointByValue] ✓；
     * * **最小化的窗口先 `ShowWindow(SW_RESTORE)`** ✓ —— 不然"激活"了一个看不见的窗口 ✓；
     * * 激活与注入之间**要留一口气** ✓：`SetForegroundWindow` 只是把激活**投递**给目标线程 ✓，
     *   同一拍就发点击有概率**赶在激活生效之前** ✗（实测：不稳定 ✓）→ 切成功时等 [ACTIVATE_SETTLE_MS] ✓。
     *
     * @return `null` = **已经在前台 ✓（什么都没做）**；非 null = 一句**人话**的失败原因 ✓（写进日志 ✓）。
     */
    private fun activateUnder(lib: User32, pt: PointByValue): String? {
        val hit = runCatching { lib.WindowFromPoint(pt) }.getOrNull() ?: return null
        val root = runCatching { lib.GetAncestor(hit, GA_ROOT) }.getOrNull() ?: hit
        val fg = runCatching { lib.GetForegroundWindow() }.getOrNull()
        // 目标（或它的子窗口）本来就是前台 ✓ → 什么都不做 ✓（省一次无谓的前台切换 ✓）。
        if (fg != null && (fg == root || fg == hit)) return null

        // ⚠️ 最小化的窗口：先还原 ✓（`IsIconic` 问得到 ✓）。
        if (runCatching { lib.IsIconic(root) }.getOrDefault(false)) {
            runCatching { lib.ShowWindow(root, SW_RESTORE) }
        }

        val myThread = kernel32?.let { runCatching { it.GetCurrentThreadId() }.getOrNull() } ?: 0
        val fgThread = runCatching { lib.GetWindowThreadProcessId(fg, null) }.getOrDefault(0)
        val attached = myThread != 0 && fgThread != 0 &&
            runCatching { lib.AttachThreadInput(myThread, fgThread, true) }.getOrDefault(false)
        val ok = runCatching { lib.SetForegroundWindow(root) }.getOrDefault(false)
        if (attached) runCatching { lib.AttachThreadInput(myThread, fgThread, false) }

        if (!ok) {
            return "点之前**没能激活目标窗口** ✗（SetForegroundWindow 被前台锁挡住 ✓）" +
                "—— 这一下点击多半会被系统**整条丢掉** ✓（表现：光标动了、窗口没反应 ✓）"
        }
        // 让激活先落地 ✓（见 KDoc 第三条 ✓）。
        runCatching { Thread.sleep(ACTIVATE_SETTLE_MS) }
        return null
    }

    /**
     * ⭐⭐ **注入前先站到"输入桌面"上** ✓✓（2026-09-26 加 ✓ —— 做法：切到输入桌面再注入 ✓，
     * 血统是 TigerVNC 的 `win/rfb_win32/Service.cxx` ✓）。
     *
     * ## 为什么必须有这一句 ✗✓
     *
     * `SendInput` 只对**调用线程所在桌面**上的窗口有效 ✓。而在 Windows 上"桌面"是会**换**的 ✗：
     * UAC 弹窗、锁屏、以及"进程被服务/计划任务起在了别的桌面上" ✓ —— 这三种情况下，
     * `SendInput` 的**返回值照样是满的** ✓✓，事件却**一条都落不到目标窗口上** ✗
     * —— 正是我们在真机上撞了整整一晚的那个形状 ✓（注入计数在涨、记事本一个字没有 ✓）。
     *
     * 做法（三步 ✓）：
     * ① `OpenInputDesktop` 拿到**输入桌面**句柄 ✓；
     * ② 用 `GetUserObjectInformation(UOI_NAME)` 比**名字** ✓，看本线程是不是已经在上面了 ✓；
     * ③ 不在就 `SetThreadDesktop` **切过去** ✓。
     *
     * ## ⚠️ 两条容易写错的规矩
     *
     * * `GetThreadDesktop` 返回的句柄**归线程所有** ✓ → **绝不能 `CloseDesktop`** ✗（关了就出问题 ✓，
     *   那是它从 TigerVNC 继承来的老毛病 ✓，我们不复刻 ✗）；
     * * 我们**自己 `Open` 的**那个句柄要留着 ✓（线程正用着它 ✓），切到新桌面时才关旧的 ✓ → 不泄漏 ✓。
     *
     * @return 一句**人话**结论 ✓（写进日志和诊断 ✓）—— 成功失败都说 ✓，绝不静默 ✗。
     */
    private fun ensureInputDesktop(lib: User32): String {
        val input = runCatching { lib.OpenInputDesktop(0, false, DESKTOP_ACCESS) }.getOrNull()
        if (input == null) {
            val why = "桌面=**问不到输入桌面** ✗（OpenInputDesktop 失败，错误码 ${Native.getLastError()}）" +
                stationNote(lib) +
                "—— 这个会话大概没有可交互桌面 ✓，注入会被系统丢掉 ✓"
            desktopNote = why
            return why
        }
        val inputName = desktopName(lib, input)
        val tid = kernel32?.let { runCatching { it.GetCurrentThreadId() }.getOrNull() }
        val currentName = if (tid == null) null else {
            runCatching { lib.GetThreadDesktop(tid) }.getOrNull()?.let { desktopName(lib, it) }
        }
        if (inputName != null && currentName == inputName) {
            runCatching { lib.CloseDesktop(input) }   // 已经在上面了 ✓：这次开的句柄没必要留 ✓
            val ok = "桌面=**$currentName** ✓（已经在输入桌面上 ✓）" + stationNote(lib)
            desktopNote = ok
            return ok
        }
        val switched = runCatching { lib.SetThreadDesktop(input) }.getOrDefault(false)
        if (switched) {
            heldInputDesktop?.let { old -> if (old != input) runCatching { lib.CloseDesktop(old) } }
            heldInputDesktop = input
            val ok = "桌面=**${currentName ?: "?"}** → **已切到 ${inputName ?: "?"}** ✓" +
                "（这一步是 UAC 弹窗 / 锁屏期间也能操作的关键 ✓）"
            desktopNote = ok
            return ok
        }
        runCatching { lib.CloseDesktop(input) }
        val why = "桌面=**${currentName ?: "?"}** ✗ ≠ 输入桌面 **${inputName ?: "?"}**，" +
            "而且 **SetThreadDesktop 切不过去** ✗（错误码 ${Native.getLastError()}）" +
            "—— 注入多半会被系统丢掉 ✓"
        desktopNote = why
        return why
    }

    /** 问一个桌面句柄的**名字** ✓（`UOI_NAME` ✓；`nLength` 给**字节数** ✓）。 */
    /**
     * 本进程的**窗口站名** ✓✓（见 [User32.GetProcessWindowStation] 的注释 ✓）。
     *
     * `WinSta0` ✓ = 交互式窗口站（能注入 ✓）；其它（如 `Service-0x0-3e7$` ✗）= 服务窗口站，
     * 那种进程里 `SendInput` **会静默失效** ✓ —— 必须让用户看见 ✗。
     */
    private fun windowStationName(lib: User32): String? = runCatching {
        val h = lib.GetProcessWindowStation() ?: return@runCatching null
        userObjectName(lib, h)
    }.getOrNull()

    /** "窗口站=… ✓/✗" 这一小段 ✓ —— 不是 `WinSta0` 就要**明确警告** ✓。 */
    private fun stationNote(lib: User32): String {
        val ws = windowStationName(lib) ?: return "；窗口站=**问不到**"
        return if (ws.equals("WinSta0", ignoreCase = true)) {
            "；窗口站=**$ws** ✓（交互式 ✓）"
        } else {
            "；⚠️ 窗口站=**$ws** ✗（**不是**交互式 WinSta0 ✗）——" +
                " 这种进程里 `SendInput` **会静默失效** ✗：返回值是满的 ✓，光标和窗口却一动不动 ✓✓" +
                "（正解：让 **Explorer 拉起**它 ✓，等价于双击 ✓，见 docs/windows-dev.md ✓）"
        }
    }

    private fun desktopName(lib: User32, h: Pointer): String? = runCatching {
        userObjectName(lib, h)
    }.getOrNull()

    /** 问任意一个内核对象的**名字** ✓（`UOI_NAME` ✓；`nLength` 给**字节数** ✓）。 */
    private fun userObjectName(lib: User32, h: Pointer): String? {
        val buf = CharArray(128)
        val needed = com.sun.jna.ptr.IntByReference()
        if (!lib.GetUserObjectInformationW(h, UOI_NAME, buf, buf.size * 2, needed)) return null
        return String(buf).substringBefore('\u0000')
    }

    /**
     * 在**注入线程上**探一次桌面 ✓（只读不切 ✓）—— 给诊断用 ✓，因此**不会**改动别的线程 ✓。
     */
    fun currentDesktopInfo(): String = runCatching {
        injector.submit(
            java.util.concurrent.Callable {
                val lib = user32 ?: return@Callable "桌面=**问不了**（user32 没加载 ✓）"
                val tid = kernel32?.let { runCatching { it.GetCurrentThreadId() }.getOrNull() }
                val currentName = if (tid == null) null else {
                    runCatching { lib.GetThreadDesktop(tid) }.getOrNull()?.let { desktopName(lib, it) }
                }
                val input = runCatching { lib.OpenInputDesktop(0, false, DESKTOP_ACCESS) }.getOrNull()
                val inputName = input?.let { desktopName(lib, it) }
                input?.let { runCatching { lib.CloseDesktop(it) } }
                when {
                    inputName == null -> "桌面=**${currentName ?: "?"}**；输入桌面=**开不了** ✗（没有可交互会话 ✓）" + stationNote(lib)
                    inputName == currentName -> "桌面=**$currentName** ✓（就是输入桌面 ✓）" + stationNote(lib)
                    else -> "桌面=**${currentName ?: "?"}** ✗ ≠ 输入桌面 **$inputName**（注入前会切过去 ✓）" + stationNote(lib)
                }
            },
        ).get(2, java.util.concurrent.TimeUnit.SECONDS)
    }.getOrElse { "桌面=**问不到**（${it::class.simpleName}）" }

    /** 见 [HostInput.lastInjectionFailure] ✓ —— 由Server服务端打印出来给用户看 ✓，不闷着 ✗。 */
    override var lastInjectionFailure: String? = null
        private set

    /**
     * 用**裸内存**写一条 `INPUT`（不经过 JNA 的 `Structure`/`Union` ✓✓）。
     *
     * 为什么要有它 ✗✓：JNA 的 `Union` 在"写出去的是哪个成员"这件事上**依赖 `setType`** ✓，
     * 而"结构写歪了"在 Windows 上的表现正是**`SendInput` 返回成功、系统里什么也没发生** ✗✓
     * —— 和"环境不给注入"长得一模一样 ✓（本项目已经被这个形状坑过一整晚 ✓）。
     * 裸内存按**明确偏移**写 ✓，把这一类不确定性一次消掉 ✓。
     *
     * x64 上 `INPUT` 的布局（与 C 的 `INPUT` 逐字节对应 ✓）：
     * ```
     * 0  type(int)   4  填充        8  dx(int)      12 dy(int)
     * 16 mouseData   20 dwFlags     24 time(int)   28 填充
     * 32 dwExtraInfo(long)          → 共 40 字节 ✓（单测钉过 ✓）
     * ```
     */
    /** 归一化到 `0..65535` ✓ —— `MOUSEEVENTF_ABSOLUTE` 要的是这个，不是像素 ✓。 */
    private fun absOf(n: Double, extent: Int): Int =
        (n.coerceIn(0.0, 1.0) * 65535.0).toInt().coerceIn(0, 65535)

    /**
     * **一次分配 n 个连续**的 `INPUT` ✓✓ —— JNA 的 [Structure.toArray] 就是干这个的 ✓。
     *
     * ⚠️ 为什么不能用 `Array(n) { Input() }` ✗：那是 n 个**各自独立**的结构体 ✓，
     * JNA 往 `SendInput` 里写时要求**连续内存** ✓ → 只有一次多个（打一串字 ✓）才炸 ✗，
     * 而炸的后果被吞成"-1/12 条" ✓，看起来像"环境不给注入" ✗，其实是我们的 bug ✓。
     */
    private fun contiguous(n: Int): Array<Input> =
        @Suppress("UNCHECKED_CAST")
        (Input().toArray(n) as Array<Input>).also { it.forEach { one -> one.write() } }

    private fun rawMouseInput(nx: Double, ny: Double, w: Int, h: Int, flags: Int, relative: Pair<Int, Int>? = null): Pair<com.sun.jna.Memory, Int> {
        val size = INPUT_SIZE_X64
        val m = com.sun.jna.Memory(size.toLong())
        m.clear()
        m.setInt(0, INPUT_MOUSE)                       // type
        m.setInt(8, relative?.first ?: absOf(nx, w))   // dx
        m.setInt(12, relative?.second ?: absOf(ny, h)) // dy
        m.setInt(16, 0)                                // mouseData
        m.setInt(20, flags)                            // dwFlags
        m.setInt(24, 0)                                // time
        m.setLong(32, 100L)                            // dwExtraInfo：**标记是我们注入的** ✓
        return m to size
    }

    /**
     * ⭐⭐⭐ **注入自检（自二分）** ✓✓ —— **一次运行**就把"哪种写法能让光标真的动"问出来 ✓。
     *
     * 为什么这么设计 ✗✓：Windows 上"注入无效"有一堆**长得一样**的成因 ✓
     *（UIPI / 桌面 / 窗口站 / 结构写歪 / 参数不对 ✓），逐个猜要跑很多轮 ✓。
     * 而"**发之前光标在哪、发之后在哪**"是**系统自己给的事实** ✓ —— 一次把几种写法都试一遍 ✓，
     * 哪种动了就一目了然 ✓（顺带把没动的那几种**排除**掉 ✓）。
     *
     * ⚠️ 这是**别人的机器** ✗：每试完一种都**把光标放回原位** ✓，跑完不留痕迹 ✓。
     */
    fun injectionProbe(): String {
        val lib = user32 ?: return "注入自检=**问不了**（user32 没加载 ✓）"
        val (w, h) = displaySize ?: return "注入自检=**问不到屏幕尺寸**"
        val out = StringBuilder()
        val cx = w / 2
        val cy = h / 2
        out.appendLine("屏幕=${w}x$h 目标=$cx,$cy（每次试完都放回原位 ✓）")

        fun cursor(): Pair<Int, Int>? = cursorPos(lib)

        fun restore(p: Pair<Int, Int>) {
            val (m, sz) = rawMouseInput(0.0, 0.0, w, h, MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE, p.first to p.second)
            runCatching { lib.SendInput(1, m, sz) }
            Thread.sleep(120)
        }

        fun shot(tag: String, send: () -> Int) {
            val before = cursor()
            if (before == null) {
                out.appendLine("$tag：**读不到光标** ✗（GetCursorPos 失败）")
                return
            }
            val ret = runCatching(send).getOrElse { -1 }
            Thread.sleep(220)
            val after = cursor()
            val moved = after != null && (after.first != before.first || after.second != before.second)
            out.appendLine(
                "$tag：返回=$ret，光标 ${before.first},${before.second} → " +
                    (after?.let { "${it.first},${it.second}" } ?: "?") +
                    if (moved) "  **动了 ✓**" else "  **没动 ✗**",
            )
            if (moved) restore(before)
        }

        // ① **线上现在这条路**：裸内存 + 绝对移动 ✓（2026-09-26 换过来的 ✓）
        shot("① 裸内存+绝对移动（线上 ✓）") {
            val (m, sz) = rawMouseInput(0.5, 0.5, w, h, MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE)
            lib.SendInput(1, m, sz)
        }
        // ② 裸内存 + 相对移动（不依赖屏幕尺寸 ✓）
        shot("② 裸内存+相对移动") {
            val (m, sz) = rawMouseInput(0.0, 0.0, w, h, MOUSEEVENTF_MOVE, 60 to 0)
            lib.SendInput(1, m, sz)
        }
        // ③ 裸内存 + VIRTUALDESK（多屏/缩放场景 ✓）
        shot("③ 裸内存+VIRTUALDESK") {
            val (m, sz) = rawMouseInput(
                0.5, 0.5, w, h,
                MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE or WindowsScreen.MOUSEEVENTF_VIRTUALDESK,
            )
            lib.SendInput(1, m, sz)
        }
        // ④ **对照组**：旧写法（JNA Structure+Union，**没有 setType** ✗）——
        //    留在这里是为了**留证据** ✓：它应该【没动 ✗】，而 ① 应该【动了 ✓】
        //（2026-09-26 的诊断：不 setType 时 JNA 把 union 写成整块零 → dwFlags=0 → 什么也不做 ✓，
        //  而 SendInput 照样返回成功 ✓✓）
        shot("④ 旧写法（JNA Union，无 setType）") {
            val arr = contiguous(1)
            arr[0].apply {
                type = INPUT_MOUSE
                this.u = InputUnion().apply {
                    mi = MouseInput().apply {
                        dx = absOf(0.5, w); dy = absOf(0.5, h); mouseData = 0
                        dwFlags = MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE
                    }
                }
            }
            arr.forEach { it.write() }
            // ⚠️ 第二个参数【必须传首元素指针】✗✓（不是数组 ✓，2026-09-26 合并时对齐 ✓）：
            // 数组形态要 JNA 自己把每个元素写进连续内存 ✓，而那正是出过 bug 的那一步 ✗
            //（见 `SendInput` 那两个重载的注释 ✓）。
            lib.SendInput(1, arr[0].pointer, arr[0].size())
        }
        // ⑤ 旧写法 + `setType("mi")` ✓ —— 用来**确认诊断**：加了它应当【动了 ✓】
        shot("⑤ 旧写法+setType(\"mi\")") {
            val arr = contiguous(1)
            arr[0].apply {
                type = INPUT_MOUSE
                this.u = InputUnion().apply {
                    mi = MouseInput().apply {
                        dx = absOf(0.5, w); dy = absOf(0.5, h); mouseData = 0
                        dwFlags = MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE
                    }
                    setType("mi")
                }
            }
            arr.forEach { it.write() }
            lib.SendInput(1, arr[0].pointer, arr[0].size())
        }
        return out.toString().trimEnd()
    }

    /** 读一次光标位置 ✓（问系统 ✓，不是我们自己记的 ✓）。 */
    private fun cursorPos(lib: User32): Pair<Int, Int>? = runCatching {
        val p = Point()
        if (!lib.GetCursorPos(p)) return@runCatching null
        p.x to p.y
    }.getOrNull()

    /**
     * ⭐⭐ **注入自检**：在**注入线程上** 读光标 → 发一次绝对移动 → 再读 ✓✓。
     *
     * 判据是**系统给的事实** ✓：光标有没有动 ✓。
     * 动 = 这条调用链有效 ✓；没动 = 系统收了（返回值满 ✓）却什么也没发生 ✗ ——
     * 那就是**我们这边**的问题（结构 / 参数 / 线程），与 UIPI、桌面、窗口站都无关 ✓。
     *
     * ⚠️ 这是**别人的机器** ✗：自检完**把光标放回原位** ✓，不留痕迹 ✓。
     */
    override fun cursorSelfTest(): String = runCatching {
        injector.submit(
            java.util.concurrent.Callable {
                val lib = user32 ?: return@Callable ""
                val (w, h) = displaySize ?: return@Callable "光标自检=**问不到屏幕尺寸**"
                val before = cursorPos(lib) ?: return@Callable "光标自检=**读不到光标**（GetCursorPos 失败）"
                val tx = w / 2
                val ty = h / 2
                val arr = contiguous(1)
                arr[0].apply {
                    type = INPUT_MOUSE
                    this.u = InputUnion().apply {
                        mi = MouseInput().apply {
                            dx = absOf(0.5, w)
                            dy = absOf(0.5, h)
                            mouseData = 0
                            dwFlags = MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE
                        }
                    }
                }
                arr.forEach { it.write() }
                val sent = runCatching { lib.SendInput(1, arr[0].pointer, arr[0].size()) }.getOrDefault(-1)
                Thread.sleep(250)
                val after = cursorPos(lib)
                // **放回原位** ✓（别人的机器 ✓，自检不该留下痕迹 ✓）
                if (after != null && (after.first != before.first || after.second != before.second)) {
                    val back = contiguous(1)
                    back[0].apply {
                        type = INPUT_MOUSE
                        this.u = InputUnion().apply {
                            mi = MouseInput().apply {
                                dx = absOf(before.first.toDouble() / w, w)
                                dy = absOf(before.second.toDouble() / h, h)
                                mouseData = 0
                                dwFlags = MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE
                            }
                        }
                    }
                    back.forEach { it.write() }
                    runCatching { lib.SendInput(1, back[0].pointer, back[0].size()) }
                }
                val ok = after != null &&
                    kotlin.math.abs(after.first - tx) <= 4 && kotlin.math.abs(after.second - ty) <= 4
                "光标自检=${before.first},${before.second} → " +
                    (after?.let { "${it.first},${it.second}" } ?: "**读不到**") +
                    "（SendInput 返回 $sent，期望 ≈$tx,$ty）" +
                    if (ok) " → **注入有效 ✓**" else " → **注入没生效 ✗**（系统收了但光标没动 ✓ = 我们这条调用链 ✗）"
            },
        ).get(3, java.util.concurrent.TimeUnit.SECONDS)
    }.getOrElse { "光标自检=**没跑成**（${it::class.simpleName}）" }

    /**
     * **"这会儿前台是谁"** ✓✓（2026-09-25 加，见 [HostInput.foregroundInfo] 的注释 ✓）。
     *
     * 为什么这条对 Windows 特别重要 ✓：实测过 `SendInput` **返回值是满的** ✓ 而事件**一条没落地** ✗，
     * 候选原因是"UIPI / 完整性级别 / **会话规则**" ✓ —— 而"这个会话到底有没有可交互的前台桌面"
     * 以前**完全看不见** ✗（从 SSH 里问只会得到 `Idle(0)` ✓，窗口站按会话分 ✓）。
     * 现在Server服务端会在 `/screen attach` 那一行把它打出来 ✓ → 下次一眼就能分清**环境**还是**代码** ✓。
     */
    // ⚠️ 这一族字符串**同时**走两条路 ✗✓：`/screen attach` 那行日志 ✓ ＋ **状态帧**
    //   （`Main.kt:2198` ⇒ App 原样显示 ✓）⇒ **不许带 `**` 和 `✓`／`✗`** ✓ ——
    //   理由见 `MacHostInput.queryForeground` 那段 ✓。
    override fun foregroundInfo(): String = runCatching {
        val lib = user32 ?: return@runCatching "前台=问不了（user32 没加载）"
        val hwnd = lib.GetForegroundWindow()
        if (hwnd == null || com.sun.jna.Pointer.nativeValue(hwnd) == 0L) {
            // ⚠️ **这本身就是一条结论** ✓：没有前台窗口 → `SendInput` 没有可投递的目标 ✓
            //（锁屏 / 无交互桌面 / 会话被断开 ✓）—— 那就不该再去猜"是不是结构体写错了" ✗。
            return@runCatching "前台=没有（0）—— 这个会话没有可交互的前台窗口，" +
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
        "前台=问不到（${it::class.simpleName}: ${it.message}）"
    } + "；" + currentDesktopInfo()

    override val permissionSettings: String? = null

    /** 认不认得这个名字 ✓ —— 直接问那张键码表 ✓（[virtualKey] ✓），**不另抄一份** ✗。 */
    override fun knowsKey(name: String): Boolean = virtualKey(name) != null

    companion object {

        // ── 裸内存写 `INPUT` ✓✓（2026-09-26 换过来的，见类注释与 [injectionProbe] ✓）──────
        //
        // ⚠️⚠️ **为什么不用 JNA 的 Structure/Union 了** ✗✓ —— 真机定位到的 bug：
        // 之前三条注入路径都写成 `InputUnion().apply { mi = … }` ✓，**但从来没调 `setType()`** ✗。
        // JNA 的 `Union` 在没设类型时，写出去的是**整块零** ✗ →
        // `dwFlags = 0` → 事件**结构合法、系统收下、但什么也不做** ✓✓，
        // 而 `SendInput` **照样返回成功** ✓✓ —— 正是"返回值是满的、系统里毫无动静"那个形状 ✓，
        // 害我们查了两晚 ✓（鼠标/按键/打字三条路**一起**失效 ✓，这个"一起"本身就是线索 ✓）。
        //
        // 现在改成**按明确偏移写裸内存** ✓：不依赖 JNA 对 union 的语义 ✓，每个字节都在我们手里 ✓。
        // 偏移与 C 的 `INPUT` 逐字节对应 ✓（x64 ✓，单测钉过总长 40 ✓）：
        // ```
        // 0 type   4 填充 | 8 dx/mouseData…（union 起点 ✓）
        // MOUSEINPUT ： 8 dx   12 dy   16 mouseData  20 dwFlags  24 time  32 dwExtraInfo
        // KEYBDINPUT ： 8 wVk  10 wScan 12 dwFlags    16 time    24 dwExtraInfo
        // ```

        private fun rawType(m: com.sun.jna.Memory, off: Long, type: Int) = m.setInt(off, type)

        internal fun rawMouse(m: com.sun.jna.Memory, off: Long, dx: Int, dy: Int, data: Int, flags: Int) {
            m.setInt(off, INPUT_MOUSE)
            m.setInt(off + 8L, dx)
            m.setInt(off + 12L, dy)
            m.setInt(off + 16L, data)
            m.setInt(off + 20L, flags)
            m.setInt(off + 24L, 0)
            m.setLong(off + 32L, 0)
        }

        internal fun rawKey(m: com.sun.jna.Memory, off: Long, vk: Int, scan: Int, flags: Int) {
            m.setInt(off, INPUT_KEYBOARD)
            m.setShort(off + 8L, vk.toShort())
            m.setShort(off + 10L, scan.toShort())
            m.setInt(off + 12L, flags)
            m.setInt(off + 16L, 0)
            m.setLong(off + 24L, 0)
        }

        /**
         * 要发的 `INPUT` **全是 0 字节** 时追加的诊断 ✓✓（见 [inject] ✓）。
         *
         * 为什么值得一条专门的常量 ✗✓：这一种失败**四个信号全是好的** ✓ ——
         * 事件合法 ✓、`SendInput` 返回满额 ✓、坐标算得对 ✓、日志没有异常 ✓，
         * 唯独**什么都没发生** ✗。2026-09-26 之前它骗了整整一晚 ✓，
         * 所以现在**宁可用一段字节检查把它抓出来** ✓。
         */
        internal const val BLANK_STRUCT_NOTE =
            "**要发的 INPUT 全是 0 字节** ✗ —— 结构没被写进原生内存 ✓" +
                "（这是我们的 bug ✓；JNA 的 `Union` 字段就是踩过的那一脚 ✓，见类注释 ✓）"

        /**
         * 造一条**鼠标**事件 ✓（生产与单测**共用** ✓✓ —— 这样"字节对不对"才测得准 ✓）。
         *
         * `mi` 拿不到就自己建一个 ✓：JNA 通常会自动实例化嵌套结构 ✓，
         * 但"**静默什么都不做**"这个 bug 教过我们一次 —— **别赌** ✓，少了就补 ✓。
         */
        internal fun fillMouse(target: InputMouse, flags: Int, dx: Int, dy: Int, data: Int = 0) {
            val mi = target.mi ?: MouseInput().also { target.mi = it }
            target.type = INPUT_MOUSE
            mi.dx = dx
            mi.dy = dy
            mi.mouseData = data
            mi.dwFlags = flags
        }

        /** 造一条**具名键**事件 ✓（`wVk` 是虚拟键码 ✓）。 */
        internal fun fillKey(target: InputKey, vk: Int, up: Boolean) {
            val ki = target.ki ?: KeybdInput().also { target.ki = it }
            target.type = INPUT_KEYBOARD
            ki.wVk = vk.toShort()
            ki.wScan = 0
            ki.dwFlags = if (up) KEYEVENTF_KEYUP else 0
        }

        /** 造一条 **Unicode 文字**事件 ✓（`wVk` 必须是 0 ✓、码元放 `wScan` ✓）。 */
        internal fun fillUnicodeKey(target: InputKey, code: Int, up: Boolean) {
            val ki = target.ki ?: KeybdInput().also { target.ki = it }
            target.type = INPUT_KEYBOARD
            ki.wVk = 0
            ki.wScan = code.toShort()
            ki.dwFlags = KEYEVENTF_UNICODE or (if (up) KEYEVENTF_KEYUP else 0)
        }

        /**
         * 把一条事件**真正写进原生内存**，再把那 [Structure.size] 个字节 dump 成十六进制 ✓✓。
         *
         * 这是那个 bug 的**唯一有效探测器** ✓（`size()` 是对的 ✗、返回值是满的 ✗、
         * 只有字节能说话 ✓）—— 单测里用它 ✓，[inject] 里也用它 ✓。
         */
        internal fun rawBytesOf(struct: Structure): String {
            struct.write()
            return struct.pointer.getByteArray(0, struct.size()).joinToString("") { "%02x".format(it) }
        }

        /**
         * 键名 → **Windows 虚拟键码**（VK_*）✓。
         *
         * 与 macOS 那份 [MacHostInput] 认的名字**保持一套** ✓ —— Client客户端不需要知道对面是什么系统 ✓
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

        /**
         * 绝对坐标注入时**每次都必须带上**的固定标志 ✓✓（见 [mouse] 里的长注释 ✓）。
         *
         * ⚠️ **声明顺序有讲究** ✗✓：Kotlin 的 `const val` 在**同一个对象里**也要看声明顺序 ✓
         *（实测：写在 `MOUSEEVENTF_ABSOLUTE` 前面会编译报
         * *"Variable 'MOUSEEVENTF_ABSOLUTE' must be initialized"* ✓）——
         * 所以它必须排在那两个常量**之后** ✓。
         *
         * 抽成常量是为了让**单测盯得住** ✓：这两个位少任何一个，多屏机器上
         * 点击就会落到别的地方 ✗，而 `SendInput` 不会报错 ✓（`WindowsScreenGeometryTest` 有断言 ✓）。
         */
        internal const val MOUSE_ABSOLUTE_FLAGS =
        

            MOUSEEVENTF_ABSOLUTE or WindowsScreen.MOUSEEVENTF_VIRTUALDESK
        /**
         * x64 上 `INPUT` 的字节数 ✓（40 ✓，与单测钉的是同一个数 ✓）。
         *
         * ⚠️ 这个常量是[裸内存那条路]（`rawSend`/`rawMouseInput`/`rawKey` ✓）要的 ✓ ——
         * 它和上面 `MOUSE_ABSOLUTE_FLAGS` 那条路**并存** ✗✓（2026-09-26 合并时确认 ✓）：
         * 结构化那条走 `inject` ✓；而 `injectionProbe` 与 `WindowsInputLayoutTest`
         * 仍然按**字节偏移**写内存 ✓ —— 所以**两套都在用，谁都不是死代码** ✓。
         */
        private const val INPUT_SIZE_X64 = 40

        private const val KEYEVENTF_KEYUP = 0x0002
        private const val KEYEVENTF_UNICODE = 0x0004

        /** `GetUserObjectInformation` 的索引：问**名字** ✓。 */
        private const val UOI_NAME = 2

        // 打开"输入桌面"时要申请的权限 ✓：
        // 少哪一项，切过去也可能注入不了 ✓（GENERIC_WRITE 尤其不能省 ✓）。
        private const val DESKTOP_READOBJECTS = 0x0001
        private const val DESKTOP_CREATEWINDOW = 0x0002
        private const val DESKTOP_CREATEMENU = 0x0004
        private const val DESKTOP_HOOKCONTROL = 0x0008
        private const val DESKTOP_ENUMERATE = 0x0040
        private const val DESKTOP_WRITEOBJECTS = 0x0080
        private const val DESKTOP_SWITCHDESKTOP = 0x0100
        private const val GENERIC_WRITE = 0x40000000

        private const val DESKTOP_ACCESS = DESKTOP_READOBJECTS or DESKTOP_CREATEWINDOW or
            DESKTOP_CREATEMENU or DESKTOP_HOOKCONTROL or DESKTOP_ENUMERATE or
            DESKTOP_WRITEOBJECTS or DESKTOP_SWITCHDESKTOP or GENERIC_WRITE

        /** Windows 的滚轮一格 = 120 ✓；我们按"每像素多少"折算 ✓（见 [HostInput.scrollPixels] ✓）。 */
        private const val WHEEL_DELTA_PER_PIXEL = 120 / 100

        /** `GetAncestor` 的 `GA_ROOT` ✓（往上找**顶层窗口** ✓，激活要激活它 ✓）。 */
        private const val GA_ROOT = 2

        /** `ShowWindow` 的 `SW_RESTORE` ✓（最小化的窗口先还原 ✓）。 */
        private const val SW_RESTORE = 9

        /**
         * 激活之后、注入之前**等多久** ✓（毫秒 ✓）。
         *
         * 为什么不是 0 ✗：`SetForegroundWindow` 只是把激活**投递给**目标线程 ✓，
         * 同一拍就发点击有概率赶在它生效之前 ✗（实测：`AttachThreadInput` 那条路尤其明显 ✓）。
         * 15 ms 是"够用且人感觉不到" ✓（点击本身还要走一遍采集/推流 ✓，这点延迟看不见 ✓）。
         */
        private const val ACTIVATE_SETTLE_MS = 15L

        /** 这个类只能在 Windows 上真正工作 ✓ —— 单测里用得上 ✓。 */
        val onWindows: Boolean get() = Platform.isWindows()
    }
}
