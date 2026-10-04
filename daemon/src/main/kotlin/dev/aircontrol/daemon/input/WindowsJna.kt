package dev.aircontrol.daemon.input

// 从 WindowsHostInput.kt 里【搬出来】的 JNA 声明（2026-10-05）。
// 这些是【对外部库的签名描述】和 C 结构体 —— 没有一行逻辑，只有形状。
// 提到顶层后：全限定名从 WindowsHostInput.X 变成 X（包外引用要加 import）；
// private 的放宽成 internal；companion 的成员逐个铺在这里。

import com.sun.jna.Library
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Union
import dev.aircontrol.daemon.screen.WindowsScreen


    internal interface User32 : Library {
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
    internal interface Kernel32 : Library {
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

internal fun rawType(m: com.sun.jna.Memory, off: Long, type: Int) = m.setInt(off, type)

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

internal const val INPUT_MOUSE = 0
internal const val INPUT_KEYBOARD = 1

internal const val MOUSEEVENTF_MOVE = 0x0001
internal const val MOUSEEVENTF_LEFTDOWN = 0x0002
internal const val MOUSEEVENTF_LEFTUP = 0x0004
internal const val MOUSEEVENTF_RIGHTDOWN = 0x0008
internal const val MOUSEEVENTF_RIGHTUP = 0x0010
internal const val MOUSEEVENTF_MIDDLEDOWN = 0x0020
internal const val MOUSEEVENTF_MIDDLEUP = 0x0040
internal const val MOUSEEVENTF_WHEEL = 0x0800
internal const val MOUSEEVENTF_ABSOLUTE = 0x8000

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
internal const val INPUT_SIZE_X64 = 40

internal const val KEYEVENTF_KEYUP = 0x0002
internal const val KEYEVENTF_UNICODE = 0x0004

/** `GetUserObjectInformation` 的索引：问**名字** ✓。 */
internal const val UOI_NAME = 2

// 打开"输入桌面"时要申请的权限 ✓：
// 少哪一项，切过去也可能注入不了 ✓（GENERIC_WRITE 尤其不能省 ✓）。
internal const val DESKTOP_READOBJECTS = 0x0001
internal const val DESKTOP_CREATEWINDOW = 0x0002
internal const val DESKTOP_CREATEMENU = 0x0004
internal const val DESKTOP_HOOKCONTROL = 0x0008
internal const val DESKTOP_ENUMERATE = 0x0040
internal const val DESKTOP_WRITEOBJECTS = 0x0080
internal const val DESKTOP_SWITCHDESKTOP = 0x0100
internal const val GENERIC_WRITE = 0x40000000

internal const val DESKTOP_ACCESS = DESKTOP_READOBJECTS or DESKTOP_CREATEWINDOW or
    DESKTOP_CREATEMENU or DESKTOP_HOOKCONTROL or DESKTOP_ENUMERATE or
    DESKTOP_WRITEOBJECTS or DESKTOP_SWITCHDESKTOP or GENERIC_WRITE

/** Windows 的滚轮一格 = 120 ✓；我们按"每像素多少"折算 ✓（见 [HostInput.scrollPixels] ✓）。 */
internal const val WHEEL_DELTA_PER_PIXEL = 120 / 100

/** `GetAncestor` 的 `GA_ROOT` ✓（往上找**顶层窗口** ✓，激活要激活它 ✓）。 */
internal const val GA_ROOT = 2

/** `ShowWindow` 的 `SW_RESTORE` ✓（最小化的窗口先还原 ✓）。 */
internal const val SW_RESTORE = 9

/**
 * 激活之后、注入之前**等多久** ✓（毫秒 ✓）。
 *
 * 为什么不是 0 ✗：`SetForegroundWindow` 只是把激活**投递给**目标线程 ✓，
 * 同一拍就发点击有概率赶在它生效之前 ✗（实测：`AttachThreadInput` 那条路尤其明显 ✓）。
 * 15 ms 是"够用且人感觉不到" ✓（点击本身还要走一遍采集/推流 ✓，这点延迟看不见 ✓）。
 */
internal const val ACTIVATE_SETTLE_MS = 15L

/** 这个类只能在 Windows 上真正工作 ✓ —— 单测里用得上 ✓。 */
val onWindows: Boolean get() = Platform.isWindows()
