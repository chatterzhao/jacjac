package dev.aircontrol.daemon.input

// ⚠️ **从 `MacHostInput.kt` 的 `MacHostInput` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`MacHostInput.xxx()` 照样调 ✓）。

import com.sun.jna.Pointer
import dev.aircontrol.daemon.input.MacHostInput.CGPoint
import dev.aircontrol.daemon.input.MacHostInput.CoreGraphicsLib


    internal fun MacHostInput.mouseEvent(lib: CoreGraphicsLib, type: Int, pt: CGPoint, button: Int): Pointer? {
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
