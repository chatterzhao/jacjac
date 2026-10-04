package dev.aircontrol.daemon.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import dev.aircontrol.daemon.input.SW_RESTORE

/**
 * **把已经开着的主面板抬到前台** ✓（Windows ✓）。
 *
 * ## 为什么需要它 ✗✓（2026-09-26 加 ✓）
 *
 * `AdminWindow.raiseExistingIfAny` 一直会用 `<home>/admin-window.pid` 判断
 * "是不是已经有一个窗口在跑" ✓ —— 这一步两边都成立 ✓。**但"抬起来"只实现了 macOS** ✗：
 * 那里是 `/usr/bin/open -a Xxx.app` ✓（对已在运行的 app 就是"激活它" ✓）。
 *
 * 于是 Windows 上会出现**说的和做的不一致** ✗✓：调用方照样打印
 * 「已经有一个Server服务端窗口在跑 ✓ —— 把它抬到前面了」✓，而**屏幕上什么都没发生** ✗ ——
 * 这正是这个项目最忌讳的那类 bug ✓（"看起来成功了" ✓）。
 *
 * ## 怎么抬（Windows 的原生做法）
 *
 * 按**窗口标题**找 ✓ → 最小化就先 `SW_RESTORE` ✓ → `SetForegroundWindow` ✓。
 * 标题是 [`AdminWindow`] 建 `JFrame` 时写的那个 ✓（两处用同一个常量 ✓，别各写一份 ✗）。
 *
 * ⚠️ 用 `com.sun.jna.win32.W32APIOptions` 拿 `User32` 的 **W 版** ✓ ——
 * 中文标题必须走 `…W`（`GetWindowTextW` ✓）；用 ANSI 版会得到乱码标题 ✓，于是永远匹配不上 ✗。
 */
internal object WindowRaise {

    /** 只在这几个函数上用得到，不引入 `jna-platform` 那一整包 ✓。 */
    private interface User32 : StdCallLibrary {
        fun EnumWindows(cb: EnumWindowsProc, extra: Pointer?): Boolean
        fun IsWindowVisible(hwnd: Pointer): Boolean
        fun IsIconic(hwnd: Pointer): Boolean
        fun GetWindowTextW(hwnd: Pointer, text: CharArray, max: Int): Int
        fun GetWindowTextLengthW(hwnd: Pointer): Int
        fun ShowWindow(hwnd: Pointer, cmd: Int): Boolean
        fun SetForegroundWindow(hwnd: Pointer): Boolean

        companion object {
            val INSTANCE: User32 =
                Native.load("user32", User32::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    /** `EnumWindows` 的回调：**返回 false 就停止枚举** ✓（找到了就不必再扫 ✓）。 */
    private interface EnumWindowsProc : StdCallLibrary.StdCallCallback {
        fun callback(hwnd: Pointer?, extra: Pointer?): Boolean
    }

    private const val SW_RESTORE = 9

    /** 本机是不是 Windows ✓（别的平台这条路不适用 ✓，调用方会走 macOS 那条 ✓）。 */
    fun supported(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /**
     * 找到标题为 [title] 的可见窗口并抬到前台 ✓。
     *
     * @return true = 真的抬了 ✓；false = 没找到（或系统不让抬 ✓）—— 调用方**别谎报成功** ✗
     */
    fun byTitle(title: String): Boolean = runCatching {
        if (!supported()) return false
        val user32 = User32.INSTANCE
        var found: Pointer? = null
        user32.EnumWindows(
            object : EnumWindowsProc {
                override fun callback(hwnd: Pointer?, extra: Pointer?): Boolean {
                    val h = hwnd ?: return true
                    if (!user32.IsWindowVisible(h)) return true
                    val len = user32.GetWindowTextLengthW(h)
                    if (len <= 0) return true
                    val buf = CharArray(len + 1)
                    user32.GetWindowTextW(h, buf, buf.size)
                    if (String(buf, 0, len) == title) {
                        found = h
                        return false // 找到了，停
                    }
                    return true
                }
            },
            null,
        )
        val h = found ?: return false
        // 最小化的先还原 ✓ —— 不然"抬到前台"只是把它在任务栏上闪一下 ✓（实测观感上就是没反应 ✗）
        if (user32.IsIconic(h)) user32.ShowWindow(h, SW_RESTORE)
        user32.SetForegroundWindow(h)
    }.getOrDefault(false)
}
