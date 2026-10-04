package dev.aircontrol.daemon.input

// 从 MacHostInput.kt 里【搬出来】的 JNA 声明（2026-10-05）。
// 这些是【对外部库的签名描述】和 C 结构体 —— 没有一行逻辑，只有形状。
// 原来它们是 MacHostInput 的【内嵌类型】；提到顶层后：
//   · 全限定名从 MacHostInput.X 变成 X（引用点已跟着改）
//   · private 的放宽成 internal（顶层同包才看得见）
//   · companion object 不能单独放文件顶层，所以它的成员逐个铺在这里

import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.Structure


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

    internal interface ApplicationServicesLib : Library {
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
    internal interface CoreFoundationLib : Library {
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
