package dev.aircontrol.app.update

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 检查有没有新版本。
 *
 * ## 边界：**只提示，不代装**
 *
 * 这个模块只做一件事：问一句「有没有新版本」，有就在设置页显示一行 + 一个按钮。
 * **点不点、装不装，是用户的事**——不做静默下载、不拉起安装器。三条理由：
 *
 * 1. 侧载场景里，用户对「App 自己把自己换掉」没有预期，第一反应会以为是恶意行为；
 * 2. 拉起安装器要额外权限，为一个低频操作不值；
 * 3. 这个项目一贯的边界是**只报告事实、把决定权留给人和 CLI**。
 *    更新这件事同理：我们把「有新版本」这个事实摆出来，不替用户决定。
 *
 * ## 为什么用 GitHub API，而不是自己托一个 latest.json
 *
 * Release 是现成的、公开的、天然最新的——多托一个文件就多一个**会过期**的东西
 * （而我们刚刚才吃过「文档说有、代码里没有」的亏）。代价是 GitHub 在国内可能慢或连不上，
 * 所以：**失败一律静默**。更新提示是锦上添花，绝不能因为它影响连接主流程。
 */
private const val OWNER = "chatterzhao"
private const val REPO = "aircontrol"
private const val API_LATEST = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

/** 下载页——用户点「去下载」时打开的就是它（永远指向最新 Release）。 */
const val DOWNLOAD_PAGE = "https://github.com/$OWNER/$REPO/releases/latest"

/** 请求超时。国内访问 GitHub 可能很慢，但也不该让用户干等。 */
private const val TIMEOUT_MS = 8000L

/**
 * 比较 `a.b.c` 形式的版本号：**a 比 b 新返回正数**，相同返回 0。
 *
 * 逐段比数值，不按字符串比——字符串比会把 `0.10.0` 判成比 `0.9.0` 旧。
 *
 * ⚠️ 局限：预发布后缀（`0.2.0-beta.1`）里的非数字段会被当 0。
 * 当前发版都是纯数字版本，够用；**真要用预发布再补语义化版本比较**。
 */
fun compareVersions(a: String, b: String): Int {
    val pa = a.trim().removePrefix("v").split('.', '-')
    val pb = b.trim().removePrefix("v").split('.', '-')
    repeat(maxOf(pa.size, pb.size)) { i ->
        val x = pa.getOrNull(i)?.toIntOrNull() ?: 0
        val y = pb.getOrNull(i)?.toIntOrNull() ?: 0
        if (x != y) return x - y
    }
    return 0
}

/**
 * 一次更新检查的结果。
 *
 * **为什么要区分「限流」和「连不上」**：实测踩过——GitHub 未认证接口限流返回
 * **403**，如果一律报成「连不上 GitHub」，用户会去查一个根本不存在的网络问题，
 * 而正确做法只是「等一会儿再点」。**归因错了比不说更坏。**
 */
sealed interface UpdateResult {
    /** 查到了最新版本号（如 `"0.1.1"`）。 */
    data class Ok(val latest: String) : UpdateResult

    /** 被限流了（403/429）。不是故障，等一下再来。 */
    data object RateLimited : UpdateResult

    /** 其它失败：断网、超时、被墙、HTTP 非 2xx。 */
    data class Failed(val detail: String) : UpdateResult
}

/**
 * 取公开仓最新 Release 的版本号。
 *
 * **不抛异常**：更新检查失败不该让任何东西崩，也不该影响连接主流程。
 */
suspend fun fetchLatestVersion(): UpdateResult {
    val client = HttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = TIMEOUT_MS
            connectTimeoutMillis = TIMEOUT_MS
        }
    }
    return try {
        val response = client.get(API_LATEST) {
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }
        val status = response.status.value
        when {
            status == 403 || status == 429 -> UpdateResult.RateLimited
            status !in 200..299 -> UpdateResult.Failed("HTTP $status")
            else -> {
                val latest = Json.parseToJsonElement(response.bodyAsText())
                    .jsonObject["tag_name"]
                    ?.jsonPrimitive
                    ?.content
                    ?.removePrefix("v")
                    ?.takeIf { it.isNotBlank() }
                if (latest == null) UpdateResult.Failed("返回里没有版本号") else UpdateResult.Ok(latest)
            }
        }
    } catch (t: Throwable) {
        UpdateResult.Failed(t::class.simpleName ?: "未知错误")
    } finally {
        runCatching { client.close() }
    }
}

/**
 * 打开外部链接。各端自己实现（Android 是 Intent；将来 iOS / 鸿蒙各有各的）。
 *
 * 之所以要 expect/actual 而不是在共享代码里直接开：**打开浏览器是平台能力**，
 * Kuikly 的 UI 层跨端，但这类系统交互必须每端实现。
 */
expect fun openUrl(url: String)
