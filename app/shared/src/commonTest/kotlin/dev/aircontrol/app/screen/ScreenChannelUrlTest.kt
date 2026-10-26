package dev.aircontrol.app.screen

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **画质参数必须是词，不是数字** ✓✓（2026-10-25 建的，由一条真 bug 逼出来 ✓）。
 *
 * 事故现场（模拟器 + 服务端 0.2.10，真日志 ✓）：
 * ```
 * 界面写着「画面 8fps · 原画」          ← 用户看到的
 * /screen attach … 画质=0.72（q=0.6）   ← 服务端收到的
 * ```
 * 根因是 URL 里写死 `if (quality == "low") "0.5" else "0.6"` ✗ ——
 * 而服务端 `ScreenQuality.of` 只认 `low/normal/high`，**数字一律落到 normal(0.72)** ✓
 * ⇒ **原画 = 省流 = 普通 = 0.72** ✗✗（用户那句"原画也不清晰"的一条直接原因 ✓）。
 *
 * ⚠️ 这些用例钉的是**发出去的 URL**，不是"函数返回什么" ✓ ——
 * 锚点选在协议边界上，服务端认不认才有意义 ✓。
 */
class ScreenChannelUrlTest {

    private fun url(quality: String): String = screenChannelUrl(
        host = "192.168.1.9",
        port = 8088,
        maxWidth = 1920,
        maxFps = 8,
        quality = quality,
        pin = "246835",
        deviceId = "dev-1",
        token = "tok",
    )

    @Test
    fun `原画发 high 而不是数字`() {
        val u = url("high")
        assertTrue(u.contains("&q=high&"), "原画必须发 high ✗ 实际：$u")
    }

    @Test
    fun `省流发 low`() {
        assertTrue(url("low").contains("&q=low&"), "省流必须发 low")
    }

    @Test
    fun `普通发 normal`() {
        assertTrue(url("normal").contains("&q=normal&"), "普通必须发 normal")
    }

    @Test
    fun `历史调用方的数字要按原意折算`() {
        // 0.5 是旧代码里「省流」的写法 ✓；0.6 是「普通」✓ —— 别静默成同一个值 ✓。
        assertTrue(url("0.5").contains("&q=low&"), "0.5 应折算成 low")
        assertTrue(url("0.6").contains("&q=normal&"), "0.6 应折算成 normal")
    }

    @Test
    fun `认不出的值退回 normal`() {
        assertTrue(url("weird").contains("&q=normal&"), "认不出应退回 normal（不报错）")
        assertTrue(url("").contains("&q=normal&"), "空值应退回 normal")
    }

    @Test
    fun `其余参数原样带上`() {
        val u = url("high")
        assertTrue(u.startsWith("ws://192.168.1.9:8088/screen?caps=jpeg"), u)
        assertTrue(u.contains("&maxWidth=1920"))
        assertTrue(u.contains("&maxFps=8"))
        assertTrue(u.contains("&pin=246835"))
        assertTrue(u.contains("&deviceId=dev-1"))
        assertTrue(u.contains("&token=tok"))
    }
}
