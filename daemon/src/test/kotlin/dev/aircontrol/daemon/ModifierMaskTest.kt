package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.HostInput
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 修饰键名 → `CGEventFlags` 位。
 *
 * ## 为什么这几个数字要单独钉住
 *
 * `Shift+Tab` 和 `Tab` 在 TUI 里常常是**相反方向**（切换焦点 / 反向切换 ✗→✓），
 * `Ctrl+C`、`Cmd+W` 更是完全不同的操作 ✗。位算错了不会报错 —— **只会变成另一个操作** ✗，
 * 而"按了之后对面做了别的事"是最难查的一类问题。
 *
 * 数值取自 Apple 头文件（`NSEvent.ModifierFlags`）：shift=1<<17、control=1<<18、
 * option=1<<19、command=1<<20。
 */
class ModifierMaskTest {

    @Test
    fun `单个修饰键的位`() {
        assertEquals(1L shl 17, HostInput.modifierMask(listOf("shift")))
        assertEquals(1L shl 18, HostInput.modifierMask(listOf("ctrl")))
        assertEquals(1L shl 19, HostInput.modifierMask(listOf("alt")))
        assertEquals(1L shl 20, HostInput.modifierMask(listOf("cmd")))
    }

    @Test
    fun `多个修饰键按位或起来`() {
        val both = HostInput.modifierMask(listOf("shift", "cmd"))
        assertEquals((1L shl 17) or (1L shl 20), both)
        // 三个一起也要对（顺序不影响结果）
        assertEquals(both, HostInput.modifierMask(listOf("cmd", "shift")))
    }

    @Test
    fun `大小写与别名都认`() {
        assertEquals(HostInput.modifierMask(listOf("shift")), HostInput.modifierMask(listOf("SHIFT")))
        assertEquals(HostInput.modifierMask(listOf("shift")), HostInput.modifierMask(listOf(" Shift ")))
        assertEquals(HostInput.modifierMask(listOf("ctrl")), HostInput.modifierMask(listOf("control")))
        assertEquals(HostInput.modifierMask(listOf("alt")), HostInput.modifierMask(listOf("option")))
        assertEquals(HostInput.modifierMask(listOf("cmd")), HostInput.modifierMask(listOf("command")))
    }

    /** ⚠️ 认不出的名字**忽略**，不报错：多一个不认识的修饰键不该让整次按键失败 ✗。 */
    @Test
    fun `认不出的名字被忽略而不是抛错`() {
        assertEquals(0L, HostInput.modifierMask(listOf("hyper")))
        assertEquals(HostInput.modifierMask(listOf("shift")), HostInput.modifierMask(listOf("shift", "hyper")))
        assertEquals(0L, HostInput.modifierMask(emptyList()))
    }
}
