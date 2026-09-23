package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.Error
import dev.aircontrol.client.protocol.FileContent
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **「看文件」走真 WS**：手机要的内容能到手上，读不到时**说的是读不到**。
 *
 * 与 `FileReaderTest` 的分工：那个类验边界的判断，这个类验**接线**
 *（回执走对了消息类型、失败走的是 `Error` 而不是一个空的 `FileContent`）。
 *
 * ⚠️ 最后那条是本文件里最值钱的：**空内容 ≠ 读不到**。
 * 用空内容冒充失败，用户会以为"那文件是空的"，然后去找一个不存在的问题 ✗。
 */
class FileReadE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null

    /** 执行端的工作目录 = 这个临时目录（相对路径按它解析）。 */
    private val cwd: File = Files.createTempDirectory("file-read-e2e").toFile().apply { deleteOnExit() }

    private fun startDaemon(): Int {
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            tmux = TmuxSession("aircontrol-file-e2e-${ProcessHandle.current().pid()}"),
            registry = SessionRegistry(File(cwd, "sessions.tsv")),
            devices = DeviceTokens(File(cwd, "devices.tsv")),
            perm = PermCode(cwd.toPath()),
        ).start(wait = false)
        engine = e
        return kotlinx.coroutines.runBlocking { e.resolvedConnectors().first().port }
    }

    @AfterTest
    fun tearDown() {
        runCatching { engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
        testGate.stop()
    }

    private fun runWithSession(
        block: suspend CoroutineScope.(AirSession, List<dev.aircontrol.client.protocol.AirMessage>) -> Unit,
    ) = runTest {
        val port = startDaemon()
        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        val seen = CopyOnWriteArrayList<dev.aircontrol.client.protocol.AirMessage>()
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

    private suspend fun <T : dev.aircontrol.client.protocol.AirMessage> awaitIn(
        seen: List<dev.aircontrol.client.protocol.AirMessage>,
        what: String,
        timeoutMs: Long = TIMEOUT_MS,
        pick: (dev.aircontrol.client.protocol.AirMessage) -> T?,
    ): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            seen.firstNotNullOfOrNull(pick)?.let { return it }
            delay(50)
        }
        throw AssertionError("等不到：$what。已经收到的：${seen.map { it::class.simpleName }}")
    }

    /**
     * 用**绝对路径**（执行端的工作目录由 tmux 决定，测试里不去改产品行为）。
     * 「相对路径按 cwd 解析」那条判据在 `FileReaderTest` 里，那边是确定的 ✓。
     */
    @Test
    fun `读一个文件，内容是原文`() = runWithSession { session, seen ->
        val text = "第一行\nsecond line\n第三行 with ascii\n"
        val f = File(cwd, "known.txt").apply { writeText(text) }

        session.fileRead(f.absolutePath)
        val content = awaitIn(seen, "FileContent") { it as? FileContent }
        assertEquals(text, content.text, "拿到的必须是**原文**（一个字都不能差）")
        assertEquals(text.toByteArray().size.toLong(), content.sizeBytes)
        assertEquals(null, content.truncatedNote, "没截断就不该有截断提示")
    }

    /**
     * 读不到 → **必须是 `Error`，不能是一个空的 `FileContent`**。
     *
     * 这两者在界面上差别巨大：前者说"找不到/读不了"，后者会被显示成"这文件是空的" ——
     * 用户会去找一个**根本不存在的问题** ✗。
     */
    @Test
    fun `读不到时说的是读不到，而不是给一个空内容`() = runWithSession { session, seen ->
        session.fileRead(File(cwd, "根本没有这个文件.txt").absolutePath)
        val err = awaitIn(seen, "E_FILE_READ") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_READ" } }
        assertTrue(err.message.contains("找不到"), "要把原因说清：${err.message}")
        assertTrue(
            seen.none { it is FileContent },
            "绝不能拿空内容冒充失败（那会被显示成「这文件是空的」）",
        )
    }

    /** 目录也要**说清是目录**（只说"读不了"等于让用户去猜）。 */
    @Test
    fun `目录会明确说是目录`() = runWithSession { session, seen ->
        val d = File(cwd, "adir").apply { mkdirs() }
        session.fileRead(d.absolutePath)
        val err = awaitIn(seen, "E_FILE_READ") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_READ" } }
        assertTrue(err.message.contains("目录"), "要说清是目录：${err.message}")
    }

    companion object {
        const val PIN = "515151"
        const val DEVICE_ID = "file-read-e2e"
        const val TIMEOUT_MS = 10_000L
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
