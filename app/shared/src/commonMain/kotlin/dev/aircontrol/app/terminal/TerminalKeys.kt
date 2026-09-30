package dev.aircontrol.app.terminal

/**
 * 终端的**按键**：粘滞修饰键的状态机 ✓、特殊键的字节 ✓、修饰键怎么落到字节上 ✓。
 *
 * **平台无关** ✓ —— 一行 UIKit / Android 都没有 ✗ ⇒ 按 ADR-11 它属于 `commonMain` ✓。
 * 原来这些在 **Android（Kotlin）与 iOS（ObjC）各写一份** ✗，而两份要**同时**对上
 * Server服务端那套 tmux 语义 ✓ ⇒ **一个规矩、两份实现** ✓（"两边表现不一样"就长在这种地方 ✓）。
 *
 * ⚠️ 这个类原来被我放在 `screen/ScreenProtocol.kt` 里 ✗ —— **位置是错的** ✓：
 * 修饰键是**终端**的事（`AirTerminalEvent` 才有 `modifiers` ✓，`AirScreenEvent` 没有 ✓）。
 * 现在归位到 `terminal/` ✓。
 */
class StickyModifiers {

    var ctrl = false; private set
    var alt = false; private set
    var shift = false; private set

    private var ctrlLocked = false
    private var altLocked = false
    private var shiftLocked = false

    /** 轻点 ⇒ 一次性 ✓；长按（`mode == "lock"`）⇒ 锁定 ✓。 */
    fun toggle(name: String, mode: String) {
        val lock = mode == "lock"
        when (name.lowercase()) {
            "ctrl" -> { ctrlLocked = if (lock) !ctrlLocked else false; ctrl = ctrlLocked || !ctrl }
            "alt" -> { altLocked = if (lock) !altLocked else false; alt = altLocked || !alt }
            "shift" -> { shiftLocked = if (lock) !shiftLocked else false; shift = shiftLocked || !shift }
        }
    }

    /** 一次性修饰键**用过即清** ✓；锁定过的保持 ✓。 */
    fun consumeSticky() {
        if (!ctrlLocked) ctrl = false
        if (!altLocked) alt = false
        if (!shiftLocked) shift = false
    }
}

/** 特殊键与修饰键的映射 ✓ —— 全是纯字节运算 ✓。 */
object TerminalKeys {

    /**
     * 软键盘打不出来的键 ⇒ 各自的字节序列 ✓。
     *
     * ⚠️ **Shift+Tab 是特例** ✗✓：它不是"TAB 加个 Shift 标志"，而是**换一个序列** ✓
     *（`ESC [ Z` ✓，终端界的反向制表 ✓）。
     */
    fun bytes(name: String, mods: StickyModifiers? = null, appCursorKeys: Boolean = false): ByteArray? {
        val n = name.lowercase()
        if (n == "tab" && mods?.shift == true) return byteArrayOf(0x1B, '['.code.toByte(), 'Z'.code.toByte())
        // ⚠️⚠️ **方向键有两种编码，取决于【远端程序切没切模式】** ✗✓（2026-09-30 修 ✓）
        //
        // 终端有个几十年的约定 ✓：程序可以发 `ESC [ ? 1 h` 要求"**应用光标键模式**" ✓
        //（DECCKM ✓），此时**方向键必须发 `ESC O A`** ✗✓ 而不是 `ESC [ A` ✓；
        // 退出（`ESC [ ? 1 l`）就换回来 ✓。
        //
        // **vim / less / htop 这类全屏程序【全都开着它】** ✓ ——
        // 所以**不认这个模式的时候，方向键在它们里面就是坏的** ✗✓。
        //
        // ⚠️ **这不是"多一种写法"的洁癖** ✗✓：它是**两边行为不一致**的直接来源 ✓ ——
        // Android 靠 Termux 的 `screen.cursorKeysApplicationMode` **一直是对的** ✓，
        // 而 iOS 这边**写死了 `ESC[A`** ✗ ⇒ **同一个 App、同一个远端、方向键两种结果** ✗✓。
        //
        // 模式由 `TerminalBuffer` **从字节流里跟踪** ✓（它才是"看着转义过去"的那一方 ✓），
        // 这里只收一个**纯参数** ✓ ⇒ 这个函数仍然是**纯函数** ✓、也仍然可单测 ✓。
        val arrow = if (appCursorKeys) 'O' else '['
        return when (n) {
            "esc" -> byteArrayOf(0x1B)
            "tab" -> byteArrayOf(0x09)
            "enter" -> byteArrayOf(0x0D)
            "up" -> byteArrayOf(0x1B, arrow.code.toByte(), 'A'.code.toByte())
            "down" -> byteArrayOf(0x1B, arrow.code.toByte(), 'B'.code.toByte())
            "right" -> byteArrayOf(0x1B, arrow.code.toByte(), 'C'.code.toByte())
            "left" -> byteArrayOf(0x1B, arrow.code.toByte(), 'D'.code.toByte())
            "ctrlc" -> byteArrayOf(0x03)
            else -> null
        }
    }

    /**
     * 把修饰键落到要发的字节上 ✓。
     *
     * 三种键各有各的规矩 ✗✓（不是简单拼一起 ✓）：
     * · **Ctrl ＋ 字母 ⇒ 控制字符** ✓（`Ctrl+A` = 0x01、`Ctrl+C` = 0x03 ✓ —— 终端的根本约定 ✓）；
     * · **Alt ⇒ 前缀一个 ESC** ✓（终端界的 meta 键 ✓）；
     * · **Shift ⇒ 不硬改字节** ✓（软键盘本来就会给出大写 ✓；硬改会把中文与多字节序列弄坏 ✗）。
     *
     * ⚠️ **只对 ASCII 字母转** ✗✓ —— 对多字节 UTF-8 的首字节去 `& 0x1F` 会把它彻底弄坏 ✓。
     */
    fun applyModifiers(data: ByteArray, mods: StickyModifiers?): ByteArray {
        if (mods == null || data.isEmpty()) return data
        if (!mods.ctrl && !mods.alt) return data
        val out = ArrayList<Byte>(data.size + 1)
        if (mods.alt) out.add(0x1B)
        for (b in data) {
            var c = b.toInt() and 0xFF
            if (mods.ctrl) {
                c = when {
                    c in 'a'.code..'z'.code -> c - 'a'.code + 1
                    c in 'A'.code..'Z'.code -> c - 'A'.code + 1
                    c == '['.code -> 0x1B
                    c == '\\'.code -> 0x1C
                    c == ']'.code -> 0x1D
                    c == '^'.code -> 0x1E
                    c == '_'.code -> 0x1F
                    else -> c
                }
            }
            out.add(c.toByte())
        }
        return out.toByteArray()
    }
}
