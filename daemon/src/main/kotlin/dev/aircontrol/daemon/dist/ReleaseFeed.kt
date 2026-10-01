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
 * Server服务端**替手机**查最新版本，并对外分发安装包。
 *
 * ## 为什么必须由Server服务端来查
 *
 * 手机（尤其国内手机网络）常连不上 GitHub / Gitee；而Server服务端所在的机器通常是
 * 开发机，网络更好、往往还有代理。所以唯一稳定的结构是：
 *
 * ```
 * 手机 ──▶ Server服务端 ──▶ 外网（Gitee / GitHub）
 * ```
 *
 * 手机只连Server服务端，**永远不需要自己够得着 GitHub**。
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
     * 试一个源。顺序是**用户定的那一条** ✓：
     *
     * > 默认走系统的网络 —— 它是代理就代理 ✓，它不是就不是 ✓。
     * > 但是遇到网络问题，先去掉代理 ✓。还是不通就提示网络不通 ✓。
     *
     * 也就是 `[系统默认] → [直连]` ✓ —— **不是**「默认绕开代理」✗。
     *
     * ## 为什么以前是反的（先直连、再代理）
     *
     * 当时实测：这台机器上**直连 GitHub API = 200、走代理 = 403** ✗（代理出口被限流 ✓），
     * 于是写成了「直连优先」✓ —— 那在**代理坏掉**的机器上是对的 ✓，但在
     * **必须走代理才能上网**的环境里（公司网络、只放行代理出口 ✓）就反了 ✗：
     * 系统配的代理明明是对的，却先白等一次直连超时 ✗。
     *
     * 现在的模型两头都对 ✓：**先按系统设置走** ✓（代理可用就直接成 ✓），
     * 失败再去掉代理重试一次 ✓（应付「代理坏了但直连能通」✓）。
     *
     * ## 记住哪条路通了
     *
     * [workingProxy] 记住上次成功的那条 ✓ —— 否则每次检查都要先把坏的那条
     * 再等一遍超时 ✗（TIMEOUT_MS × 源数 × 次数，很容易就是十几秒 ✗）。
     * 记的是**进程内**的，重启会重新试 ✓（网络环境是会变的 ✓）。
     */
    /** 生产路径：系统代理从环境读 ✓。 */
    private fun fetch(source: Source): String? = fetch(source, proxyFromEnv())

    /** 可注入版（测试用 ✓ —— JVM 里改不了环境变量 ✗，只能把这条输入让出来 ✓）。 */
    internal fun fetch(source: Source, systemProxy: Proxy, known: Proxy? = null): String? {
        val attempts = attemptsFor(systemProxy, known)
        for (attempt in attempts) {
            val version = runCatching { fetchVia(source, attempt) }.getOrNull()
            if (!version.isNullOrBlank()) {
                workingProxy = attempt
                return version
            }
        }
        return null
    }

    /** 上次成功走的那条路（系统代理对象本身 / 直连）；null = 还不知道 ✓。 */
    @Volatile
    private var workingProxy: Proxy? = null

    /**
     * **试哪几条路、什么顺序** —— 抽成纯函数是为了能单测 ✓
     * （这条顺序是用户明确要求的 ✓，不该只靠读代码确认 ✗）。
     *
     * | 情况 | 顺序 |
     * |---|---|
     * | 已经知道哪条通了（[known] ✓） | 只走那条 ✓（不再白等坏的那条 ✗） |
     * | 系统没配代理 | 直连 ✓ |
     * | 系统配了代理 | **先系统代理** ✓ → 失败再直连 ✓ |
     */
    internal fun attemptsFor(system: Proxy, known: Proxy?): List<Proxy> = when {
        known != null -> listOf(known)
        system == Proxy.NO_PROXY -> listOf(Proxy.NO_PROXY)
        else -> listOf(system, Proxy.NO_PROXY)
    }

    internal fun fetchVia(source: Source, proxy: Proxy): String? {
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
            //
            // ⚠️⚠️ **预发布不参与"最新"** ✗✓（2026-09-29 线上实测抓到的真 bug ✓）：
            //   现场：这台Server服务端 `/update` 回的是 `0.2.0-rc1` ✗ —— 而正式版 `0.2.0`
            //   **早就发出去了** ✓（Gitee 数组实测是 `v0.1.83, v0.2.0-rc1, v0.2.0` ✓）。
            //   两层根因：① 数组顺序不可信 ✓；② 旧 [compareVersions] 把
            //   `0.2.0-rc1` 与 `0.2.0` 判成**相等** ✗（`rc1` 转不成数字 ⇒ 按 0 算 ✓）
            //   ⇒ `maxWith` 遇到相等**保留先出现的那个** ⇒ rc1 胜出 ✗。
            //   ⇒ 后果：0.1.83 的用户点「检查更新」**被告知最新版是个 rc** ✗ ——
            //     而 `docs/release-formal.md` §4-A 定的是「预发布不能变成 Latest」✓，
            //     只是那条规矩当时只覆盖 `latest.json` 那条路 ✗。
            //   ⇒ 现在**整体跳过预发布** ✓（与 GitHub `/releases/latest` 的语义一致 ✓；
            //     只剩预发布时返回 null ✓ ⇒ 交给下一个源 ✓，三条路口径这才一样 ✓）。
            tags.map { it.removePrefix("v") }
                .filter { it.isNotBlank() }
                .filterNot { isPrerelease(it) }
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
 * 这是不是**预发布**（`0.2.0-rc1` / `1.0.0-beta.2` 这种带后缀的）。
 *
 * 规矩来自 `docs/release-formal.md` §4-A：「**预发布不能变成 Latest**」✓ ——
 * 发布脚本对预发布**不写 `latest.json`** ✓、GitHub 的 `/releases/latest` 本身
 * 也**不含预发布** ✓；这条函数是让 **Gitee 的 releases 数组**那条路对上同样的口径 ✓
 * （Gitee 没有 "latest" 端点，只能列出来自己挑 ✓）。
 */
internal fun isPrerelease(v: String): Boolean = v.trim().removePrefix("v").contains('-')

/**
 * 比较 `a.b.c` 版本号：a 比 b 新返回正数。
 *
 * 逐段比数值而不是字符串——字符串比会把 `0.10.0` 判成比 `0.9.0` 旧。
 * 主段相同时按 semver：**没有后缀的更大**（`0.2.0` > `0.2.0-rc1`）。
 * 与 App 侧 `update/Updater.kt` 里的实现保持同一规则。
 *
 * ⚠️ **"没有后缀的更大"这一条是 2026-09-29 补的** ✗✓：原来 `split('.', '-')` 把
 * `0.2.0-rc1` 拆成 4 段、第 4 段 `rc1` 转不成数字就当 0 ✓ ⇒ 与 `0.2.0` **判成相等** ✗
 * ⇒ 挑最新时 rc 靠"先出现"胜出 ✗（线上 `/update` 实测回的就是 `0.2.0-rc1` ✓）。
 */
internal fun compareVersions(a: String, b: String): Int {
    val (coreA, preA) = splitVersion(a)
    val (coreB, preB) = splitVersion(b)
    repeat(maxOf(coreA.size, coreB.size)) { i ->
        val x = coreA.getOrNull(i)?.toIntOrNull() ?: 0
        val y = coreB.getOrNull(i)?.toIntOrNull() ?: 0
        if (x != y) return x - y
    }
    // 主段一样 ⇒ 没后缀的更大（0.2.0 > 0.2.0-rc1）✓
    if (preA.isEmpty() && preB.isEmpty()) return 0
    if (preA.isEmpty()) return 1
    if (preB.isEmpty()) return -1
    // 都有后缀 ⇒ 按 semver 比标识符：数字 < 字母；数字按数值、字母按字典序；
    // 标识符少的更小（1.0.0-alpha < 1.0.0-alpha.1）✓
    repeat(maxOf(preA.size, preB.size)) { i ->
        val x = preA.getOrNull(i) ?: return -1
        val y = preB.getOrNull(i) ?: return 1
        val xn = x.toIntOrNull()
        val yn = y.toIntOrNull()
        val cmp = when {
            xn != null && yn != null -> xn - yn
            xn != null -> -1
            yn != null -> 1
            else -> x.compareTo(y)
        }
        if (cmp != 0) return cmp
    }
    return 0
}

/** 拆成 `(主段, 预发布标识符)` —— `v0.2.0-rc.1` ⇒ `([0,2,0], [rc,1])`。 */
private fun splitVersion(v: String): Pair<List<String>, List<String>> {
    val s = v.trim().removePrefix("v")
    val core = s.substringBefore('-').split('.').filter { it.isNotBlank() }
    val pre = s.substringAfter('-', "").split('.').filter { it.isNotBlank() }
    return core to pre
}
