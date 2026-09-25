package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.nativeLibMissingMessage
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **"找不到原生采集库"这句话，在任何平台上都要读得通** ✓✓（2026-09-25 加）。
 *
 * 为什么值得钉住它 ✓：这句话原来**写死了 macOS 的库名** ✗ —— 而 `Capturers.select` 的默认
 * `nativeFactory` 就是那个 macOS 采集器 ✓、**没有按平台挑** ✗ → 于是在 **Windows 上**也会看到
 * "未找到原生采集库 `libaircontrol_capture.dylib`" ✓✓（真机日志里就是这么出现的 ✗），
 * 而 Windows 上**本来就没有**这个库 ✓ —— 一句话把人往错方向带 ✓。
 */
class NativeLibMissingMessageTest {

    @Test
    fun `macOS 上说的是缺哪个库、以及怎么补`() {
        val m = nativeLibMissingMessage("Mac OS X")
        assertTrue(m.contains("libaircontrol_capture.dylib"), "macOS 上要说清是哪个库：$m")
        assertTrue(m.contains("installDist"), "还要说清源码构建怎么补：$m")
    }

    @Test
    fun `Windows 上不能再提 macOS 的库名`() {
        val m = nativeLibMissingMessage("Windows 10")
        assertFalse(m.contains("dylib"), "Windows 上提 dylib 会把人带偏：$m")
        assertTrue(m.contains("Windows 10"), "要说清当前平台：$m")
        assertTrue(m.contains("AWT"), "还要说清这里走什么兜底：$m")
    }
}
