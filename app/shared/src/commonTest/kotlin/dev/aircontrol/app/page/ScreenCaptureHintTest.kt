package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「画面出不来」那两句话的规则 ✓✓（2026-09-25 加）。
 *
 * 为什么要单测这两条 ✓：它们决定**用户缺屏幕录制权限时到底看不看得见原因和那个按钮** ✓ ——
 * 而这以前内联在 `vif {}` 里 ✗，测不了 ✓，只能上真机点 ✓（真机上还常常看不到 ✗）。
 */
class ScreenCaptureHintTest {

    private val why = "ScreenCaptureKit 采集失败：等画面超时（rc=5）。最常见的原因是没有「屏幕录制」权限"

    @Test
    fun `采不到而且有原因时才提示`() {
        assertTrue(ScreenCaptureHint.shouldShowHint(canCapture = false, reason = why), "该提示 ✓")
        assertFalse(ScreenCaptureHint.shouldShowHint(canCapture = true, reason = ""), "能采就别提示 ✓")
        assertFalse(
            ScreenCaptureHint.shouldShowHint(canCapture = false, reason = "  "),
            "**没有原因就别显示** ✗ —— 一句「出不来」不告诉用户去哪儿，等于吓唬人",
        )
    }

    @Test
    fun `按钮只在执行端说那一页真能解决时才给`() {
        assertTrue(
            ScreenCaptureHint.shouldShowButton(canCapture = false, canOpenScreenSettings = true),
            "macOS 上那一页真能解决 → 给 ✓",
        )
        assertFalse(
            ScreenCaptureHint.shouldShowButton(canCapture = false, canOpenScreenSettings = false),
            "**没有那一页就别给** ✗（按了没用比没有按钮更糟）",
        )
        assertFalse(
            ScreenCaptureHint.shouldShowButton(canCapture = true, canOpenScreenSettings = true),
            "能采的时候不该有「去开权限」✓",
        )
    }

    @Test
    fun `文案带上原因本身`() {
        val t = ScreenCaptureHint.text(why)
        assertTrue(t.startsWith("画面出不来"), "先说人话发生了什么 ✓：$t")
        assertTrue(t.contains("屏幕录制"), "原因要原样带上（里面有去哪儿开 ✓）：$t")
    }
}
