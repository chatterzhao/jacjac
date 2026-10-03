package dev.aircontrol.daemon.desktop

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 「连了几个」这个数 + 浮窗角标的判据 ✓（2026-10-03 加 ✓）。
 *
 * ⚠️ 这一组钉的是**一件事**：**"不知道"不许冒充 0** ✗✓ ——
 * 用户要的是「**0 代表没有**」✓，那得是**真的 0** ✓；
 * 把"文件读不出来"显示成 `● 0` 就是**撒谎** ✓（而界面上看不出是错的 ✗，正是本仓最怕的那类 ✓）。
 */
class ConnectCountTest {

    @Test
    fun `写出去的一行能原样读回来`() {
        assertEquals(3, ConnectCount.parse(ConnectCount.render(3)))
        assertEquals("3", ConnectCount.render(3))
        assertEquals(0, ConnectCount.parse(ConnectCount.render(0)))
    }

    @Test
    fun `坏行一律是"不知道"，不是 0`() {
        assertNull(ConnectCount.parse(""), "空文件 = 不知道 ✓（不是 0 ✗）")
        assertNull(ConnectCount.parse("   "), "全空白 = 不知道 ✓")
        assertNull(ConnectCount.parse("abc"), "不是数 = 不知道 ✓")
        assertNull(ConnectCount.parse("-1"), "负数 = 不知道 ✓（连接数不可能是负的 ✓）")
        assertNull(ConnectCount.parse("1.5"), "小数 = 不知道 ✓")
    }

    @Test
    fun `文件往返：写进去、读出来`(@TempDir home: Path) {
        ConnectCount.write(home, 2)
        assertEquals(2, ConnectCount.read(home))
        ConnectCount.write(home, 0)
        assertEquals(0, ConnectCount.read(home), "0 要能读成 0 ✓（别和「不知道」混 ✗）")
    }

    @Test
    fun `文件不在 = 不知道（不是 0）`(@TempDir home: Path) {
        assertNull(ConnectCount.read(home), "压根没这个文件 ⇒ 不知道 ✓（不许当成 0 ✗）")
    }

    @Test
    fun `文件内容被写坏 = 不知道，且不抛`(@TempDir home: Path) {
        Files.writeString(home.resolve(ConnectCount.FILE_NAME), "坏了")
        assertNull(ConnectCount.read(home))
    }

    @Test
    fun `文件名与目录约定`(@TempDir home: Path) {
        assertEquals(home.resolve("clients.count"), ConnectCount.file(home))
        assertEquals("clients.count", ConnectCount.FILE_NAME)
    }

    @Test
    fun `角标：0 就说 0，不知道就说不知道`() {
        assertEquals("● 0", StatusFloater.badgeText(0), "用户口径：**0 代表没有** ✓")
        assertEquals("● 2", StatusFloater.badgeText(2))
        assertEquals("● ?", StatusFloater.badgeText(null), "不知道就显示 ? ✓ —— **不许冒充 0** ✗")
    }
}
