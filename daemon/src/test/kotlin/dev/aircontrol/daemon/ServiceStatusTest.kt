package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.ServiceStatus
import dev.aircontrol.daemon.desktop.ServiceStatus.CloseAction
import dev.aircontrol.daemon.desktop.ServiceStatus.Launch
import dev.aircontrol.daemon.desktop.ServiceStatus.PidRecord
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「服务进程在不在跑」的判据 —— 桌面Server服务端窗口整套逻辑都挂在这一条上。
 *
 * 两个方向答错都要命 ✓（两条都各有用例钉着 ✓）：
 * - 明明在跑却说没跑 → 又起一个 ✗ → 两个进程抢同一个端口和状态目录 ✓
 * - 明明没跑却说在跑 → 只开窗口 ✗ → 用户对着连不上的窗口 ✓
 */
class ServiceStatusTest {

    private val sample = PidRecord(pid = 4321, port = 8080, startedAtMs = 1_700_000_000_000, version = "0.1.67")
    private fun tempFile(): File = File.createTempFile("service-status-test", ".pid").apply { deleteOnExit() }

    @Test
    fun `写出来的能读回来（逐字段）`() {
        val text = ServiceStatus.render(sample)
        assertEquals(sample, ServiceStatus.parse(text), "往返必须逐字段相同：$text")
        assertTrue(text.contains('\t'), "是制表符分隔的一行（人能 cat 着看 ✓）：$text")
        assertFalse(text.contains('\n'), "只能是一行：$text")
    }

    /** ★ 坏行一律当作"没有" ✓ —— 宁可不认，也不要拿半条记录去猜 ✗。 */
    @Test
    fun `坏记录一律当成没有`() {
        assertNull(ServiceStatus.parse(""), "空文件")
        assertNull(ServiceStatus.parse("4321\t8080"), "字段不够")
        assertNull(ServiceStatus.parse("abc\t8080\t123"), "pid 不是数")
        assertNull(ServiceStatus.parse("0\t8080\t123"), "pid 必须是正的")
        // ⚠️⚠️ **`port == 0` 【是合法的** ✓**】**（2026-10-01 放宽，**踩过才改的** ✓）——
        // 这条原来断言它非法 ✗。**它不是"端口 0"** ✓，是「**这条记录不适用端口**」✓：
        // Server服务端窗口（`admin.pid` ✓）也复用这个记录 ✓，**而窗口压根没有端口** ✗
        //（它是去 attach 服务那个 ✓）。
        //
        // ⚠️ **为什么非改不可** ✗✓：原来那句是 `port !in 1..65535 ⇒ null` ✓ ⇒
        // **窗口那条记录整条解析不出来** ✗ ⇒ 「起新的先关旧的」读不到旧 pid ⇒
        // **一个都没关** ✗✓（端到端实测：跑一次测试漏 6 个窗口 ✗）。
        assertNotNull(ServiceStatus.parse("4321\t0\t123"), "端口 0 = 不适用，是合法的")
        assertNull(ServiceStatus.parse("4321\t70000\t123"), "端口越界")
        assertNull(ServiceStatus.parse("   "), "只有空白")
    }

    @Test
    fun `文件里多出几行也只认第一行`() {
        val text = ServiceStatus.render(sample) + "\n后面这些是别人写的垃圾\n"
        assertEquals(sample, ServiceStatus.parse(text))
    }

    /** ★ 陈旧记录：文件还在、进程早没了 → **必须新起一个** ✗（否则用户永远连不上 ✓）。 */
    @Test
    fun `pid 已经死了就新起服务，而不是当作在跑`() {
        assertEquals(
            Launch.START_SERVICE,
            ServiceStatus.decide(sample, pidAlive = false, ourService = false),
            "kill -9 / 断电 / 任务管理器强杀之后，文件都还在 ✓ —— 只信它就会永远连不上 ✗",
        )
    }

    @Test
    fun `活着且端口应答才粘上去（绝不起第二个）`() {
        assertEquals(Launch.ATTACH, ServiceStatus.decide(sample, pidAlive = true, ourService = true))
    }

    /** pid 活着但端口没应答 = 正在启动 / 卡住 ✓ → 等一等，而不是又起一个 ✗。 */
    @Test
    fun `活着但端口不应答 —— 连上去等，别急着重启`() {
        assertEquals(Launch.ATTACH_WAIT, ServiceStatus.decide(sample, pidAlive = true, ourService = false))
    }

    @Test
    fun `压根没有记录就新起`() {
        assertEquals(Launch.START_SERVICE, ServiceStatus.decide(null, pidAlive = false, ourService = false))
        // 没有记录时，就算端口碰巧有人应答（别人的程序占了 8080），也不该"粘"上去 ✗
        assertEquals(Launch.ATTACH, ServiceStatus.decide(null, pidAlive = true, ourService = true))
    }

    @Test
    fun `关闭：这次选的最优先，其次才是记住的`() {
        assertEquals(CloseAction.QUIT_SERVICE, ServiceStatus.decideClose(remembered = null, justChosen = CloseAction.QUIT_SERVICE))
        assertEquals(CloseAction.CLOSE_WINDOW_ONLY, ServiceStatus.decideClose(remembered = CloseAction.QUIT_SERVICE, justChosen = CloseAction.CLOSE_WINDOW_ONLY), "这次的选择要盖过记住的 ✓")
        assertEquals(CloseAction.QUIT_SERVICE, ServiceStatus.decideClose(remembered = CloseAction.QUIT_SERVICE, justChosen = null), "记住过就别再问 ✓")
        assertNull(ServiceStatus.decideClose(remembered = null, justChosen = null), "都没选过 → 必须问 ✓（就是用户要的那一问 ✓）")
    }

    /** ★ 退出时**只清自己的**记录 ✗ —— 否则先退的那个会把后起那个的记录删掉 ✓。 */
    @Test
    fun `退出只清自己的记录，不动别人的`() {
        val f = tempFile()
        ServiceStatus.write(f, sample)
        assertFalse(ServiceStatus.clearIfOurs(f, pid = 9999), "不是自己的：不该删 ✓")
        assertTrue(f.isFile, "别人的记录必须还在 ✓")
        assertTrue(ServiceStatus.clearIfOurs(f, pid = sample.pid), "是自己的：删掉 ✓")
        assertFalse(f.isFile, "该删掉 ✓")
        // 文件本来就不在时也不能炸 ✓
        assertFalse(ServiceStatus.clearIfOurs(f, pid = sample.pid))
    }

    @Test
    fun `写文件会建目录，读不存在的文件是 null`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "ac-service-status-${System.nanoTime()}")
        val f = File(dir, ServiceStatus.FILE_NAME)
        assertNull(ServiceStatus.read(f), "文件还没写 → null ✓")
        ServiceStatus.write(f, sample)
        assertEquals(sample, ServiceStatus.read(f), "写好了能读回来 ✓")
        dir.deleteRecursively()
    }

    @Test
    fun `端口探测：没人听就是 false（不能抛）`() {
        // 用一个**几乎不可能**被占的端口 ✓（真被占了也就是 false→true 的差别，断言只要求"不抛" ✓）
        val r = runCatching { ServiceStatus.portAnswers(port = 1, timeoutMs = 200) }
        assertTrue(r.isSuccess, "探测不能抛异常（它在启动路径上 ✓）：${r.exceptionOrNull()}")
    }

    // ── 「别起第二个」这条策略 ────────────────────────────────────────────────

    @Test
    fun `有活实例时应当拒绝启动（策略只有一份，来自 decide）`() {
        assertTrue(ServiceStatus.shouldRefuseStart(sample, pidAlive = true, ourService = true), "活着且在应答 → 拒绝 ✓")
        assertTrue(ServiceStatus.shouldRefuseStart(sample, pidAlive = true, ourService = false), "活着但端口没应答 → 也算占着（在启动 / 卡住）→ 拒绝 ✓")
        assertFalse(ServiceStatus.shouldRefuseStart(sample, pidAlive = false, ourService = false), "陈旧记录 → 不拦，让新的起 ✓")
        assertTrue(ServiceStatus.shouldRefuseStart(null, pidAlive = true, ourService = true), "没有记录 → 不拦 ✓")
    }

    /**
     * ★ **绝不覆盖活实例的记录** —— 真机踩出来的那条（2026-09-24）：
     * 第二个实例同 home 起，先覆盖第一个的记录 ✗、再绑定失败退出并把它删掉 ✓
     * → 第一个还在监听，`daemon status` 却说"没在跑" ✗，Server服务端窗口据此会去起第二个 ✗。
     */
    @Test
    fun `writeIfFree 不覆盖活实例的记录`() {
        val f = tempFile()
        val first = PidRecord(pid = 1111, port = 8080, startedAtMs = 1, version = "0.1.67")
        ServiceStatus.write(f, first)

        // 1111 活着且端口应答 → 第二个（2222）不许写 ✓
        val ok = ServiceStatus.writeIfFree(
            f, PidRecord(pid = 2222, port = 8080, startedAtMs = 2, version = "0.1.67"),
            alive = { it.pid == 1111L }, portAnswers = { true },
        )
        assertFalse(ok, "有活实例时必须拒绝 ✓")
        assertEquals(first, ServiceStatus.read(f), "第一个的记录必须原封不动 ✓")
    }

    @Test
    fun `writeIfFree 允许接管陈旧记录，也允许写自己的`() {
        val f = tempFile()
        ServiceStatus.write(f, PidRecord(pid = 1111, port = 8080, startedAtMs = 1, version = "0.1.67"))
        val mine = PidRecord(pid = 2222, port = 8080, startedAtMs = 2, version = "0.1.67")

        // 1111 已经死了 → 允许接管 ✓（这正是"上次没退干净"之后的正常启动 ✓）
        assertTrue(ServiceStatus.writeIfFree(f, mine, alive = { false }, portAnswers = { false }), "陈旧记录该被接管 ✓")
        assertEquals(mine, ServiceStatus.read(f))

        // 记录就是自己的（重启场景里 pid 相同不可能，但逻辑上不该自我拒绝 ✓）
        assertTrue(ServiceStatus.writeIfFree(f, mine, alive = { true }, portAnswers = { true }), "自己的记录可以刷新 ✓")

        // 压根没有记录 → 直接写 ✓
        val g = tempFile()
        assertTrue(ServiceStatus.writeIfFree(g, mine, alive = { true }, portAnswers = { true }))
        assertEquals(mine, ServiceStatus.read(g))
    }

    // ── ★★ pid 复用：**"这个 pid 活着"不等于"那个进程是我们的"** ✗✓ ────────────────
    //
    // 2026-09-29 在真机上逮到（Windows 上点「一起退出服务进程」之后 ✓）：Windows 没有 SIGTERM ✓，
    // `ProcessHandle.destroy()` 落到 `TerminateProcess`（硬杀）✓ ⇒ 服务那边的
    // `addShutdownHook { clearIfOurs(...) }` **一行都不跑** ✓ ⇒ `service.pid` **留在原地** ✓。
    //
    // 而那个 pid 一旦被**别的程序**领走 ✓，只问"pid 活着吗"就会答"在跑" ✗ ⇒
    // Server服务端窗口**不起服务** ✗、`Main` 还会 `exitProcess(3)` **拒绝启动** ✗
    // ⇒ 用户双击之后**屏幕上什么都没有** ✗✓（正是这个项目最怕的那一幕 ✓）。
    //
    // 解药：记录里有 `startedAtMs` ✓，跟进程真实启动时刻对一下就识破了 ✓（对不上 = 这个号换人了 ✓）。

    @Test
    fun `pid 复用被识破：启动时刻对不上就不算我们的`() {
        val me = ProcessHandle.current()
        val real = me.info().startInstant().orElse(null)
        assertNotNull(real, "本进程必须拿得到启动时刻，否则这条验不了 ✓")
        val now = System.currentTimeMillis()

        assertTrue(
            ServiceStatus.pidAlive(PidRecord(me.pid(), 8080, real.toEpochMilli(), "x")),
            "记录里写的就是这个进程的真实启动时刻 → 是我们的 ✓",
        )
        assertFalse(
            ServiceStatus.pidAlive(PidRecord(me.pid(), 8080, now - 3_600_000, "x")),
            "★ 同一个 pid、但记录说它 1 小时前就起了 —— 那时这个进程还不存在 ✓ ⇒ 号被复用了 ✓",
        )
        assertTrue(
            ServiceStatus.pidAlive(PidRecord(me.pid(), 8080, 0, "x")),
            "老记录没填 startedAtMs → **不猜**，维持原来的判法 ✓（宁可维持现状，也别凭猜把真在跑的服务判死 ✗）",
        )
        assertFalse(ServiceStatus.pidAlive(null), "没有记录不算在跑 ✓")
        assertFalse(ServiceStatus.pidAlive(PidRecord(-1, 8080, 0, "x")), "非法 pid ✓")
    }

    /** ★ 这条钉的是**用户看到的那一幕** ✗✓：pid 一被复用，双击就没反应。 */
    @Test
    fun `陈旧记录碰上 pid 复用 —— 也必须敢起服务，不许拒绝启动`() {
        val rec = PidRecord(ProcessHandle.current().pid(), 8080, System.currentTimeMillis() - 3_600_000, "0.2.0")
        val alive = ServiceStatus.pidAlive(rec)
        assertFalse(alive, "号被复用了 ⇒ 不算在跑 ✓")
        assertEquals(Launch.START_SERVICE, ServiceStatus.decide(rec, alive, ourService = false), "必须新起一个 ✓")
        assertFalse(
            ServiceStatus.shouldRefuseStart(rec, alive, ourService = false),
            "★ 真 bug 的回归守卫：以前这里返回 true ⇒ 拒绝启动 ⇒ 双击后屏幕上什么都没有 ✗",
        )
    }

    /**
     * ★★ **本 bug 的回归用例** ✓✓（2026-10-02 ✓）：「记录陈旧 / 压根没记录」但
     * **端口上是我们的活服务** ⇒ 必须**连上去**（ATTACH），**不许再起一个** ✗。
     *
     * 旧代码在这里判 START_SERVICE ✗ ⇒ 新起的绑不上端口、**退出前却把记录覆盖掉** ✗
     * ⇒ 界面说"没在跑" ⇒ 用户再点 ⇒ 又起 ✗✗ ⇒「**启动无数个 Server服务端**」✓（用户点名的 ✓）。
     * ⚠️ 这条判据只有在第三个参数是 [ServiceStatus.ourServiceAnswers] 时才有意义 ✓ ——
     * 换成裸 TCP 探测就会把"别人的程序"也算成自己人 ✗（见上面那条刻意的用例 ✓）。
     */
    @Test
    fun `记录陈旧但我们的服务在跑时 要连上去 不许再起一个`() {
        assertEquals(
            Launch.ATTACH,
            ServiceStatus.decide(sample, pidAlive = false, ourService = true),
            "端口上明明有我们的服务（要本地令牌才答得出 ✓）⇒ 连它 ✓，别再起 ✗",
        )
        assertEquals(
            Launch.ATTACH,
            ServiceStatus.decide(null, pidAlive = false, ourService = true),
            "连记录都没有、但端口上是我们的服务 ⇒ 同样连它 ✓（这正是「无数个」的入口 ✗）",
        )
    }
}
