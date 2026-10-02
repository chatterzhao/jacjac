package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ⚠️⚠️ **`render` 写出去的东西，`parse` 必须【原样读回来** ✓**】** ✗✓（2026-10-01 加 ✓）。
 *
 * ## 为什么专门为这件事写一条 ✗
 *
 * **因为它真的漏过** ✓，**而且漏了很久没人发现** ✗✓：
 * [InputStateFile.render] **一直在写** `screen` ／ `screen-settings` ✓，
 * **而 [InputStateFile.parse] 【一个都没读** ✗**】** ✓ ⇒
 * **界面拿到的永远是 `screenOk = true`** ✗ ⇒
 * **「录屏」那一行【永远是 ✅** ✗✓**】** ✓ ——
 * **哪怕用户明明没授权** ✗（**用户就是这么报的** ✓：
 * 「录屏与系统录音、辅助功能都没授权，但是 Server服务端显示录屏授权了」✓）。
 *
 * ⚠️ **为什么老的单测没逮到它** ✗：**因为老的单测【只测了 `parse` 这一侧** ✓ ——
 * 它手写一段文本喂进去 ✓，**而那正好是 parse 认得的格式** ✓ ⇒
 * **"写"和"读"谁都没跟对方对过账** ✗✓。
 *
 * ⇒ **所以这一条【故意从 `render` 出发** ✓**】** ✓：
 * **凡是写出去的字段，都得能被读回来** ✓ —— **这才叫往返 ✓**。
 */
class InputStateRoundTripTest {

    @Test
    fun `写出去的东西必须原样读回来`() {
        val original = InputStateFile.InputState(
            clickOk = true,
            clickReason = "能点 ✓",
            textOk = false,
            textReason = "打不出字 ✗",
            settingsUrl = "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility",
            screenOk = false,
            screenReason = "抓不到画面 ✗",
            screenSettingsUrl = "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture",
            platform = "macos",
        )
        val back = InputStateFile.parse(InputStateFile.render(original))
        assertEquals(original, back, "render → parse 必须是恒等 —— 少读一个字段就是 Bug")
    }

    @Test
    fun `screen 那两项【以前是漏读的】，现在必须读回来`() {
        val s = InputStateFile.InputState(
            clickOk = true, clickReason = "",
            textOk = true, textReason = "",
            settingsUrl = null,
            screenOk = false,
            screenReason = "抓不到画面 ✗",
            screenSettingsUrl = "https://example.invalid/screen",
            platform = "windows",
        )
        val back = InputStateFile.parse(InputStateFile.render(s))!!
        assertFalse(back.screenOk, "写的是 false，读回来就不许是 true ✗（那正是那个老 Bug ✓）")
        assertEquals("抓不到画面 ✗", back.screenReason)
        assertEquals("https://example.invalid/screen", back.screenSettingsUrl)
        assertEquals("windows", back.platform)
    }

    @Test
    fun `老文件里没有 screen 那两行时，不许默认成已授权`() {
        // 这就是 2026-10-01 之前 render 写出来的样子（只有 click/text/settings）。
        val old = "click\tok\t能点\ntext\tok\t能打字\n"
        val back = InputStateFile.parse(old)!!
        assertFalse(
            back.screenOk,
            "缺了 screen 那一行 ⇒ 只可能是「不知道」⇒ 不许算成已授权 ✗" +
                "（和本仓那条老规矩一致：不知道 ≠ 已授权）",
        )
        assertEquals("", back.platform, "老文件没有 platform ⇒ 空串（不认识这个系统），不许默认成 macos ✗")
    }

    @Test
    fun `platform 不是 macos 的时候不许硬套 macOS 那套说法`() {
        val s = InputStateFile.InputState(
            clickOk = true, clickReason = "",
            textOk = true, textReason = "",
            settingsUrl = null,
            screenOk = true, screenReason = "看得到 ✓",
            screenSettingsUrl = null,
            platform = "windows",
        )
        val back = InputStateFile.parse(InputStateFile.render(s))!!
        assertEquals("windows", back.platform)
        assertNull(back.screenSettingsUrl, "Windows 上不该有 macOS 那个设置页链接 ✗")
    }
}
