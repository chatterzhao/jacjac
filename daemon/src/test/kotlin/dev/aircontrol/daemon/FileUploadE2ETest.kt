package dev.aircontrol.daemon

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Error
import dev.aircontrol.app.protocol.FileUploadResult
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **上传走完整条路**：Client客户端 → WS 分块 → Server服务端落盘 → 逐字节比对 ✓✓。
 *
 * 判据与下载那边对称 ✓（那边验"手机拿到的与源逐字节相同" ✓）——
 * 这里验"**这台机器上落盘的、和手机发出去的，逐字节相同**" ✓。
 */
class FileUploadE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null
    private val cwd: File = Files.createTempDirectory("upload-e2e").toFile().apply { deleteOnExit() }

    private fun startDaemon(): Int {
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            tmux = TmuxSession("aircontrol-upload-e2e-${ProcessHandle.current().pid()}"),
            // ⚠️ 工作目录显式给 ✓（2026-09-26 ✓）：本文件下面的 `DAEMON_CWD` 写的就是
            // "Server服务端按 `user.dir` 走" ✓ —— 那在 POSIX 上是 tmux 给的 ✓，
            // 而 **Windows 没有 tmux** ✗ → 显式传，两边才一致 ✓（否则会退到家目录 ✓）。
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
        // ⚠️ Server服务端的工作目录**不是**临时目录 ✗（它按 tmux 报的目录走 ✓），
        // 所以传上去的文件会落在模块目录里 ✓ —— 测试要自己收干净，
        // 不然跑一次测试就在仓库里留两个文件 ✗（实测第一次跑就留下了 ✓）。
        runCatching {
            listOf("up-random.bin", "up-empty.bin", "probe-root.bin").forEach { File(DAEMON_CWD, it).delete() }
            File(DAEMON_CWD, "sub").deleteRecursively()
        }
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

    private suspend fun <T : AirMessage> awaitIn(
        seen: List<AirMessage>,
        what: String,
        pick: (AirMessage) -> T?,
    ): T {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            seen.firstNotNullOfOrNull(pick)?.let { return it }
            delay(50)
        }
        throw AssertionError("等不到：$what。已经收到的：${seen.map { it::class.simpleName }}")
    }

    @Test
    fun `700KB 分块上传，落盘逐字节相同`() = runWithSession { session, seen ->
        val content = ByteArray(700 * 1024) { (it * 31 % 256).toByte() }
        session.fileUpload("up-random.bin", content, chunkSize = 64 * 1024)
        val res = awaitIn(seen, "FileUploadResult") { it as? FileUploadResult }
        assertTrue(res.ok, "该成功：${res.reason}")
        assertEquals(content.size.toLong(), res.bytesWritten, "报告的字数要等于真实落盘数 ✓")
        // 落到哪儿由**Server服务端自己**决定 ✓（它的工作目录是它说了算 ✓），所以照它回的路径断言 ✓
        val onDisk = File(res.savedPath)
        assertTrue(onDisk.isFile, "文件该出现在 ${onDisk.path}")
        assertTrue(content.contentEquals(onDisk.readBytes()), "落盘内容必须与发的逐字节相同 ✓✓")
    }

    @Test
    fun `空文件也能传（否则界面永远转圈）`() = runWithSession { session, seen ->
        session.fileUpload("up-empty.bin", ByteArray(0))
        val res = awaitIn(seen, "FileUploadResult") { it as? FileUploadResult }
        assertTrue(res.ok, "空文件该成功：${res.reason}")
        assertEquals(0L, res.bytesWritten)
        assertTrue(File(res.savedPath).isFile, "空文件也该落盘：${res.savedPath}")
    }

    /**
     * **传到子目录**（Client客户端那个"目标路径"功能就靠它 ✓）：
     * 界面把"用户在路径框里填的目录 + 文件名"发过来 ✓，Server服务端照它落盘 ✓。
     */
    @Test
    fun `传到已存在的子目录里，逐字节相同`() = runWithSession { session, seen ->
        // ⚠️ **Server服务端的工作目录不是这里的 `cwd`** ✗✓（它按 tmux 报的目录走 ✓）——
        // 所以"子目录"要建在**它真正落盘的地方** ✓：先传一个到根下 ✓，
        // 从回来的 `savedPath` 学出那个目录 ✓，再建子目录 ✓（别再猜 ✗）。
        session.fileUpload("probe-root.bin", "x".toByteArray())
        val rootRes = awaitIn(seen, "FileUploadResult") { it as? FileUploadResult }
        assertTrue(rootRes.ok, "先得能传到根下：${rootRes.reason}")
        val daemonDir = File(rootRes.savedPath).parentFile
        val sub = File(daemonDir, "sub/dir")
        sub.mkdirs()
        assertTrue(sub.isDirectory, "子目录没建起来：${sub.path}")

        val content = ByteArray(4096) { (it % 97).toByte() }
        session.fileUpload("sub/dir/inner.bin", content)
        // ⚠️ 要**按路径挑**那一条 ✗✓ —— 上面探路那次也回了一个 FileUploadResult ✓，
        // 直接取"第一个"会拿到探路那一条 ✓（实测就是这么红的 ✓）。
        val res = awaitIn(seen, "子目录那次的结果") {
            (it as? FileUploadResult)?.takeIf { r -> r.path == "sub/dir/inner.bin" }
        }
        assertTrue(res.ok, "该成功：${res.reason}")
        val onDisk = File(res.savedPath)
        assertTrue(onDisk.isFile, "该落在 ${onDisk.path}")
        // ⚠️ 期望值要**用 `File` 拼**（2026-09-26 ✓）：Windows 上落盘路径是
        // `…\sub\dir\inner.bin` ✗，`endsWith("sub/dir/inner.bin")` 那种写法只在 POSIX 上成立 ✓。
        // 用 `File(daemonDir, …)` 拼出来两边都对 ✓ —— 而且断言**更硬**（连目录都对得上 ✓）。
        assertEquals(
            File(daemonDir, "sub/dir/inner.bin").path,
            res.savedPath,
            "路径要照发的走（相对路径按Server服务端的工作目录解析 ✓）",
        )
        assertTrue(content.contentEquals(onDisk.readBytes()), "子目录里也要逐字节相同 ✓")
    }

    /** 目标目录**不存在**时必须拒绝 ✗（不偷偷造目录 —— 用户会找不到文件 ✗）。 */
    @Test
    fun `目标目录不存在就拒绝`() = runWithSession { session, seen ->
        session.fileUpload("no-such-dir/x.bin", "hi".toByteArray())
        val err = awaitIn(seen, "E_FILE_UPLOAD") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_UPLOAD" } }
        assertTrue(err.message.contains("目录不存在"), "要说清原因：${err.message}")
        assertFalse(File(cwd, "no-such-dir").exists(), "不该偷偷造出目录 ✗")
    }

    @Test
    fun `路径穿越被拒，且不留文件`() = runWithSession { session, seen ->
        session.fileUpload("../escaped.bin", "hello".toByteArray())
        val err = awaitIn(seen, "E_FILE_UPLOAD") {
            (it as? Error)?.takeIf { e -> e.code == "E_FILE_UPLOAD" }
        }
        assertTrue(err.message.contains("工作目录"), "要说明原因：${err.message}")
        assertFalse(File(cwd.parentFile, "escaped.bin").exists(), "工作目录外不许出现文件 ✗")
    }

    companion object {
        /** Server服务端在测试里用的工作目录（= Gradle 跑测试时 daemon 模块的目录 ✓）。 */
        private val DAEMON_CWD: File = File(System.getProperty("user.dir"))

        private const val PIN = "4242"
        private const val DEVICE_ID = "upload-e2e-device"
        private const val TIMEOUT_MS = 15_000L
        private const val STOP_GRACE_MS = 1_000L
        private const val STOP_TIMEOUT_MS = 3_000L
    }
}
