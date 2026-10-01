package dev.aircontrol.daemon.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * **Server服务端窗口 → Server服务端** 的"连接码"通道 ✓✓（2026-09-25 加，用户要求② ✓）。
 *
 * ## 为什么要这一层
 *
 * 窗口和Server服务端是**两个进程** ✓（`DesktopAdmin` 的注释写着"服务必须是独立进程" ✓），
 * 所以窗口**碰不到**Server服务端内存里的 `PinCode`/`PermCode` ✗ —— 它只能通过Server服务端开的
 * `/local/code` 那个**只认本机**的入口去读/切 ✓（见 `Main.handleLocalCode` ✓）。
 *
 * ## 为什么把"拼 URL / 解析"单独放
 *
 * 这两件事**能单测** ✓，而它们在 Swing 里就测不了 ✓（要起窗口才碰得到 ✓）。
 * 和 `ScreenTap`、`ScreenCaptureHint` 是同一个理由 ✓：**把容易错的那点几何/字符串从界面里拆出来** ✓。
 */
object LocalCode {

    /**
     * 一次调用的结果 ✓。
     *
     * ⚠️ **两个码都在里面** ✓✓（2026-09-25 加，用户要求 ✓："框内连接码要**两个**，
     * 一个临时一个永久" ✓）。[permCode] **只在刚生成那一刻有** ✓（`PermCode` 只存哈希 ✓，
     * 重启之后明文找不回来 ✓）→ 那时它是 null ✓，界面要**如实说"已设置"** ✓，绝不编 ✗。
     */
    data class State(
        val mode: String,
        val code: String,
        val hint: String,
        val tempCode: String? = null,
        val permCode: String? = null,
        val permSet: Boolean = false,
    ) {
        val isPerm: Boolean get() = mode == "perm"
    }

    /** 拼请求地址 ✓（`action` = status / switch / refresh ✓；`mode` 只有 switch 时要 ✓）。 */
    fun url(port: Int, action: String, mode: String? = null): String {
        val base = "http://127.0.0.1:$port/local/code?action=$action"
        return if (mode == null) base else "$base&mode=$mode"
    }

    /** 读本地令牌 ✓（Server服务端启动时写的 600 文件 ✓，见 `LocalToken` ✓）。 */
    fun readToken(home: Path): String? =
        runCatching { Files.readString(home.resolve("local-token")).trim() }
            .getOrNull()?.takeIf { it.isNotBlank() }

    /** 解析Server服务端回的 JSON ✓。**认不出就返回 null** ✓ —— 不猜 ✓（猜出来的"成功"最难查 ✗）。 */
    fun parseState(body: String): State? = runCatching {
        val o = Json.parseToJsonElement(body).jsonObject
        val mode = o["mode"]?.jsonPrimitive?.contentOrNull ?: return null
        val code = o["code"]?.jsonPrimitive?.contentOrNull ?: return null
        val hint = o["hint"]?.jsonPrimitive?.contentOrNull ?: ""
        // 这两个可能**没有** ✓（旧版Server服务端不报 ✓）—— 那就当 null ✓，界面显示"已设置/未设置" ✓
        val tempCode = o["tempCode"]?.jsonPrimitive?.contentOrNull
        val permCode = o["permCode"]?.jsonPrimitive?.contentOrNull
        val permSet = o["permSet"]?.jsonPrimitive?.contentOrNull == "true"
        State(mode, code, hint, tempCode, permCode, permSet)
    }.getOrNull()

    /** 解析错误信息 ✓（403 之类 ✓ —— 说出来比"没反应"强 ✓）。 */
    fun parseError(body: String): String? = runCatching {
        Json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /**
     * 真正去调一次 ✓。**任何失败都返回一条能读的话** ✓，不抛 ✓
     *（窗口的一次点击不该把界面搞崩 ✗）。
     */
    fun call(port: Int, token: String?, action: String, mode: String? = null): Result<State> {
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("还没拿到本地令牌（Server服务端起来后会写 local-token ✓）"))
        }
        return runCatching {
            val conn = (URI(url(port, action, mode)).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                // ⚠️ **必须超时** ✓：Server服务端没起来时 `connect` 会卡很久 ✓，而这是在**界面线程**上调的 ✗
                connectTimeout = 1_500
                readTimeout = 2_500
                setRequestProperty("X-AirControl-Local", token)
            }
            try {
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    throw IllegalStateException(parseError(body) ?: "Server服务端说 HTTP $code")
                }
                parseState(body) ?: throw IllegalStateException("Server服务端回的东西看不懂：${body.take(120)}")
            } finally {
                runCatching { conn.disconnect() }
            }
        }
    }
}
