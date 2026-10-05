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

/**
 * [`ConnectedDevices.reconcileOnStartup`] 的判据 ✓（2026-10-05 加 ✓，**用户实测逼出来的** ✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「client 客户端连接断开了，server 端**没有历史发现**，
 * >   浮窗和桌面的页面**都没有历史发现**」✓
 *
 * ## 实测复现的形态 ✓
 *
 * `kill -9` / 崩溃 / 断电 ⇒ `DaemonServer` 那个 `finally` **不跑** ✗ ⇒
 * ```
 *   connected.tsv    → 那台设备【还写着连着】✗（假的）
 *   clients.count    → 还是 1 ✗ ⇒ 浮窗角标永远显示 1
 *   connections.tsv  → 空的 ✗ ⇒ 一条历史都没有
 * ```
 *
 * ⚠️ 这一组钉的是两件事 ✓：**假话要被改成真话**（清掉）✓，
 * 而**线索不许被扔掉**（补一笔进历史 ✓）—— 后者正是用户要的那个"历史发现" ✓。
 */
class ConnectedDevicesReconcileTest {

    private fun e(id: String, why: String = "") =
        ConnectedDevices.Entry(id, "TOKEN", 1_700_000_000L, why)

    @Test
    fun `崩溃留下的残留：清掉"现在连着"，但补一笔进历史`(@TempDir home: Path) {
        // 模拟"服务被 kill -9 之前那一刻"的现场 ✓
        ConnectedDevices.writeLive(home, listOf(e("dev-A"), e("dev-B")))
        assertEquals(2, ConnectedDevices.readLive(home).size, "前置条件：现场有 2 条残留")

        val n = ConnectedDevices.reconcileOnStartup(home)

        assertEquals(2, n, "该报告清掉了 2 条")
        assertEquals(0, ConnectedDevices.readLive(home).size, "★ 「现在连着」必须清空 —— 刚起的进程必然是 0 个 ✓")
        val hist = ConnectedDevices.readHistory(home)
        assertEquals(2, hist.size, "★ 两条都要进历史 —— 线索不许静默丢掉 ✗")
        assertTrue(hist.all { it.reason == "服务重启" }, "理由要写「服务重启」：${hist.map { it.reason }}")
        assertEquals(setOf("dev-A", "dev-B"), hist.map { it.deviceId }.toSet(), "设备 id 要原样留着")
    }

    @Test
    fun `干净启动：什么都不动`(@TempDir home: Path) {
        // 上一次是正常退出的 ⇒ connected.tsv 本来就是空的 ✓
        val n = ConnectedDevices.reconcileOnStartup(home)
        assertEquals(0, n, "没有残留就不该报告")
        assertEquals(0, ConnectedDevices.readHistory(home).size, "★ 不许凭空写历史 ✗（那也是一种撒谎 ✓）")
    }

    @Test
    fun `历史里已有的那条不会被搅乱`(@TempDir home: Path) {
        // 上一次正常断开记了一笔 ✓，然后服务崩了、又留了一条残留 ✓
        ConnectedDevices.appendHistory(home, e("dev-old", why = "断开"))
        ConnectedDevices.writeLive(home, listOf(e("dev-new")))

        ConnectedDevices.reconcileOnStartup(home)

        val hist = ConnectedDevices.readHistory(home)
        assertEquals(2, hist.size, "旧的那笔要留着，新的那笔要补上：$hist")
        assertTrue(hist.any { it.deviceId == "dev-old" && it.reason == "断开" }, "旧那笔被改了 ✗：$hist")
        assertTrue(hist.any { it.deviceId == "dev-new" && it.reason == "服务重启" }, "新那笔没补上 ✗：$hist")
    }

    @Test
    fun `跑两次不会重复记账`(@TempDir home: Path) {
        ConnectedDevices.writeLive(home, listOf(e("dev-A")))
        assertEquals(1, ConnectedDevices.reconcileOnStartup(home))
        assertEquals(0, ConnectedDevices.reconcileOnStartup(home), "第二次该报 0")
        assertEquals(1, ConnectedDevices.readHistory(home).size, "★ 不许记两遍 ✗：${ConnectedDevices.readHistory(home)}")
    }
}
