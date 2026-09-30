package dev.aircontrol.daemon

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Error
import dev.aircontrol.app.protocol.FileListResult
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.stop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **列目录走完整条路**（Client客户端 → WS → Server服务端 → 目录内容 ✓）。
 *
 * 判据盯的是：**"列出来了"与"列不出来"必须分得清** ✗ ——
 * 拿空列表冒充"这目录是空的"，用户会去找一个不存在的问题 ✓。
 */
class FileListE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null
    private val cwd: File = Files.createTempDirectory("list-e2e").toFile().apply { deleteOnExit() }

    private fun startDaemon(): Int {
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            tmux = TmuxSession("aircontrol-list-e2e-${ProcessHandle.current().pid()}"),
            // ⚠️ 工作目录显式给 —— 理由同 FileReadE2ETest（Windows 没有 tmux ✓）。
            cwd = System.getProperty("user.dir"),
            registry = SessionRegistry(File(cwd, "sessions.tsv")),
            devices = DeviceTokens(File(cwd, "devices.tsv")),
            perm = PermCode(cwd.toPath()),
        ).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    @AfterTest
    fun tearDown() {
        runCatching { engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
        testGate.stop()
    }

    private fun runWithSession(
        block: suspend CoroutineScope.(AirSession, List<AirMessage>) -> Unit,
    ) = runBlocking {
        val port = startDaemon()
        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        val seen = CopyOnWriteArrayList<AirMessage>()
        withContext(Dispatchers.Default) {
            val collector = launch { session.messages.collect { seen.add(it) } }
            try {
                delay(100)
                session.connect()
                block(this, session, seen)
            } finally {
                collector.cancelAndJoin()
                runCatching { session.close() }
                delay(300)
            }
        }
    }

    /**
     * 等到**符合条件**的那条消息 ✓。
     *
     * ⚠️ 别写成"等到某类消息" ✗✓ —— 一个用例里可能发两次请求（先列根、再列别的 ✓），
     * 那样会拿到**上一次**的结果 ✓。所以判据要具体到"哪一条" ✓。
     */
    private suspend fun awaitIn(seen: List<AirMessage>, what: String, pick: (AirMessage) -> Boolean): AirMessage {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            seen.lastOrNull(pick)?.let { return it }
            delay(50)
        }
        throw AssertionError("等不到：$what。已经收到的：${seen.map { it::class.simpleName }}")
    }

    @Test
    fun `列工作目录：有内容、目录排在文件前面`() = runWithSession { session, seen ->
        session.fileList("")
        val res = awaitIn(seen, "工作目录的列表") { it is FileListResult && it.path == "" } as FileListResult
        assertTrue(res.entries.isNotEmpty(), "Server服务端的工作目录不该是空的")
        val firstFileIdx = res.entries.indexOfFirst { !it.dir }
        val lastDirIdx = res.entries.indexOfLast { it.dir }
        if (firstFileIdx >= 0 && lastDirIdx >= 0) {
            assertTrue(lastDirIdx < firstFileIdx, "目录该排在文件前面：${res.entries.map { it.name }}")
        }
        // 目录项不该带大小（带了反而是编的 ✗）
        assertTrue(res.entries.filter { it.dir }.all { it.sizeBytes == 0L }, "目录的大小该是 0")
        // 真实工作目录里必然有 build（Gradle 跑过 ✓）—— 用它确认"目录项真的存在"
        assertTrue(res.entries.any { it.dir }, "至少该有一个目录项：${res.entries.map { it.name }}")
    }

    @Test
    fun `列一个不存在的目录会明确报错，不是空列表`() = runWithSession { session, seen ->
        session.fileList("definitely-no-such-dir-xyz")
        val err = awaitIn(seen, "E_FILE_LIST") { it is Error && it.code == "E_FILE_LIST" } as Error
        assertTrue(err.message.contains("没有这个目录"), "要说清：${err.message}")
    }

    @Test
    fun `列一个文件（不是目录）也明确报错`() = runWithSession { session, seen ->
        // 用一个**一定存在**的文件：Server服务端的工作目录里至少有几个（daemon.jar 之类）
        // → 先列根，从里面挑一个**文件**项 ✓，再拿它当目录列 ✓
        session.fileList("")
        val root = awaitIn(seen, "根列表") { it is FileListResult && it.path == "" } as FileListResult
        val aFile = root.entries.firstOrNull { !it.dir } ?: return@runWithSession
        session.fileList(aFile.name)
        val err = awaitIn(seen, "把文件当目录列的报错") { it is Error && it.code == "E_FILE_LIST" } as Error
        assertTrue(err.message.contains("不是目录"), "要说清：${err.message}")
    }

    companion object {
        private const val PIN = "4242"
        private const val DEVICE_ID = "list-e2e-device"
        private const val STOP_GRACE_MS = 1_000L
        private const val STOP_TIMEOUT_MS = 3_000L
    }
}
