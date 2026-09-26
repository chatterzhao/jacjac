package dev.aircontrol.daemon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "屏幕上能做什么"那一帧 ✓✓（2026-09-25 加）。
 *
 * 为什么要有它 ✓：屏幕采集**缺权限**时，用户以前在手机上看不到任何东西 ✗ ——
 * 而这几个字段决定了界面会不会给出「去开权限（屏幕录制）」✓。
 * 抽成纯函数之前只能靠真机赌时序验 ✗（我赌输过一次：状态帧是 attach 时推的，
 * 探针订阅晚一步就永远看不到 ✓ —— SharedFlow 没有 replay ✓）。现在一条单测就够 ✓。
 */
class ScreenStateFrameTest {

    private fun field(json: String, block: String, key: String): String =
        Json.parseToJsonElement(json).jsonObject[block]!!.jsonObject[key]!!.jsonPrimitive.content

    @Test
    fun `前台窗口原样带出去，拿不到就是空串`() {
        val fg = "前台窗口：Terminal —— **键盘（text/key）会注进这里**"
        val j = screenStateFrame(
            clickAvailable = true, clickReason = "", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = null, captureOpenSettings = false,
            foreground = fg,
        )
        assertEquals(
            fg,
            Json.parseToJsonElement(j).jsonObject["foreground"]!!.jsonPrimitive.content,
            "前台窗口要原样带出去 ✓（界面靠它说清\"键盘会去哪\"✓）",
        )

        // 拿不到（Wayland / 没装 x11-utils / 无图形会话）⇒ 空串 ⇒ 界面不显示这一句 ✓（不冒充 ✓）
        val j2 = screenStateFrame(
            clickAvailable = true, clickReason = "", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = null, captureOpenSettings = false,
        )
        assertEquals(
            "",
            Json.parseToJsonElement(j2).jsonObject["foreground"]!!.jsonPrimitive.content,
            "默认是空串 ✓（拿不到就别编 ✓）",
        )
    }

    @Test
    fun `没失败过时说采集可用，而且不给按钮`() {
        val j = screenStateFrame(
            clickAvailable = true, clickReason = "", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = null, captureOpenSettings = true,
        )
        assertEquals("true", field(j, "screen", "available"), "没失败 = 可用 ✓")
        assertEquals("", field(j, "screen", "reason"), "没失败就别写原因 ✓")
        assertEquals("false", field(j, "screen", "openSettings"), "没失败就别给「去开权限」✓")
    }

    @Test
    fun `采集失败时要说原因，并且给出去开权限的按钮`() {
        val why = "ScreenCaptureKit 采集失败：等画面超时（rc=5）。最常见的原因是没有「屏幕录制」权限"
        val j = screenStateFrame(
            clickAvailable = true, clickReason = "", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = why, captureOpenSettings = true,
        )
        assertEquals("false", field(j, "screen", "available"), "失败了就不是可用 ✓")
        assertTrue(field(j, "screen", "reason").contains("屏幕录制"), "原因要原样带给手机 ✓")
        assertEquals("true", field(j, "screen", "openSettings"), "macOS 上那一页真能解决 → 给按钮 ✓")
    }

    @Test
    fun `没有那一页的平台不给按钮 —— 别让用户白跑`() {
        val j = screenStateFrame(
            clickAvailable = true, clickReason = "", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = "采集失败", captureOpenSettings = false,
        )
        assertEquals("false", field(j, "screen", "openSettings"), "非 macOS 上没有那一页 ✓")
        assertEquals("false", field(j, "screen", "available"), "但原因还是要如实说 ✓")
    }

    @Test
    fun `输入那两半照旧带着（别因为加字段把它们挤掉）`() {
        val j = screenStateFrame(
            clickAvailable = false, clickReason = "没有图形界面", clickOpenSettings = false,
            textAvailable = true, textReason = "",
            captureFailure = null, captureOpenSettings = false,
        )
        assertEquals("false", field(j, "click", "available"), "点击能力位还在 ✓")
        assertEquals("没有图形界面", field(j, "click", "reason"), "原因也在 ✓")
        assertEquals("true", field(j, "text", "available"), "打字能力位也在 ✓")
    }
}
