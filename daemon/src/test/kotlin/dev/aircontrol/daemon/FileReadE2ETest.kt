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
import kotlinx.coroutines.runBlocking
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
            // ⚠️ 工作目录**显式给**（2026-09-26 ✓）：POSIX 上它来自 tmux 的 `pane_current_path` ✓，
            // 而 Windows 没有 tmux ✗ → 不给就会退到家目录 ✓，于是"搜 `Main.kt`"会去翻整个用户目录 ✗。
            cwd = System.getProperty("user.dir"),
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
    ) = runBlocking {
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

    /**
     * **下载**：分块过真 WS，拼回来**逐字节相同**。
     *
     * 用 300KB 的随机内容（跨两三块）——"文件坏了"这种错，界面上一句提示都看不出来 ✗，
     * 只有把字节比一遍才知道。
     */
    /**
     * ★ **断点续传**：先要前两块 ✓，再从第 2 块接着要 ✓ —— 拼起来必须**逐字节相同** ✓✓。
     *
     * 场景很实在 ✓：大文件传到一半网断了 / 切后台 / 进程被杀 ✓，
     * 用户最不想看到的就是"**从头再来**" ✗。
     *
     * ⚠️ 判据的关键是**块号必须是绝对的** ✓ —— 续传那次如果从 0 重新编号 ✗，
     * 手机就会把那批内容**接到开头** ✗，拼出来是个坏文件而两边都不报错 ✓。
     */
    @Test
    fun `断点续传：从中间接着要，拼回来逐字节相同`() = runWithSession { session, seen ->
        val data = ByteArray(700 * 1024) { ((it * 29) % 251).toByte() }
        val f = File(cwd, "resume.bin").apply { writeBytes(data) }
        fun chunks() = seen.filterIsInstance<dev.aircontrol.client.protocol.FileChunk>()

        // ① 先要前两块
        session.fileDownload(f.absolutePath, fromChunk = 0)
        var deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && chunks().none { it.index == 1 }) delay(50)
        val first = chunks().filter { it.index < 2 }
        assertTrue(first.size >= 2, "该至少收到两块：${first.size}")

        // ⚠️⚠️ **得记住"第二条流是从哪一块开始收的"** ✓✓（2026-09-25 修 ✓ —— 这条测试**偶发红**过 ✓：

        // "续传拼回来的字节必须与源相同（拿到 909312，源 716800）"✓，正好多 192512 ✓）。

        // 根因 ✓：第一条流（`fromChunk = 0`）**不会在发完第 1 块就停下** ✗ —— 它把 2..N 也发完 ✓；

        // 而 `rest` 取的是"**所有** index >= 2 的块" ✗ → 中间那段被**拼两遍** ✗ → 多出一截 ✓。

        // 机器闲的时候它偶尔能过 ✓ —— 那是一条**依赖时序**的断言 ✓，不是产品的问题 ✓。

        // 修法 ✓：只收**第二次请求之后**新到的块 ✓（这才是这条用例想验的"续传那半截" ✓）。

        // ⚠️ **先等第一条流把话说完** ✓✓（这一条是这次修的关键 ✓）：
        // 它虽然"只是铺垫" ✓，但它是**异步**的 ✓ —— 不等它，它的 2..N 会**迟到** ✗，
        // 迟到的那批照样落进 `rest` ✓ → 中间那段又被拼两遍 ✓ → 报"拿到 909312，源 716800" ✓。
        // 等它带 eof ✓ 之后就**没有迟到的块**了 ✓ → 这条用例变成**确定性**的 ✓。
        deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && chunks().none { it.eof }) delay(50)
        val mark = chunks().size

        // ② 从第 2 块接着要（就是"断在这儿"）
        session.fileDownload(f.absolutePath, fromChunk = 2)
        deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val rest = chunks().drop(mark).filter { it.index >= 2 }   // 只算**新到的** ✓（见上面那条注释 ✓）
            if (rest.isNotEmpty() && rest.last().eof) break
            delay(50)
        }
        val rest = chunks().drop(mark).filter { it.index >= 2 }   // ⚠️ **这个才是参与拼接的** ✓（循环里那个只是等 eof 用 ✓）
        assertTrue(rest.isNotEmpty(), "续传该有内容")
        assertEquals(2, rest.first().index, "续传该从第 2 块开始 —— 块号是绝对的 ✓")
        assertTrue(rest.last().eof, "续传最后一块要带 eof，否则手机永远等不到完成")

        // ③ 拼起来比字节
        val joined = java.io.ByteArrayOutputStream()
        (first + rest).sortedBy { it.index }.forEach {
            joined.write(java.util.Base64.getDecoder().decode(it.dataBase64))
        }
        assertTrue(
            data.contentEquals(joined.toByteArray()),
            "续传拼回来的字节必须与源相同（拿到 ${joined.size()}，源 ${data.size}）",
        )
    }

    @Test
    fun `下载分块拼回来逐字节相同`() = runWithSession { session, seen ->
        val data = ByteArray(300 * 1024) { ((it * 17) % 253).toByte() }
        val f = File(cwd, "payload.bin").apply { writeBytes(data) }

        session.fileDownload(f.absolutePath)
        val chunks = mutableListOf<dev.aircontrol.client.protocol.FileChunk>()
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val got = seen.filterIsInstance<dev.aircontrol.client.protocol.FileChunk>()
            if (got.isNotEmpty() && got.last().eof) {
                chunks.addAll(got)
                break
            }
            delay(50)
        }
        assertTrue(chunks.isNotEmpty(), "应当收到分块：${seen.map { it::class.simpleName }}")
        assertTrue(chunks.last().eof, "最后一块必须带 eof（否则手机永远等不到完成）")
        assertEquals(
            chunks.size,
            chunks.map { it.index }.distinct().size,
            "块序号不能重复（重复会让拼出来的文件错位）",
        )
        val rebuilt = java.io.ByteArrayOutputStream()
        chunks.sortedBy { it.index }.forEach {
            rebuilt.write(java.util.Base64.getDecoder().decode(it.dataBase64))
        }
        assertTrue(rebuilt.toByteArray().contentEquals(data), "拼回来必须逐字节相同")
        assertEquals(data.size.toLong(), chunks.first().totalBytes, "totalBytes 要报真实大小")
    }

    /** 空文件也要**发一块 eof**，否则手机上永远等不到"完成" ✗。 */
    @Test
    fun `空文件也会有一块 eof`() = runWithSession { session, seen ->
        val f = File(cwd, "empty.bin").apply { writeBytes(ByteArray(0)) }
        session.fileDownload(f.absolutePath)
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        var chunk: dev.aircontrol.client.protocol.FileChunk? = null
        while (chunk == null && System.currentTimeMillis() < deadline) {
            chunk = seen.filterIsInstance<dev.aircontrol.client.protocol.FileChunk>().firstOrNull()
            delay(50)
        }
        assertTrue(chunk != null && chunk.eof, "空文件也要有一块 eof：${seen.map { it::class.simpleName }}")
    }

    /** 太大的文件：**在发第一块之前**就拒绝 —— 一块都不许发（否则手机上留半截文件 ✗）。 */
    @Test
    fun `超限的文件一块都不发`() = runWithSession { session, seen ->
        val f = File(cwd, "huge.bin")
        java.io.RandomAccessFile(f, "rw").use { it.setLength(dev.aircontrol.daemon.files.FileReader.MAX_DOWNLOAD_BYTES + 1) }
        session.fileDownload(f.absolutePath)
        val err = awaitIn(seen, "E_FILE_DOWNLOAD") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_DOWNLOAD" } }
        assertTrue(err.message.contains("太大"), "要说清是太大：${err.message}")
        assertTrue(
            seen.none { it is dev.aircontrol.client.protocol.FileChunk },
            "拒绝之后一块都不该发（半截文件比失败更糟）",
        )
    }

    /**
     * **写回**：内容真的落到那台机器上，而且**原文被备份了**。
     *
     * 断言都打在**磁盘上的文件**上（不是"我们发了条消息"）——
     * 写盘这件事，"我们这边没报错"什么都证明不了 ✗。
     */
    @Test
    fun `写回会改到磁盘上并留下备份`() = runWithSession { session, seen ->
        val f = File(cwd, "edit-me.txt").apply { writeText("原始内容\n第二行\n") }

        session.fileWrite(f.absolutePath, "改过的内容\n")
        val res = awaitIn(seen, "FileWriteResult") { it as? dev.aircontrol.client.protocol.FileWriteResult }
        assertEquals("改过的内容\n", f.readText(), "磁盘上的内容必须真的变了")
        assertEquals("改过的内容\n".toByteArray().size.toLong(), res.bytesWritten)
        assertTrue(res.backupPath.isNotBlank(), "必须告诉用户备份在哪")
        assertEquals(
            "原始内容\n第二行\n",
            File(res.backupPath).readText(),
            "备份里必须是**改动之前**的内容",
        )
    }

    /** 不存在就拒绝，而且**确实没有**被创建出来。 */
    @Test
    fun `写回不会新建文件`() = runWithSession { session, seen ->
        val missing = File(cwd, "never-created.txt")
        session.fileWrite(missing.absolutePath, "x")
        val err = awaitIn(seen, "E_FILE_WRITE") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_WRITE" } }
        assertTrue(err.message.contains("找不到"), "要说清找不到：${err.message}")
        assertTrue(!missing.exists(), "**不该**被创建出来")
    }

    /** 二进制被拒绝，而且**原文件一个字节都没动**。 */
    @Test
    fun `写回拒绝二进制且原文件不动`() = runWithSession { session, seen ->
        val original = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x11)
        val f = File(cwd, "bin.dat").apply { writeBytes(original) }
        session.fileWrite(f.absolutePath, "改成文本")
        val err = awaitIn(seen, "E_FILE_WRITE") { (it as? Error)?.takeIf { e -> e.code == "E_FILE_WRITE" } }
        assertTrue(err.message.contains("二进制"), "要说清是二进制：${err.message}")
        assertTrue(f.readBytes().contentEquals(original), "原文件必须一个字节都没动")
    }

    /**
     * **没有 codex 会话时，`@` 补全也得能用** ✓。
     *
     * 以前这条路上执行端只回一句 `E_NO_FILE_SEARCH`（"文件搜索要 codex 会话"）✗ ——
     * 而"想引用一个文件"跟用哪个 AI **毫无关系** ✗。现在走执行端自己那份有界搜索 ✓。
     */
    @Test
    fun `非 codex 会话也能搜文件（以前只回一句不支持）`() = runWithSession { session, seen ->
        File(cwd, "src/main").mkdirs()
        File(cwd, "src/main/Main.kt").writeText("fun main() {}")
        File(cwd, "docs").mkdirs()
        File(cwd, "docs/notes.md").writeText("x")

        session.fileSearch("main")
        val res = awaitIn(seen, "FileSearchResult") {
            it as? dev.aircontrol.client.protocol.FileSearchResult
        }
        assertTrue(res.paths.isNotEmpty(), "该有命中：${res.paths}")
        assertTrue(
            res.paths.any { it.endsWith("Main.kt") },
            "Main.kt 该被搜到（实际 ${res.paths}）",
        )
        assertTrue(
            res.names.isNotEmpty() && res.names.all { !it.contains("/") },
            "names 只给文件名，不给整条路径：${res.names}",
        )
        // 错误帧不该出现（以前这里就是错误 ✗）
        assertTrue(
            seen.none { it is dev.aircontrol.client.protocol.Error && it.code == "E_NO_FILE_SEARCH" },
            "不该再出现 E_NO_FILE_SEARCH ✗",
        )
    }

    companion object {
        const val PIN = "515151"
        const val DEVICE_ID = "file-read-e2e"
        const val TIMEOUT_MS = 60_000L
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
