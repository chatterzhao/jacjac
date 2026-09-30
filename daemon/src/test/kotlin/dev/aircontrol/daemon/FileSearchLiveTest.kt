package dev.aircontrol.daemon

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Error
import dev.aircontrol.app.protocol.FileSearchResult
import dev.aircontrol.client.session.AirSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **在真仓库上验 `@` 搜索** —— 拿一个真跑着的Server服务端，搜它自己所在的那棵源码树。
 *
 * ## 为什么值得单独一条（单测覆盖不到的部分）
 *
 * 单测用的是一棵临时小树 ✓，而真实仓库有**上万**个文件 ✓（`.git` / `build` /
 * `node_modules` 那些重目录也在 ✓）—— 那才是"边界"真正起作用的地方 ✓：
 * 会不会走太深、会不会被重目录拖住、排序在真实路径上是否符合直觉 ✗。
 *
 * 默认跳过（要一个在跑的Server服务端 + 已配对手机的凭据）：
 * ```
 * AIRCONTROL_LIVE_PAIR=1 AIRCONTROL_DEVICE_ID=… AIRCONTROL_DEVICE_TOKEN=… \
 *   ./gradlew :daemon:test --tests '*FileSearchLiveTest'
 * ```
 */
class FileSearchLiveTest {

    @Test
    fun `在真仓库上搜 Main 能搜到 Main_kt，而且不夹带重目录`() = runBlocking {
        val id = System.getenv("AIRCONTROL_DEVICE_ID").orEmpty()
        val token = System.getenv("AIRCONTROL_DEVICE_TOKEN").orEmpty()
        val port = System.getenv("AIRCONTROL_DAEMON_PORT")?.toIntOrNull() ?: 8080
        if (System.getenv("AIRCONTROL_LIVE_PAIR") != "1" || id.isBlank() || token.isBlank()) {
            println("[skip] 真仓库搜索检查默认不跑（要Server服务端 + 凭据）。见 KDoc")
            return@runBlocking
        }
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
                // 计时：真仓库上花多久（"有界"这条规矩在真实规模下算不算数 ✓）
                val t0 = System.currentTimeMillis()
                session.fileSearch("Main")
                val deadline = System.currentTimeMillis() + 20_000
                var res: FileSearchResult? = null
                while (res == null && System.currentTimeMillis() < deadline) {
                    res = seen.filterIsInstance<FileSearchResult>().firstOrNull()
                    if (res == null) delay(100)
                }
                val ms = System.currentTimeMillis() - t0
                val err = seen.filterIsInstance<Error>().firstOrNull()
                println("[带外] 真仓库搜索 Main → ${res?.paths?.size ?: 0} 条，耗时 ${ms}ms")
                println("[带外] 命中：${res?.paths?.take(8)}")
                assertTrue(res != null, "该拿到结果（错误帧：${err?.message}）")
                assertTrue(
                    res.paths.any { it.endsWith("daemon/Main.kt") },
                    "真仓库里该搜得到 Main.kt（实际 ${res.paths.take(8)}）",
                )
                assertTrue(
                    res.paths.none { it.contains("node_modules") || it.contains("/build/") },
                    "不该夹带重目录里的东西 ✗：${res.paths}",
                )
                assertTrue(ms < 10_000, "真仓库上也不该搜十秒以上 ✗（实际 ${ms}ms）")
            } finally {
                collector.cancel()
            }
        } finally {
            runCatching { session.close() }
        }
    }
}
