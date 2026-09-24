package dev.aircontrol.daemon

import java.io.ByteArrayOutputStream
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 日志时间戳。
 *
 * 这条规则是**真吃过亏**才加的 ✓：没有时间戳时，`tail` 出来的可能是几分钟前那一次 ✓ ——
 * 我就是这么被骗了一轮 ✓。判据就两条：**日志要盖上 ✓、卡片不能歪 ✗**。
 */
class LogStampTest {

    private val at = LocalTime.of(12, 3, 41)

    @Test
    fun `日志行盖上时间`() {
        assertEquals("12:03:41 [daemon] 下载完成", LogStamp.stamped("[daemon] 下载完成", at))
    }

    /** ★ 卡片/二维码那些**不能盖** ✗ —— 盖了框就歪了 ✓。 */
    @Test
    fun `卡片和别的输出原样放过`() {
        assertNull(LogStamp.stamped("  ║ 连接码    1234  ║", at))
        assertNull(LogStamp.stamped("  新设备首次连接时，需要…", at))
        assertNull(LogStamp.stamped("", at))
    }

    @Test
    fun `流里按整行处理，半行不打章`() {
        val out = ByteArrayOutputStream()
        val s = StampingStream(out)
        s.write("[daemon] 第一行\n".toByteArray())
        s.write("[daemon] 第二".toByteArray())   // 半行 → 先不打
        s.write("行\n".toByteArray())            // 补齐 → 打
        val text = out.toString("UTF-8")
        val lines = text.trimEnd().split("\n")
        assertEquals(2, lines.size, "应当正好两行：$text")
        assert(lines[0].endsWith("[daemon] 第一行")) { "第一行不对：${lines[0]}" }
        assert(lines[1].endsWith("[daemon] 第二行")) { "第二行不对：${lines[1]}" }
        assert(lines.all { it.matches(Regex("\\d{2}:\\d{2}:\\d{2} .*")) }) { "每行都该有时间：$text" }
    }

    @Test
    fun `卡片那几行穿过流也不盖`() {
        val out = ByteArrayOutputStream()
        val s = StampingStream(out)
        s.write("  ║ 连接码 1234 ║\n[daemon] x\n".toByteArray())
        // ⚠️ 用 `trimEnd()` 而不是 `trim()` ✗✓ —— 第一版用了 `trim()` ✓，
        // 把卡片行的**行首空格**吃掉了 ✓，于是测试自己红了 ✓（代码是对的 ✓）。
        val lines = out.toString("UTF-8").trimEnd().split("\n")
        assertEquals("  ║ 连接码 1234 ║", lines[0], "卡片行不能被改 ✓（行首空格也算内容 ✓）")
        assert(lines[1].endsWith("[daemon] x"))
    }
}
