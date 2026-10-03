package dev.aircontrol.daemon.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * [ConnectedDevices] 的判据 ✓（2026-10-03 加 ✓）。
 *
 * ⚠️ 这里钉的都是**"宁可少显示一条，也不显示一条错的"** ✗✓ 那条规矩 ——
 * 因为界面上**一条错行看不出是错的** ✓（本仓最怕的那类 ✗）。
 */
class ConnectedDevicesTest {

    private fun e(id: String, cred: String = "PERMANENT", at: Long = 1_700_000_000L, why: String = "") =
        ConnectedDevices.Entry(id, cred, at, why)

    @Test
    fun `写出去的一行能原样读回来`() {
        val line = ConnectedDevices.render(e("dev-1"))
        assertEquals(e("dev-1"), ConnectedDevices.parse(line))
    }

    @Test
    fun `用制表符分隔 —— 设备 id 里有空格也解得对`() {
        val line = ConnectedDevices.render(e("我的 手机 一号"))
        assertEquals("我的 手机 一号", ConnectedDevices.parse(line)?.deviceId)
    }

    @Test
    fun `字段不够 ⇒ 不知道，不是「一条空记录」`() {
        assertNull(ConnectedDevices.parse("dev-1\tPERMANENT"))
        assertNull(ConnectedDevices.parse("dev-1"))
        assertNull(ConnectedDevices.parse(""))
        assertNull(ConnectedDevices.parse("   \n"))
    }

    @Test
    fun `时间不是数 ⇒ 不知道`() {
        assertNull(ConnectedDevices.parse("dev-1\tPERMANENT\t不是时间"))
        assertNull(ConnectedDevices.parse("dev-1\tPERMANENT\t"))
    }

    @Test
    fun `设备 id 空的 ⇒ 不知道`() {
        assertNull(ConnectedDevices.parse("\tPERMANENT\t1700000000"))
        assertNull(ConnectedDevices.parse("  \tPERMANENT\t1700000000"))
    }

    @Test
    fun `文件往返：整体写进去、读出来还是那些`(@TempDir home: Path) {
        val list = listOf(e("a"), e("b", "TOKEN", 1_700_000_100L), e("c", "ONE_TIME", 1_700_000_200L))
        ConnectedDevices.writeLive(home, list)
        assertEquals(list, ConnectedDevices.readLive(home))
    }

    @Test
    fun `整体重写 —— 上一批留下的不会赖在里面`(@TempDir home: Path) {
        ConnectedDevices.writeLive(home, listOf(e("旧的"), e("也在")))
        ConnectedDevices.writeLive(home, listOf(e("新的")))
        assertEquals(listOf("新的"), ConnectedDevices.readLive(home).map { it.deviceId })
    }

    @Test
    fun `文件不在 ⇒ 空表（这里空表就是真话）`(@TempDir home: Path) {
        assertEquals(emptyList<ConnectedDevices.Entry>(), ConnectedDevices.readLive(home))
        assertEquals(emptyList<ConnectedDevices.Entry>(), ConnectedDevices.readHistory(home))
    }

    @Test
    fun `历史里一条坏行只丢那一条，别的照读`(@TempDir home: Path) {
        val f = ConnectedDevices.historyFile(home)
        Files.createDirectories(home)
        Files.writeString(
            f,
            "dev-1\tPERMANENT\t1700000000\t断开\n" +
                "坏行没有制表符\n" +
                "dev-2\tTOKEN\t1700000001\t断开\n",
        )
        assertEquals(listOf("dev-2", "dev-1"), ConnectedDevices.readHistory(home).map { it.deviceId })
    }

    @Test
    fun `历史：新的在前`(@TempDir home: Path) {
        ConnectedDevices.appendHistory(home, e("早", at = 1))
        ConnectedDevices.appendHistory(home, e("晚", at = 2))
        assertEquals(listOf("晚", "早"), ConnectedDevices.readHistory(home).map { it.deviceId })
    }

    @Test
    fun `历史有上限 —— 超了从头部丢，保留最新的`(@TempDir home: Path) {
        val n = ConnectedDevices.HISTORY_MAX + 20
        repeat(n) { ConnectedDevices.appendHistory(home, e("dev-$it", at = it.toLong())) }
        val got = Files.readAllLines(ConnectedDevices.historyFile(home)).size
        assertTrue(got <= ConnectedDevices.HISTORY_MAX, "历史行数应当被裁到上限内，实际 $got")
        // 最新的那条必须还在 ✓
        assertEquals("dev-${n - 1}", ConnectedDevices.readHistory(home).first().deviceId)
    }

    @Test
    fun `文件名与目录约定`(@TempDir home: Path) {
        assertEquals(home.resolve("connected.tsv"), ConnectedDevices.liveFile(home))
        assertEquals(home.resolve("connections.tsv"), ConnectedDevices.historyFile(home))
    }
}
