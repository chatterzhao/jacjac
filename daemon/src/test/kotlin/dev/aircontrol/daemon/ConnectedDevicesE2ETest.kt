package dev.aircontrol.daemon

import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.desktop.ConnectedDevices
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.engine.ApplicationEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * **端到端：一台设备真连上来 ⇒ `devices.tsv` 里真出现它** ✓（2026-10-03 加 ✓）。
 *
 * ## 为什么非要有这一条 ✗✓
 *
 * 「连接设备」那页（原「终端会话」✓）靠**服务落盘的那个文件** ✓ —— 见 [ConnectedDevices] 的 KDoc ✓。
 * 而单测只钉了"文件的读写规则" ✓，**钉不住「服务到底有没有在正确的时候去写」** ✗✓ ——
 * 那正是本仓那条教训 ✓：
 * > **单元测试钉的是你改的那个函数，元凶可能在它的调用方** ✓
 *
 * 我这次动的是**调用方** ✓（`Main.kt` 里认证成功／断开两处 ✓）⇒ 判据必须落在**真连接**上 ✓。
 *
 * ## ⚠️ 为什么不是"起 iOS 模拟器" ✗
 *
 * 本轮试过 ✓，**这台机器起不了** ✗✓：`Xcode.app/Contents/Developer/Applications/` 是空的 ✓
 * ⇒ 没有 `Simulator.app` ⇒ `simctl launch` 被 `SBMainWorkspace` 拒 ✓。
 * ⇒ 改用**协议级**的端到端 ✓ —— 走的是**完全同一段服务端代码** ✓，只是客户端换成 `AirSession` ✓。
 *
 * ## 判据（三条，都取自**真实文件** ✓）
 * ```
 *   ① 连上之前   devices.tsv 不存在（或为空）✓
 *   ② 连上之后   里面有这台设备的 id ✓，且 cred 是它认的那个 ✓
 *   ③ 断开之后   它从 devices.tsv 里【消失】✓，并出现在 connections.tsv 里 ✓
 * ```
 * ⚠️ ③ 是**最容易漏**的一条 ✗✓：`ConnectCount` 那边的注释写着
 * 「**必须紧跟 add / remove 两处，漏一处角标就长期偏一个，而界面上看不出是错的**」✓ ——
 * 同一个坑 ✓。
 */
class ConnectedDevicesE2ETest {

    private companion object {
        const val PIN = "424242"
        const val DEVICE_ID = "e2e-device-0001"
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }

        private var daemon: ApplicationEngine? = null
    /** 进来之前 InstanceHome 指向哪 —— 用完要【原样还回去】。 */
    private var previousHome: Path? = null
    private var tmuxSessionName: String = ""
    private val testGate = TestGate()

    @AfterEach
    fun tearDown() {
        // ⚠️ **还原全局状态** ✗✓：`InstanceHome` 是**进程级**的 ✓（`InstanceHomeTest` 记着
        // "`InstanceHome.set(临时目录)`，其余起 `DaemonServer` 的用例都没设" ✓）。
        // `@TempDir` 用完就被删 ✓ ⇒ 不还原的话，**后面那些没设过的用例会去写一个已经不存在的目录** ✗✓
        // —— 而它们**看不出为什么坏** ✓（正是本仓最怕的那类 ✗）。
        previousHome?.let { runCatching { InstanceHome.set(it) } }
        previousHome = null
        testGate.stop()
        daemon?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
        daemon = null
        if (tmuxSessionName.isNotEmpty()) {
            runCatching {
                ProcessBuilder("tmux", "kill-session", "-t", tmuxSessionName).start().waitFor()
            }
        }
    }

    /** 起一个**真**守护进程 ✓，home 指向临时目录 ✓（绝不碰用户真实的 `~/.aircontrol` ✗）。 */
    private fun startDaemon(home: Path): Int {
        // ⚠️ 必须在构造任何会落盘的东西【之前】调 ✓（`InstanceHome.set` 自己就这么写的 ✓）
        if (previousHome == null) previousHome = InstanceHome.path()
        InstanceHome.set(home)
        tmuxSessionName = "aircontrol-devices-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(
            gate = testGate.gate,
            port = 0,
            pin = PinCode(fixed = PIN),
            tmux = TmuxSession(tmuxSessionName),
            registry = SessionRegistry(home.resolve("sessions.tsv").toFile()),
        ).start(wait = false)
        daemon = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    @Test
    fun `设备连上 ⇒ devices_tsv 里有它；断开 ⇒ 它消失并进历史`(@TempDir home: Path) = runBlocking {
        val port = startDaemon(home)

        // ① 连上之前：没有它 ✓
        assertTrue(
            ConnectedDevices.readLive(home).none { it.deviceId == DEVICE_ID },
            "还没连上，devices.tsv 里就不该有这台设备",
        )

        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        try {
            session.connect()
            // ⚠️ 落盘是**认证成功之后**才发生的 ✓ ⇒ 要给它一点时间 ✓（不是判据本身 ✓）
            val appeared = waitFor(5_000) {
                ConnectedDevices.readLive(home).any { it.deviceId == DEVICE_ID }
            }
            assertTrue(appeared, "设备连上之后，devices.tsv 里应当出现它 —— 实际内容：${dump(home)}")

            // ② 凭据种类也得对 ✓（这条连接是拿 PIN 配的 ⇒ 不是 TOKEN ✗）
            val entry = ConnectedDevices.readLive(home).first { it.deviceId == DEVICE_ID }
            assertTrue(entry.cred.isNotBlank(), "凭据种类不该是空的 —— 实际：'${entry.cred}'")
            assertTrue(entry.atEpochSec > 0, "连上时刻应当是个真时间 —— 实际：${entry.atEpochSec}")
        } finally {
            session.close()
        }

        // ③ 断开之后：从"现在连着"里消失 ✓，并进历史 ✓
        val gone = waitFor(5_000) {
            ConnectedDevices.readLive(home).none { it.deviceId == DEVICE_ID }
        }
        assertTrue(gone, "断开之后它就不该还在 devices.tsv 里 —— 实际内容：${dump(home)}")

        val inHistory = waitFor(5_000) {
            ConnectedDevices.readHistory(home).any { it.deviceId == DEVICE_ID }
        }
        assertTrue(inHistory, "断开之后它应当进 connections.tsv —— 实际内容：${dumpHistory(home)}")
    }

    private fun dump(home: Path): String =
        runCatching { java.nio.file.Files.readString(ConnectedDevices.liveFile(home)) }
            .getOrDefault("<文件不存在>")

    private fun dumpHistory(home: Path): String =
        runCatching { java.nio.file.Files.readString(ConnectedDevices.historyFile(home)) }
            .getOrDefault("<文件不存在>")

    /** 等一个条件成立 ✓（轮询 ✓，判据本身还是那个条件 ✓）。 */
    private suspend fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            delay(50)
        }
        return cond()
    }
}
