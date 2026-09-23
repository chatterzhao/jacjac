package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.AirMessage
import dev.aircontrol.client.protocol.Error
import dev.aircontrol.client.protocol.FileWriteResult
import dev.aircontrol.client.session.AirSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **真 daemon 上的写回**（不是打假 agent）：真的改一个真的文件，并真的留一份备份。
 *
 * ## 为什么值得单独一条
 *
 * 写盘是这个应用里**唯一没有撤销键**的操作。单测用的是临时目录、进程内的 `FileWriter` ✓；
 * 这条走的是**完整链路**：WS → 接收循环 → `handleFileWrite` → 磁盘 ✓。
 * 而且它验的是**磁盘上真实文件的状态**（内容变了没有、备份里是不是原文），
 * 不是"我们发了条消息、对面没报错" ✗。
 *
 * 默认跳过（要一个跑着的 daemon + 已配对手机的凭据）：
 * ```
 * AIRCONTROL_LIVE_PAIR=1 AIRCONTROL_DEVICE_ID=… AIRCONTROL_DEVICE_TOKEN=… \
 *   AIRCONTROL_DAEMON_PORT=8080 AIRCONTROL_EDIT_TARGET=/tmp/x.txt \
 *   ./gradlew :daemon:test --tests '*FileWriteLiveTest'
 * ```
 */
class FileWriteLiveTest {

    @Test
    fun `真机写回：内容改了、备份是原文`() = runBlocking {
        val id = System.getenv("AIRCONTROL_DEVICE_ID").orEmpty()
        val token = System.getenv("AIRCONTROL_DEVICE_TOKEN").orEmpty()
        val target = System.getenv("AIRCONTROL_EDIT_TARGET").orEmpty()
        val port = System.getenv("AIRCONTROL_DAEMON_PORT")?.toIntOrNull() ?: 8080
        if (System.getenv("AIRCONTROL_LIVE_PAIR") != "1" || id.isBlank() || token.isBlank() || target.isBlank()) {
            println("[skip] 真机写回默认不跑（要 daemon + 凭据 + AIRCONTROL_EDIT_TARGET）。见 KDoc")
            return@runBlocking
        }
        val file = File(target)
        assertTrue(file.isFile, "目标文件要先存在（这条验的是「改」不是「建」）：$target")
        val original = file.readBytes()

        val session = AirSession("127.0.0.1", port, pin = "", deviceId = id, deviceToken = token)
        val seen = java.util.concurrent.CopyOnWriteArrayList<AirMessage>()
        try {
            val collector = launch { session.messages.collect { seen.add(it) } }
            try {
                session.connect()
                val ready = System.currentTimeMillis() + 15_000
                while (session.state.value !is dev.aircontrol.client.session.SessionState.Ready &&
                    System.currentTimeMillis() < ready
                ) {
                    delay(100)
                }
                session.fileWrite(target, "改过的内容 edited-by-live-test\n")
                val deadline = System.currentTimeMillis() + 15_000
                while (seen.none { it is FileWriteResult || it is Error } && System.currentTimeMillis() < deadline) {
                    delay(100)
                }
                val res = seen.filterIsInstance<FileWriteResult>().firstOrNull()
                val err = seen.filterIsInstance<Error>().firstOrNull()
                assertTrue(res != null, "应当拿到 FileWriteResult（收到的是：${seen.map { it::class.simpleName }}，错误：${err?.message}）")
                // ★ 判据打在**磁盘**上
                assertEquals("改过的内容 edited-by-live-test\n", file.readText(), "磁盘上的内容必须真的变了")
                assertTrue(File(res.backupPath).isFile, "备份必须存在：${res.backupPath}")
                assertTrue(
                    File(res.backupPath).readBytes().contentEquals(original),
                    "备份里必须是**改动之前**的内容",
                )
                println("[带外] 写回成功：${res.bytesWritten} 字节；备份 = ${res.backupPath}")
            } finally {
                collector.cancel()
            }
        } finally {
            runCatching { session.close() }
        }
    }
}
