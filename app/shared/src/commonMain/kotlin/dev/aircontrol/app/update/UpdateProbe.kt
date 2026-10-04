package dev.aircontrol.app.update

// 从 Updater.kt 里【整块搬出来】的 ✗✓（2026-10-05 ✓）。
// 这是【拆文件】✗，不是「拆类」✓：同包 ⇒ 调用点【一字不改】✓。
// 搬的是【探测那一段】✗：nowMs ／ DownloadSource ／ probeSources ／
//   newClient ／ newProbeClient ✓ —— 它们【共用一组 HTTP/JSON 依赖】✓。
// ⚠️ 而 expect fun openUrl 【留在 Updater.kt** ✗】（★ 它是平台契约 ✓，不跟着搬 ✓）。

import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.prepareRequest


/**
 * 单调时钟的当前毫秒数。
 *
 * 用 `TimeSource.Monotonic` 而不是 `System.currentTimeMillis()`：
 * 后者会被系统对时**往回跳**，测出来的耗时可能是负数。
 * 这里只要"相对差"，单调时钟正合适，而且纯 common、不需要 expect/actual。
 */
fun nowMs(): Long = TimeSource.Monotonic.markNow().elapsedNow().inWholeMilliseconds

/**
 * 一个下载源。[name] 是给人看的（"Gitee"/"GitHub"/"Server服务端"），[ms] 是探测到的耗时。
 */
data class DownloadSource(val name: String, val url: String, val ms: Long = -1)

/**
 * 探测各源的速度，**从快到慢**排好。
 *
 * ## 为什么自动测速，而不是列出来让用户选
 *
 * 用户**没法预判哪个快**——取决于他在哪、当时的网络怎么样，而且会变。
 * 把选择推给他，他只能瞎猜；猜错了还得重下。
 * 这个判断机器做起来是几行代码，人做起来是碰运气——**该机器做的别推给人**。
 *
 * 探测用 `HEAD`（只取响应头，不下正文），超时给得很短：
 * 探测慢一点没关系，**别为了探测把"下载"这件事拖住**。
 */
suspend fun probeSources(sources: List<DownloadSource>): List<DownloadSource> {
    if (sources.isEmpty()) return emptyList()
    return coroutineScope {
        sources.map { src ->
            async {
                val started = nowMs()
                val ok = runCatching {
                    val client = newProbeClient()
                    try {
                        // ⚠️ 必须 `prepareRequest(...).execute { }` 而**不是** `client.get(url)`。
                        //
                        // 区别是致命的：`get()` 返回的响应体**会被缓冲**——
                        // APK 有 6 MB，于是"探测"实际上把整包下了一遍，
                        // 用户点完要等好几秒浏览器才打开（实测被反馈过）。
                        //
                        // `execute { }` 拿到响应头就返回，**不消费 body**；
                        // Ktor 会因此中止这次传输。探测要的只是"通不通、多快"，
                        // 正文一个字节都不需要。
                        val okStatus = client.prepareRequest(src.url).execute { resp ->
                            resp.status.value in 200..399
                        }
                        okStatus
                    } finally {
                        runCatching { client.close() }
                    }
                }.getOrDefault(false)
                if (ok) src.copy(ms = nowMs() - started) else null
            }
        }.awaitAll().filterNotNull().sortedBy { it.ms }
    }
}

fun newClient() = HttpClient {
    install(HttpTimeout) {
        requestTimeoutMillis = TIMEOUT_MS
        connectTimeoutMillis = TIMEOUT_MS
    }
}

/** 探测用的短超时：宁可退而用一个稍慢的源，也别让用户对着"测速中"干等。 */
private const val PROBE_TIMEOUT_MS = 3_000L

fun newProbeClient() = HttpClient {
    install(HttpTimeout) {
        requestTimeoutMillis = PROBE_TIMEOUT_MS
        connectTimeoutMillis = PROBE_TIMEOUT_MS
    }
}
