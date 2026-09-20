package dev.aircontrol.daemon.dist

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

/**
 * 执行端**替手机**查最新版本，并对外分发安装包。
 *
 * ## 为什么必须由执行端来查
 *
 * 手机（尤其国内手机网络）常连不上 GitHub / Gitee；而执行端所在的机器通常是
 * 开发机，网络更好、往往还有代理。所以唯一稳定的结构是：
 *
 * ```
 * 手机 ──▶ 执行端 ──▶ 外网（Gitee / GitHub）
 * ```
 *
 * 手机只连执行端，**永远不需要自己够得着 GitHub**。
 *
 * ## 代理：一个 Java 的坑
 *
 * Java **不读** macOS 的系统代理设置，也不读 `https_proxy` 环境变量——
 * 而这台机器上恰恰只有环境变量里有代理（ClashX 设的）。
 * 所以这里**自己读 `https_proxy` / `http_proxy`**，否则在有代理的机器上
 * 反而查不到（听起来反直觉，但实测如此）。
 */
object ReleaseFeed {

    /** 查版本时按顺序试的源。**Gitee 在前**——国内直连比 GitHub 稳得多。 */
    private val SOURCES = listOf(
        Source("gitee", "https://gitee.com/api/v5/repos/zhaoquan/aircontrol/releases?per_page=20", isArray = true),
        Source("github", "https://api.github.com/repos/chatterzhao/aircontrol/releases/latest", isArray = false),
    )

    /**
     * 单个源的超时。
     *
     * 从 8 秒收到 3 秒：这个接口是**手机点"检查更新"时同步等的**，
     * 8 秒 × 多个源意味着用户可能盯着转圈十几二十秒。
     * 宁可用一个快一点的源，也别让人干等——而且慢源的失败会拖累整个链。
     *
     * （这个改动也是被测试逼出来的：用例里 `/update` 因网络慢而超时失败，
     *   而**真实场景比测试更糟**——用户在弱网下会真的等这么久。）
     */
    private const val TIMEOUT_MS = 3000

    data class Source(val name: String, val url: String, val isArray: Boolean)

    /** 查到的结果。[source] 说明是哪个源给的，出问题时一眼能看出该查哪边。 */
    data class Found(val version: String, val source: String)

    /**
     * 按顺序试所有源，返回第一个成功的。
     *
     * **失败不抛**：查不到就返回 null，调用方回一句「查不到」。更新检查不该让任何东西崩。
     */
    fun latest(): Found? {
        for (source in SOURCES) {
            val version = runCatching { fetch(source) }.getOrNull()
            if (!version.isNullOrBlank()) return Found(version, source.name)
        }
        return null
    }

    /**
     * 试一个源。**先直连，再走代理。**
     *
     * 这个顺序是实测定的，不是拍脑袋：这台机器上
     * **直连 GitHub API = 200，走代理 = 403**（代理出口 IP 被 GitHub 限流了）。
     * 反过来写就会一直失败——明明网络是通的，却报「查不到」。
     *
     * 而 Gitee 是国内的，直连本来就更快，顺序一致。
     * 查版本只是一次很小的 API 调用，直连慢一点也无所谓。
     */
    private fun fetch(source: Source): String? {
        val proxy = proxyFromEnv()
        val attempts = if (proxy == Proxy.NO_PROXY) listOf(Proxy.NO_PROXY) else listOf(Proxy.NO_PROXY, proxy)
        for (attempt in attempts) {
            val version = runCatching { fetchVia(source, attempt) }.getOrNull()
            if (!version.isNullOrBlank()) return version
        }
        return null
    }

    private fun fetchVia(source: Source, proxy: Proxy): String? {
        val conn = (URI(source.url).toURL().openConnection(proxy) as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", if (source.isArray) "application/json" else "application/vnd.github+json")
            setRequestProperty("User-Agent", "aircontrol-daemon")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val element = Json.parseToJsonElement(body)
            // Gitee 返回**数组**，GitHub 返回**对象**。
            // 数组顺序**不可信**——Gitee 实测按「最旧在前」，拿第一条会永远报旧版本。
            // 所以自己比版本号挑最大的（见 [compareVersions]）。
            val tags: List<String> = if (source.isArray) {
                element.jsonArray.mapNotNull {
                    runCatching { it.jsonObject["tag_name"]?.jsonPrimitive?.content }.getOrNull()
                }
            } else {
                listOfNotNull(element.jsonObject["tag_name"]?.jsonPrimitive?.content)
            }
            // ⚠️ maxWith 两两比较，不能用 maxBy + compareVersions(x,"0")——
            // 那个键函数会把 0.1.1 和 0.1.2 都映成同一个值，max 恒取第一个。
            tags.map { it.removePrefix("v") }
                .filter { it.isNotBlank() }
                .maxWithOrNull { a, b -> compareVersions(a, b) }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 从环境变量里读代理。读不到就直连。
     *
     * 只看 `https_proxy` / `HTTPS_PROXY` / `http_proxy` / `HTTP_PROXY`，
     * 格式 `http://host:port` 或 `host:port`。
     */
    private fun proxyFromEnv(): Proxy {
        val raw = sequenceOf("https_proxy", "HTTPS_PROXY", "http_proxy", "HTTP_PROXY")
            .mapNotNull { System.getenv(it) }
            .firstOrNull { it.isNotBlank() }
            ?: return Proxy.NO_PROXY

        val cleaned = raw.removePrefix("http://").removePrefix("https://").removePrefix("socks5://").trimEnd('/')
        val host = cleaned.substringBefore(':')
        val port = cleaned.substringAfter(':', "").toIntOrNull() ?: return Proxy.NO_PROXY
        if (host.isBlank()) return Proxy.NO_PROXY

        return runCatching { Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)) }.getOrDefault(Proxy.NO_PROXY)
    }
}

/**
 * 比较 `a.b.c` 版本号：a 比 b 新返回正数。
 *
 * 逐段比数值而不是字符串——字符串比会把 `0.10.0` 判成比 `0.9.0` 旧。
 * 与 App 侧 update/Updater.kt 里的实现保持同一规则。
 */
internal fun compareVersions(a: String, b: String): Int {
    val pa = a.trim().removePrefix("v").split('.', '-')
    val pb = b.trim().removePrefix("v").split('.', '-')
    repeat(maxOf(pa.size, pb.size)) { i ->
        val x = pa.getOrNull(i)?.toIntOrNull() ?: 0
        val y = pb.getOrNull(i)?.toIntOrNull() ?: 0
        if (x != y) return x - y
    }
    return 0
}
