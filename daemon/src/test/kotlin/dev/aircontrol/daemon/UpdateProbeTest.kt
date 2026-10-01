package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.engine.ApplicationEngine
import io.ktor.websocket.close
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `/update` 与 `/aircontrol.apk` —— 手机查版本、下安装包走的两个端点。
 *
 * ## 为什么要专门测「JSON 是不是合法」
 *
 * 这两个端点的响应体是**手拼**的。手拼最容易漏收尾的引号或括号，
 * 而**编译期完全看不出来**——实测就漏过一次：
 *
 *     {"version":"0.1.14",…,"apkVersion":"0.1.14        ← 少了 "}
 *
 * Client客户端拿到直接解析失败，表现成"检查更新坏了"，而Server服务端日志一片正常。
 * 所以这里**必须**把它当 JSON 解析一遍，而不是拿字符串去 contains。
 */
class UpdateProbeTest {

    private val testGate = TestGate()

    private companion object {
        /**
         * 宽限期必须**够长**。原来写的是 100/500 —— 太短了：
         * 还在 `delay` 里的推送协程会在 Netty 执行器**已经终止之后**才 resume，
         * 于是抛 `RejectedExecutionException`。那是未捕获异常，会算到
         * **下一条毫不相干的用例**头上（实测：受害者每次都不一样，全看执行顺序）
         * —— 这比它自己失败更难查。
         */
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L

        const val PIN = "424242"
    }

    private var engine: ApplicationEngine? = null
    private var sessionName: String = ""

    @AfterTest
    fun tearDown() {
        testGate.stop()
        engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
        engine = null
        if (sessionName.isNotEmpty()) {
            runCatching { ProcessBuilder("tmux", "kill-session", "-t", sessionName).start().waitFor() }
        }
    }

    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-update", ".tsv").apply { deleteOnExit() })

    private fun startDaemon(apkPath: String?): Int {
        sessionName = "aircontrol-update-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(gate = testGate.gate, 
            port = 0,
            pin = PinCode(fixed = PIN),
            tmux = TmuxSession(sessionName),
            registry = freshRegistry(),
            apkPath = apkPath,
        ).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    @Test
    fun `the update probe always returns parseable json`() = runBlocking {
        withTimeout(60_000) {
            val port = startDaemon(apkPath = null)
            withContext(Dispatchers.Default) {
                // 给足超时：`/update` 会去够外网（Gitee/GitHub），
                // 本机到外网慢的时候这条会花掉几秒——那是**网络**的问题，
                // 不是被测代码的问题。单源超时已经在 ReleaseFeed 里收到 3 秒。
                val http = HttpClient { install(io.ktor.client.plugins.HttpTimeout) {
                    requestTimeoutMillis = 30_000
                } }
                try {
                    val text = http.get("http://127.0.0.1:$port/update").bodyAsText()
                    // 这一行就是重点：**能解析**。手拼漏引号会在这里炸。
                    val obj = Json.parseToJsonElement(text).jsonObject
                    assertTrue(
                        obj.containsKey("version") && obj.containsKey("apkReady"),
                        "缺字段：$text",
                    )
                } finally {
                    http.close()
                }
            }
        }
    }

    /**
     * `apkVersion` 是**Server服务端手里那个文件自己的版本**。
     *
     * 手机靠它判断"Server服务端这个源能不能用"——实测踩到 `/update` 报最新 0.1.10
     * 而文件其实是 0.1.9，用户下完装上才发现版本不对。
     * 文件名规范（`…-0.1.14.apk`）就是为了让它读得出来。
     */
    @Test
    fun `the update probe reports the version of the local apk file`() = runBlocking {
        withTimeout(60_000) {
            // ⚠️ 用**真实形状**的文件名。`File.createTempFile` 会在前缀后拼一串随机数，
            // 把版本号搅成 `9.9.97562672312437152541`——那是测试自己造出来的假象，
            // 不是被测代码的问题（第一版就这么写了，被自己的用例"抓"了一次）。
            val dir = File.createTempFile("aircontrol-apk-dir", "").apply { delete(); mkdirs(); deleteOnExit() }
            val tmp = File(dir, "aircontrol-app-android7+-9.9.9.apk")
            tmp.writeText("not a real apk — 只需要文件名对")
            val port = startDaemon(apkPath = tmp.absolutePath)
            withContext(Dispatchers.Default) {
                // 给足超时：`/update` 会去够外网（Gitee/GitHub），
                // 本机到外网慢的时候这条会花掉几秒——那是**网络**的问题，
                // 不是被测代码的问题。单源超时已经在 ReleaseFeed 里收到 3 秒。
                val http = HttpClient { install(io.ktor.client.plugins.HttpTimeout) {
                    requestTimeoutMillis = 30_000
                } }
                try {
                    val obj = Json.parseToJsonElement(
                        http.get("http://127.0.0.1:$port/update").bodyAsText(),
                    ).jsonObject
                    assertEquals("true", obj["apkReady"]?.jsonPrimitive?.content, "文件在就该说可以下")
                    assertEquals(
                        "9.9.9",
                        obj["apkVersion"]?.jsonPrimitive?.content,
                        "要从**文件名**里读出这个文件自己的版本",
                    )
                } finally {
                    http.close()
                }
            }
        }
    }

    /** 没配 `--apk` 时：明说下不了，别指一个 404 过去。 */
    @Test
    fun `without an apk the probe says it is not ready`() = runBlocking {
        withTimeout(60_000) {
            val port = startDaemon(apkPath = null)
            withContext(Dispatchers.Default) {
                // 给足超时：`/update` 会去够外网（Gitee/GitHub），
                // 本机到外网慢的时候这条会花掉几秒——那是**网络**的问题，
                // 不是被测代码的问题。单源超时已经在 ReleaseFeed 里收到 3 秒。
                val http = HttpClient { install(io.ktor.client.plugins.HttpTimeout) {
                    requestTimeoutMillis = 30_000
                } }
                try {
                    val obj = Json.parseToJsonElement(
                        http.get("http://127.0.0.1:$port/update").bodyAsText(),
                    ).jsonObject
                    assertEquals("false", obj["apkReady"]?.jsonPrimitive?.content)
                    assertEquals("", obj["apkVersion"]?.jsonPrimitive?.content)
                } finally {
                    http.close()
                }
            }
        }
    }
}
