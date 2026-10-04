package dev.aircontrol.daemon

// 从 DaemonE2ETest.kt 里【搬出来】的**纯助手**（2026-10-05）。
// ⚠️ ★ 只搬【无状态】的 —— 状态字段留在类里：
//   `private val x` 在类里是【每个用例一份】，搬到顶层就变成【整个 JVM 一份】。

import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.terminal.SessionRegistry
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext


/**
 * 起会话 + 保底订阅协程，跑完（无论成败）都回收订阅，
 * 否则断言失败会被 runTest 的 UncompletedCoroutinesError 盖掉。
 */
internal suspend fun CoroutineScope.withSession(
    port: Int,
    pin: String = PIN,
    deviceToken: String = "",
    block: suspend (AirSession) -> Unit,
) {
    val session = AirSession(
        "127.0.0.1", port, pin,
        deviceId = RECONNECT_DEVICE_ID,
        deviceToken = deviceToken,
    )
    val collector = launch { session.messages.collect {} }
    try {
        withRealTimeout { block(session) }
    } catch (e: Exception) {
        // Ktor 在连接被硬切断（daemon 进程被 kill）时的内部清理噪声，
        // 与被测语义无关；重连断言本身已在 block 内完成。
        // （CompletionHandlerException 是 kotlinx.coroutines 内部 API，只能按名字判）
        if (e::class.simpleName != "CompletionHandlerException") throw e
    } finally {
        collector.cancelAndJoin()
    }
}

/**
 * 每个用例一份**独立**档案。
 *
 * 绝不能让它落到 `~/.aircontrol/sessions.tsv`——那是**用户真实的档案**。
 * 实测踩过：测试跑一轮就往里塞二十几个 `aircontrol-approval-32316-...`
 * 这样的垃圾会话，用户打开抽屉会看到满屏这玩意。
 */
internal fun freshRegistry(): SessionRegistry =
    SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

/** 拿一个空闲端口（绑 0 后立刻释放）。 */
internal fun freePort(): Int = java.net.ServerSocket(0).use { it.localPort }

/** runTest 的虚拟时钟会吞掉 ktor CIO 的真实 I/O；网络交互包一层真实时间窗口。 */
internal suspend fun <T> withRealTimeout(block: suspend () -> T): T =
    withContext(Dispatchers.Default) { block() }
