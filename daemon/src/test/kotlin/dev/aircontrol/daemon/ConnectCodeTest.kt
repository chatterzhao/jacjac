package dev.aircontrol.daemon

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * **连接码"二选一"这条规则** ✓✓（2026-09-25 加）。
 *
 * 分两层测 ✓：
 * ① 用**假码源**验状态机的转换 ✓（谁被生成、谁被作废 ✓）—— 快、确定 ✓
 * ② 用**真的** `PinCode` / `PermCode` 验一件事 ✓✓：切换之后**旧码真的连不上** ✓
 *    ⚠️ 这条是**安全**断言 ✓，不是 UI 断言 ✓ —— 用户看到的是"灰色 + 提示失效" ✓，
 *    要是旧码其实还能连 ✗，那就成了"以为失效了、其实没失效" ✓，比没有这个功能更糟 ✓。
 */
class ConnectCodeTest {

    /** 记下谁被调用过 ✓ —— 状态机的转换全靠它才看得见 ✓。 */
    private class FakeSource : CodeSource {
        val calls = mutableListOf<String>()
        var tempCount = 0
        var permCount = 0
        override fun newTemp(): String {
            calls += "newTemp"
            return "T${++tempCount}"
        }
        override fun newPerm(): String {
            calls += "newPerm"
            return "P${++permCount}"
        }
        override fun dropPerm() {
            calls += "dropPerm"
        }
    }

    @Test
    fun `默认是临时码，且一上来就有一个码`() {
        val src = FakeSource()
        val code = ConnectCode(src)
        assertEquals(CodeMode.TEMP, code.mode, "默认必须是临时码 ✓（用户明确要求 ✓）")
        assertEquals("T1", code.current, "一上来就该有一个能用的码 ✓")
    }

    @Test
    fun `切到永久码会生成永久码并作废临时码`() {
        val src = FakeSource()
        val code = ConnectCode(src)
        val shown = code.switchTo(CodeMode.PERM)
        assertEquals(CodeMode.PERM, code.mode)
        assertEquals("P1", shown, "显示的应该是永久码 ✓")
        assertTrue(src.calls.contains("newPerm"), "要生成新的永久码 ✓")
        assertTrue(
            src.calls.count { it == "newTemp" } >= 2,
            "临时码必须**换一个新的**（= 旧的作废 ✓），调用序列：${src.calls}",
        )
    }

    @Test
    fun `切回临时码会把永久码删掉`() {
        val src = FakeSource()
        val code = ConnectCode(src)
        code.switchTo(CodeMode.PERM)
        src.calls.clear()
        val shown = code.switchTo(CodeMode.TEMP)
        // T1 是 init 生成的 ✓；切到永久码时"作废临时码"又生成 T2 ✓；切回来再生成 T3 ✓。
        // ⚠️ 这个数字（T3 而不是 T2）**是第一次跑测试时才发现的** ✓ —— 我原来的预期写错了 ✗，
        // 代码是对的 ✓：每次切换都会**重新生成** ✓（正合用户那句"下次再选中就重新生成" ✓）。
        assertEquals("T3", shown, "切回来应该是一个**新**临时码 ✓（不是原来那个 ✓）")
        assertTrue(src.calls.contains("dropPerm"), "永久码必须被**删掉** ✓（不能只置灰 ✗）")
    }

    @Test
    fun `刷新只重新生成当前选中的那个`() {
        val src = FakeSource()
        val code = ConnectCode(src)
        code.refresh()
        assertEquals("T2", code.current, "临时码模式下刷新 → 换一个新的临时码 ✓")
        code.switchTo(CodeMode.PERM)
        src.calls.clear()
        code.refresh()
        assertEquals("P2", code.current, "永久码模式下刷新 → 换一个新的永久码 ✓")
        assertFalse(src.calls.contains("newTemp"), "刷新不该顺手换掉另一个 ✗：${src.calls}")
    }

    @Test
    fun `用真的码验一遍：切换之后旧码真的连不上`() {
        val home = Files.createTempDirectory("ac-connect-code")
        val pin = PinCode()
        val code = ConnectCode.real(home, pin)
        val oldTemp = code.current

        // 切到永久码 → 旧临时码必须**连不上** ✓
        val permCode = code.switchTo(CodeMode.PERM)
        assertFalse(
            pin.verify(oldTemp),
            "切到永久码之后，**旧临时码还必须能连** ✗ —— 那就是安全问题，不是 UI 问题",
        )
        assertTrue(permCode.isNotBlank(), "永久码得是个真码 ✓")

        // 切回临时码 → 永久码必须被删掉（文件都不该在 ✓）
        code.switchTo(CodeMode.TEMP)
        assertFalse(
            home.resolve("perm-code.tsv").toFile().exists(),
            "切回临时码之后，永久码必须**真被删掉** ✓（文件还留着就是没删 ✗）",
        )
        assertNotEquals(oldTemp, code.current, "切回来也要是新的 ✓")
    }
}
