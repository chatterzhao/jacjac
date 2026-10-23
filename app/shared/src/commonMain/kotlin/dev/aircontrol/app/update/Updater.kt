package dev.aircontrol.app.update

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile

/**
 * 检查有没有新版本 —— **多源回退**。
 *
 * ## 为什么必须多源
 *
 * 实测：这台 Mac 走代理下 GitHub 的 APK 是 **1.18 MB/s（5 秒下完）**；
 * **绕过代理直连只有 19 KB/s，120 秒才下了 38%**。差 62 倍。
 * 手机没有代理，面对的就是后面那种情况——**连得上、下不动**。
 *
 * 根因是 GitHub 的下载**不是从 github.com 给的**，而是 302 跳到
 * `release-assets.githubusercontent.com` → `*.blob.core.windows.net`，
 * 这两个域名在国内手机网络上基本不可用。
 *
 * 所以：**任何依赖「用户设备能连 GitHub」的方案都不成立。**
 *
 * ## 三个源，按顺序试
 *
 * | 顺序 | 源 | 覆盖谁 | 手机要能连 |
 * |---|---|---|---|
 * | 1 | **Server服务端** | 局域网/Tailscale 内的所有用户 | 只需连Server服务端 |
 * | 2 | **Gitee** | 国内直连用户 | gitee.com（国内可达） |
 * | 3 | **GitHub** | 海外 / 有代理的用户 | github.com |
 *
 * **每一环都有下一跳兜底**，任何单一源挂掉都不致命。
 *
 * ## 边界：仍然只提示，不代装
 *
 * 多源只改变「从哪问、从哪下」，不改变「点不点、装不装由用户决定」。
 */

/** Gitee 镜像仓（国内可达）。 */
private const val GITEE_OWNER = "zhaoquan"
private const val GITEE_REPO = "aircontrol"

/** GitHub 主仓（海外 / 有代理）。 */
private const val GITHUB_OWNER = "chatterzhao"
private const val GITHUB_REPO = "aircontrol"

/** 下载页——查不到直链时让用户去这里。 */
const val DOWNLOAD_PAGE = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

/** GitHub 的附件下载基址。文件名与 Gitee 那份一致，所以能从文件名直接拼出来。 */
private const val GITHUB_DOWNLOAD_BASE = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download"
const val GITEE_PAGE = "https://gitee.com/$GITEE_OWNER/$GITEE_REPO/releases"

internal const val TIMEOUT_MS = 8000L

/**
 * 公开源，**按这个顺序试**。
 *
 * ## 为什么首选 raw 文件而不是 API
 *
 * 实测：**Gitee 的 API 对未认证请求直接限流**——
 * `403 Forbidden (Rate Limit Exceeded)`，带 token 才 200。
 * 而 App 不可能带 token（那等于把令牌发出去）。
 *
 * 所以改成读仓库里的一个**普通文件** `latest.json`（raw 地址）：
 * 不走 API、不限流、谁都能读。代价是每次发版要顺手更新它——
 * 发布脚本里加一行的事（见 scripts/publish-public.sh）。
 *
 * 两个 raw 都失败才退回 API。API 那边同样限流（GitHub 未认证 60 次/小时/IP），
 * 所以它只能当兜底，不能当主力。
 */
/**
 * 测试/调试用：把一个**本地 latest.json** 插到源列表最前面。
 *
 * 只由 Android **debug** 构建从 Intent extra 设置（见 `KuiklyRenderActivity`）；
 * release 构建不会设置它。它的用途是端到端验「检查更新 → 下载 APK → 拉起安装器」，
 * 不必真发一个 0.2.8。
 */
var testLatestJsonUrl: String? = null

private val PUBLIC_SOURCES = listOf(
    // 国内直连，走普通文件读取——**不是 API，不受 API 限流**
    Source(
        name = "gitee",
        url = "https://gitee.com/$GITEE_OWNER/$GITEE_REPO/raw/main/latest.json",
        kind = SourceKind.JSON_FILE,
    ),
    Source(
        name = "github",
        url = "https://raw.githubusercontent.com/$GITHUB_OWNER/$GITHUB_REPO/main/latest.json",
        kind = SourceKind.JSON_FILE,
    ),
    // ── 兜底：API ──
    // Gitee 没有 /releases/latest，只能列出来；而且**顺序不可信**
    // （实测按「最旧在前」，拿第一条会永远报旧版本），所以多取几条自己比。
    Source(
        name = "gitee-api",
        url = "https://gitee.com/api/v5/repos/$GITEE_OWNER/$GITEE_REPO/releases?per_page=20",
        kind = SourceKind.RELEASE_ARRAY,
    ),
    Source(
        name = "github-api",
        url = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest",
        kind = SourceKind.RELEASE_OBJECT,
    ),
)

private enum class SourceKind { JSON_FILE, RELEASE_ARRAY, RELEASE_OBJECT }

/**
 * `latest.json` 里跟**本端**对应的那个键。
 *
 * Client客户端目前只有 Android 一种形态。将来出 iOS / 鸿蒙时这里按编译目标取，
 * 而不是"取第一个"——取第一个会在那一刻静默下错包。
 */
private const val TARGET_PLATFORM_KEY = "android"

/** 一个可问的源。 */
private data class Source(val name: String, val url: String, val kind: SourceKind)

/**
 * 一次更新检查的结果。
 *
 * 区分「限流」和「失败」是实测踩出来的：GitHub 未认证接口限流返回 **403**，
 * 一律报「连不上」会让人去查一个根本不存在的网络问题。**归因错了比不说更坏。**
 */
sealed interface UpdateResult {
    /**
     * 查到了最新版本。
     *
     * [apkUrl] 非空表示**可以直接下**（Server服务端有文件，或源提供了附件直链）；
     * 为空则只能去 [pageUrl] 下载页。
     * [source] 说明是哪个源给的——出问题时一眼能看出该查哪边。
     */
    data class Ok(
        val latest: String,
        val source: String,
        val apkUrl: String? = null,
        val pageUrl: String = DOWNLOAD_PAGE,
        /** 可选的下载源，按**探测出的速度**排好序（空的表示没探到）。 */
        val candidates: List<DownloadSource> = emptyList(),
        /**
         * 这一版**用户可见的变化**（一句话）。
         *
         * 来自 `latest.json` 的 `notes` 字段 —— 以前只说"有新版本"、
         * **不说变了什么**，而手机上看不到 release 页面。
         * 空串 = 那一版没写（老版本的 latest.json 里就没这个字段）。
         */
        val notes: String = "",
        /** 可选：APK 的 SHA-256（小写十六进制）。空 = 这版没提供，跳过校验。 */
        val sha256: String = "",
    ) : UpdateResult

    /** 被限流了。不是故障，等一下再来。 */
    data object RateLimited : UpdateResult

    /** 所有源都问不到。 */
    data class Failed(val detail: String) : UpdateResult
}

/**
 * 比较 `a.b.c` 形式的版本号：**a 比 b 新返回正数**，相同返回 0。
 *
 * 逐段比数值，不按字符串比——字符串比会把 `0.10.0` 判成比 `0.9.0` 旧。
 *
 * ⚠️ **预发布这一段是 2026-09-29 补上的** ✗✓（以前这里写的是"当前发版都是纯数字版本，
 * 够用；真要用预发布再补"✗ —— 而**预发布早就在用了** ✓，`0.2.0-rc1` 就发过 ✓）。
 * 原来 `split('.', '-')` 把 `0.2.0-rc1` 拆成 4 段、第 4 段 `rc1` 转不成数字就当 0 ✓
 * ⇒ 与 `0.2.0` **判成相等** ✗ ⇒ 挑"最新"时顺序在前的那个胜出 ✗
 * ⇒ 线上实测：Server服务端 `/update` 回的"最新"是 **`0.2.0-rc1`** ✗（正式版 0.2.0 早就发了 ✓）。
 * 现在的规矩按 semver ✓：主段相同 ⇒ **没有后缀的更大**（`0.2.0` > `0.2.0-rc1` ✓），
 * 后缀之间也会排（`beta.1` < `rc1` < `rc2` ✓）。
 */
fun compareVersions(a: String, b: String): Int {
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
    // 都有后缀 ⇒ 数字 < 字母；数字按数值、字母按字典序；标识符少的更小 ✓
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

/**
 * 这是不是**预发布**（`0.2.0-rc1` / `1.0.0-beta.2` 这种带后缀的）。
 *
 * 规矩来自 `docs/release-formal.md` §4-A：「**预发布不能变成 Latest**」✓ ——
 * 发布脚本对预发布**不写 `latest.json`** ✓、GitHub 的 `/releases/latest` 本身
 * 也**不含预发布** ✓；这个函数是让 **Gitee 的 releases 数组**那条路对上同样的口径 ✓
 * （Gitee 没有 "latest" 端点，只能列出来自己挑 ✓）。
 */
fun isPrerelease(v: String): Boolean = v.trim().removePrefix("v").contains('-')

/**
 * 从一串 tag 里挑"最新" —— **整体跳过预发布** ✓。
 *
 * 跳过而不是"预发布排在正式版后面"就够：**只剩预发布时返回 null** ✓ ——
 * 这样调用方会去试下一个源 ✓，而另外两条路的口径本来就是"不含预发布" ✓
 * （GitHub `/releases/latest` ✓；`latest.json` ✓）。
 * 返回的字符串**不带 `v`**（拿到就能直接跟 `CLIENT_VERSION` 比 ✓）。
 *
 * ⚠️ 里面必须 `maxWith` **两两比较**：`maxBy { compareVersions(it, "0") }` 不是有效的
 * 排序键（`0.1.1` 和 `0.1.2` 跟 `"0"` 比都返回 1）⇒ 等于没挑 ✗（踩过 ✓）。
 */
fun pickLatestTag(tags: List<String>): String? =
    tags.map { it.removePrefix("v") }
        .filter { it.isNotBlank() }
        .filterNot { isPrerelease(it) }
        .maxWithOrNull { a, b -> compareVersions(a, b) }

/**
 * 查最新版本。按 Server服务端 → Gitee → GitHub 的顺序试，返回第一个成功的。
 *
 * @param daemonBase 当前Server服务端的基地址（如 `http://10.0.2.2:8080`）；没连接时传 null。
 *
 * **不抛异常**：更新检查失败不该让任何东西崩，也不该影响连接主流程。
 */
suspend fun checkForUpdate(daemonBase: String?): UpdateResult {
    // 1) 先问Server服务端。它是唯一能让手机**完全不碰外网**的路径，
    //    而且Server服务端所在机器通常网络更好（开发机、有代理）。
    if (!daemonBase.isNullOrBlank()) {
        askDaemon(daemonBase)?.let { return it }
    }

    // 2) 公开源
    var lastDetail = "没有可用的源"
    var sawRateLimit = false
    // ⚠️⚠️ **两个平台都要问，取最新那个**（2026-09-28 按用户要求改 ✓ ÷ 见 §354）——
    //   以前是**第一个成功就 return** ✗：Gitee 排在前面 ✓，而**两个平台可能各自滞后**
    //   （实测：0.1.83 发出去 ÷ Gitee 的 latest.json 还停在 0.1.82 ✗）⇒
    //   于是**用户看到的、和下载按钮指向的，都是旧的那个** ✗✓。
    //   ⇒ 现在：两个 raw 文件都问 ✓ ÷ 取**版本最高**的那个 ✓ ÷ **下载链接跟着它走** ✓
    //     （= "一个平台滞后不影响用户拿到新版本" ✓ ÷ 而 API 那两条仍是兜底 ✓）。
    var bestOk: UpdateResult.Ok? = null
    var jsonTried = 0
    val sources = buildList {
        testLatestJsonUrl?.takeIf { it.isNotBlank() }?.let {
            add(Source(name = "测试源", url = it, kind = SourceKind.JSON_FILE))
        }
        addAll(PUBLIC_SOURCES)
    }
    for (source in sources) {
        val client = newClient()
        try {
            val response = client.get(source.url) {
                header(HttpHeaders.Accept, "application/json")
            }
            val status = response.status.value
            if (status == 403 || status == 429) {
                // ⚠️ **不能在这里 return**：某个源限流不代表别的源也不行。
                // 实测踩到：Gitee 的 API 返 403，而 GitHub 明明 200，
                // 结果用户一点「检查更新」就被告知"查得太频繁"——**明明查得到**。
                // 记下来接着试下一个；全部都被限流才说频繁。
                sawRateLimit = true
                lastDetail = "${source.name} 限流"
                continue
            }
            if (status !in 200..299) {
                lastDetail = "${source.name} HTTP $status"
                continue
            }
            val body = response.bodyAsText()
            when (source.kind) {
                SourceKind.JSON_FILE -> {
                    // 仓库里的普通文件：
                    // {
                    //   "client": "0.1.12",
                    //   "releases": {
                    //     "page":      "https://gitee.com/…/releases",          ← 给人看的页面
                    //     "android":   { "minOs": "7", "url": "…/xxx.apk" },    ← 给机器下的直链
                    //     "macos":     { "minOs": "11", "arch": "arm64", "url": "…/xxx.zip" }
                    //     "macosIntel":{ "minOs": "11", "arch": "x64",   "url": "…/xxx.zip" }
                    //   }
                    // }
                    //
                    // ⚠️ macOS 的键按**架构**分：`macos` 永远是 arm64，Intel 在
                    // `macosIntel`。以前两个包共用一个键，于是 Intel 包会把 arm64
                    // 那条**覆盖掉**（文件名 glob 顺序）、`arch` 还解析成空串 ——
                    // Apple 芯片的用户照着直链下载会装不上。要取 Intel 包就得
                    // 认 `macosIntel`，别指望 `macos` 里能看到它。
                    val root = runCatching {
                        Json.parseToJsonElement(body).jsonObject
                    }.getOrNull()
                    val version = root?.get("client")?.jsonPrimitive?.content?.removePrefix("v")
                    if (version.isNullOrBlank()) {
                        lastDetail = "${source.name} 文件里没有 client 版本"
                        continue
                    }
                    val rel = root["releases"]?.let { runCatching { it.jsonObject }.getOrNull() }

                    // **下载走直链**，不是跳 release 页面：
                    // 用户对着页面自己挑包多半挑不准（文件名以前连系统和版本都没写）。
                    // Client客户端就是 Android，所以这里取 android 那条；
                    // 将来出 iOS / 鸿蒙时按平台再挑（那时 [targetPlatformKey] 才有多个值）。
                    val android = rel?.get(TARGET_PLATFORM_KEY)
                        ?.let { runCatching { it.jsonObject }.getOrNull() }
                    val apkFile = android?.get("file")?.jsonPrimitive?.content.orEmpty()
                    val apkUrl = android?.get("url")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    // 可选：发布脚本/手写 latest.json 时可以带 sha256（大小写、冒号、空格都容忍）
                    val sha256 = android?.get("sha256")?.jsonPrimitive?.content
                        ?.filter { it.isLetterOrDigit() }
                        ?.lowercase()
                        ?.takeIf { it.length == 64 }
                        .orEmpty()

                    // **两个源都列上**，让 App 自己去测哪个快。
                    // GitHub 那条按同样文件名拼——文件名规范了才拼得出来，
                    // 这也是「产物命名要带系统和版本」的一个实际好处。
                    val githubUrl = apkFile.takeIf { it.isNotBlank() }
                        ?.let { "$GITHUB_DOWNLOAD_BASE/v$version/$it" }
                    val candidates = buildList {
                        apkUrl?.let { add(DownloadSource("Gitee", it)) }
                        githubUrl?.let { add(DownloadSource("GitHub", it)) }
                    }

                    val ok = UpdateResult.Ok(
                        latest = version,
                        source = source.name,
                        apkUrl = apkUrl,
                        // 没有直链时退回**release 页面**（总有东西可点）
                        pageUrl = rel?.get("page")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                            ?: DOWNLOAD_PAGE,
                        candidates = candidates,
                        sha256 = sha256,
                    )
                    // ⭐ 记下"目前最高的那个"÷ 而不是立刻 return ✓
                    val cur = bestOk
                    if (cur == null || compareVersions(version, cur.latest) > 0) bestOk = ok
                    jsonTried++
                    // 两个 raw 文件都问过了 ⇒ 够了（API 是兜底 ÷ 不必每次都打 ✓）
                    if (jsonTried >= 2) bestOk?.let { return it }
                    continue
                }
                SourceKind.RELEASE_ARRAY, SourceKind.RELEASE_OBJECT -> {
                    val element = Json.parseToJsonElement(body)
                    // Gitee 返回**数组**，GitHub 返回**对象**。
                    // 数组那边**顺序不可信**（Gitee 实测「最旧在前」），所以自己挑最大的版本——
                    // 拿第一条会让用户永远看不到新版本。
                    val candidates: List<JsonObject> = if (source.kind == SourceKind.RELEASE_ARRAY) {
                        element.jsonArray.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                    } else {
                        listOf(element.jsonObject)
                    }
                    val entries = candidates.mapNotNull { obj ->
                        val tag = obj["tag_name"]?.jsonPrimitive?.content?.removePrefix("v")
                        if (tag.isNullOrBlank()) null else obj to tag
                    }
                    // ⚠️⚠️ **预发布不参与"最新"** ✗✓（2026-09-29 线上实测抓到的真 bug ✓，
                    //   见 [compareVersions] 的注释与 [pickLatestTag] ✓）：Gitee 数组实测是
                    //   `v0.1.83, v0.2.0-rc1, v0.2.0` ✓，而旧的比较把 rc 与正式版判成相等 ✗
                    //   ⇒ **rc 靠"先出现"胜出** ✗ ⇒ 用户被告知最新版是个 rc ✗。
                    //   现在：[pickLatestTag] 整体跳过预发布 ✓，只剩预发布时返回 null ✓
                    //   ⇒ 这条源就算"没查到"，交给下一个源（与 GitHub `/releases/latest`
                    //   不含预发布的口径一致 ✓）。
                    val latest = pickLatestTag(entries.map { it.second })
                    val best = latest?.let { v -> entries.firstOrNull { it.second == v } }
                    if (best == null) {
                        lastDetail = "${source.name} 返回里没有可用的正式版"
                        continue
                    }
                    val (obj, latestTag) = best
                    return UpdateResult.Ok(
                        latest = latestTag,
                        source = source.name,
                        apkUrl = apkAssetUrl(obj),
                        pageUrl = if (source.name.startsWith("gitee")) GITEE_PAGE else DOWNLOAD_PAGE,
                        // 老版本的 latest.json 里没有这个字段 → 取不到就是空串。
                        // ⚠️ 用 `element` 而不是别的名字：这个作用域里解析出来的是它。
                        // 而且有些源返回的是**数组**（RELEASE_ARRAY），`jsonObject` 会抛
                        // → 所以包一层 runCatching，取不到就当没有。
                        notes = runCatching {
                            element.jsonObject["notes"]?.jsonPrimitive?.content
                        }.getOrNull().orEmpty(),
                    )
                }
            }
        } catch (t: Throwable) {
            lastDetail = "${source.name} ${t::class.simpleName ?: "未知错误"}"
        } finally {
            runCatching { client.close() }
        }
    }
    // 循环走完还没早退（比如某个 raw 文件没答上来）⇒ 把问到的最高那个给出去 ✓
    bestOk?.let { return it }
    // 全部源都试过了：都被限流才说"频繁"，否则说具体原因
    return if (sawRateLimit) UpdateResult.RateLimited else UpdateResult.Failed(lastDetail)
}

/**
 * 问Server服务端「有新版本吗」。
 *
 * Server服务端回 `{"version":"0.1.1","source":"gitee","apkReady":true,"apk":"/aircontrol.apk"}`。
 * 返回 null 表示Server服务端这条路过不去（没起、或版本太老没这个端点），让调用方接着试公开源。
 */
private suspend fun askDaemon(base: String): UpdateResult? {
    val root = base.trimEnd('/')
    val client = newClient()
    return try {
        val response = client.get("$root/update")
        if (response.status.value !in 200..299) return null
        val obj = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val version = obj["version"]?.jsonPrimitive?.content.orEmpty()
        // Server服务端查不到时回空串——这不是错误，接着试公开源
        if (version.isBlank()) return null
        val apkReady = obj["apkReady"]?.jsonPrimitive?.content == "true"
        val apkPath = obj["apk"]?.jsonPrimitive?.content ?: "/aircontrol.apk"
        // **文件版本必须对得上**才把Server服务端当下载源。
        //
        // 实测踩到：`/update` 报"最新 0.1.10"，而Server服务端手里那个文件其实是 0.1.9
        // （发布流程出过包名与内容错位）。用户下完装上才发现版本不对——
        // 比"没更新"更糟，因为它让人以为更新成功了。
        val apkVersion = obj["apkVersion"]?.jsonPrimitive?.content.orEmpty()
        // ⚠️ **apk 必须是本站的相对路径**，不能是任意字符串。
        //
        // 它是Server服务端给的（明文 http，链路上谁都能改），而以前是直接 `root + apkPath`：
        // 一个 `@evil.example/payload.apk` 就能把整条 URL 变成
        // `http://<Server服务端>@evil.example/payload.apk` —— URL 里的 authority 是
        // **evil.example**，前面那截只是 userinfo。用户看到"来自Server服务端"的更新提示，
        // 下载并安装的却是别人的包。
        //
        // 只认 `/` 开头、且不含 `@` `?` `#` `//` 的路径：那种拼出来必然落在同一个 host 上。
        val safePath = apkPath.takeIf {
            it.startsWith("/") && !it.startsWith("//") &&
                it.none { c -> c == '@' || c == '?' || c == '#' || c == '\\' || c.isWhitespace() }
        }
        val direct = if (apkReady && apkVersion == version && safePath != null) {
            root + safePath
        } else {
            null
        }
        UpdateResult.Ok(
            latest = version,
            source = "Server服务端",
            apkUrl = direct,
            pageUrl = direct ?: DOWNLOAD_PAGE,
            // **也要进候选**：让下载走同一套"测速 + 探不通就退页面"的流程。
            // 早先只设了 apkUrl 没进候选，于是这条路直接 openUrl、不测速、
            // 也没有备用源——一条快路径变成了没有退路的路径。
            candidates = direct?.let { listOf(DownloadSource("Server服务端", it)) } ?: emptyList(),
        )
    } catch (_: Throwable) {
        null // Server服务端这条路不通，交给公开源
    } finally {
        runCatching { client.close() }
    }
}

/** 从 release JSON 里找 APK 附件的直链（Gitee 与 GitHub 的字段名相同）。 */
private fun apkAssetUrl(obj: JsonObject): String? {
    val assets = obj["assets"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return null
    val apk = assets.firstOrNull { asset ->
        runCatching { asset.jsonObject["name"]?.jsonPrimitive?.content.orEmpty().endsWith(".apk") }
            .getOrDefault(false)
    } ?: return null
    return runCatching { apk.jsonObject["browser_download_url"]?.jsonPrimitive?.content }.getOrNull()
}


/**
 * 打开外部链接。各平台自己实现（Android 是 Intent；将来 iOS / 鸿蒙各有各的）。
 *
 * 之所以要 expect/actual 而不是在共享代码里直接开：**打开浏览器是平台能力**，
 * Kuikly 的 UI 层跨平台，但这类系统交互必须每端实现。
 */
/**
 * 下载 APK 并拉起**系统安装器**（Android）；其他平台返回 false，调用方回退 openUrl。
 *
 * `onProgress` 是 0..100 的百分比；下载在线程池里跑，调用方负责切回 UI 线程。
 * 返回 true 只表示"安装器已经打开"，**不代表用户已经装上**（系统还要人点确认）。
 */
enum class ApkInstallResult {
    /** 系统安装器已打开（用户还要在系统界面确认）。 */
    OPENED,

    /** 下载/写文件/拉起安装器失败。 */
    FAILED,

    /** 下载完成但 SHA-256 对不上：**已丢弃，绝不拉起安装器**。 */
    CHECKSUM_MISMATCH,

    /** 下载完整，但 APK 的签名证书和当前 App 不一致：**已丢弃**。 */
    SIGNATURE_MISMATCH,
}

expect suspend fun installApkFromUrl(
    url: String,
    expectedSha256: String,
    onProgress: (Int) -> Unit,
): ApkInstallResult

/**
 * 「去开未知应用权限 → 回来」的握手。
 *
 * 页面点下载时发现没权限 ⇒ 打开设置并开始轮询；Activity 在 `onResume` 里
 * 看到权限已开就置位；页面下一个 tick 自动继续下载，不用用户再点一次。
 */
object UpdateRetry {
    @Volatile
    var awaiting: Boolean = false

    @Volatile
    private var ready: Boolean = false

    fun begin() {
        awaiting = true
        ready = false
    }

    /** Activity 每次 onResume 调；只有"刚从设置回来 + 权限已开"才置位。 */
    fun onResume(canInstall: Boolean) {
        if (awaiting && canInstall) {
            awaiting = false
            ready = true
        }
    }

    fun consume(): Boolean {
        val r = ready
        ready = false
        return r
    }
}

/** 这台设备当前允许本 App 拉起 APK 安装器吗？（Android 8+ 的"未知应用"开关） */
expect fun canInstallApk(): Boolean

/** 打开系统设置里**本 App** 的"允许安装未知应用"页（Android）。 */
expect fun openUnknownSourcesSettings()

expect fun openUrl(url: String)
