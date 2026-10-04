package dev.aircontrol.daemon.input

// ⚠️ **从 `MacHostInput.kt` 的 `MacHostInput` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`MacHostInput.xxx()` 照样调 ✓）。

import com.sun.jna.Pointer
import dev.aircontrol.daemon.input.MacHostInput.CGPoint
import dev.aircontrol.daemon.input.MacHostInput.CoreGraphicsLib


    internal fun MacHostInput.post(lib: CoreGraphicsLib, event: Pointer?) {
    if (event == null) return
    try {
        lib.CGEventPost(kCGHIDEventTap, event)
    } finally {
        lib.CFRelease(event)
    }
}


    internal fun MacHostInput.postMouse(type: Int, nx: Double, ny: Double, button: HostInput.Button) {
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
