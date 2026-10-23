package dev.aircontrol.daemon.desktop

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertEquals("● 0 台设备", StatusFloater.badgeText(0), "用户口径：**0 代表没有** ✓")
        assertEquals("● 2 台设备", StatusFloater.badgeText(2))
        assertEquals("● 设备数未知", StatusFloater.badgeText(null), "不知道就说不知道 ✓ —— **不许冒充 0** ✗")
    }
}

/**
 * 浮窗**什么时候才该认定"服务没了"** ✓（2026-10-03 加 ✓，真机跑出来的 bug ✓）。
 *
 * ⚠️ 现场：服务活着 ✓，浮窗却每次都立刻退出 ✗ —— 因为服务是「**先拉浮窗、后写
 * `service.pid`**」✓ ⇒ 第一秒读不到就自杀 ✓。
 */
class FloaterGraceTest {

    @Test
    fun `头几次读不到【不许】就走`() {
        assertFalse(StatusFloater.shouldGiveUp(0), "一次都没读不到 ⇒ 当然不走 ✓")
        assertFalse(StatusFloater.shouldGiveUp(1), "**第一秒读不到是正常的** ✗（服务还没写自述 ✓）")
        assertFalse(StatusFloater.shouldGiveUp(5), "启动窗口内（约 5 秒）也不许走 ✓")
    }

    @Test
    fun `攒够了才走 —— 但也不能永远不走`() {
        val n = StatusFloater.GIVE_UP_AFTER_TICKS
        assertFalse(StatusFloater.shouldGiveUp(n - 1), "差一次 ⇒ 还得再等等 ✓")
        assertTrue(StatusFloater.shouldGiveUp(n), "攒够 ${'$'}n 次 ⇒ 认定服务没了 ✓（不然用户关了服务它也不走 ✗）")
        assertTrue(StatusFloater.shouldGiveUp(n + 100), "再多也照走 ✓")
    }

    @Test
    fun `容忍窗口的量级（1 秒一跳）`() {
        assertTrue(
            StatusFloater.GIVE_UP_AFTER_TICKS in 30..180,
            "实测：拉浮窗到写下 service.pid 要 ~18 秒、全部就绪 ~35~40 秒 ✓ ⇒ 30 秒以下必然误判 ✗（踩过 ✓）（现在是 ${'$'}{StatusFloater.GIVE_UP_AFTER_TICKS} ✓）",
        )
    }
}
