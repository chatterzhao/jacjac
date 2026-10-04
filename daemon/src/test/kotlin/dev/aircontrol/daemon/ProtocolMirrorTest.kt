package dev.aircontrol.daemon

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **线协议有三份副本，这个测试盯着它们别漂。**
 *
 * ## 为什么需要它
 *
 * `AirMessage.kt` 在 daemon / client / app 里各有一份（Phase 0 就注明了
 * "Phase 0 复制自 daemon，Phase 1 抽公共模块"）。抽公共模块之前，
 * 这三份**只能靠人同步改** —— 而漏改的表现属于最难查的那一类：
 *
 * | 漏改的地方 | 现场表现 |
 * |---|---|
 * | daemon 少了字段 | Client客户端解析不到 → 界面上是**空白或 0**，不报错 |
 * | Client客户端少了字段 | 发出去的消息**丢字段**，daemon 按默认值处理 |
 * | app 少了字段 | 功能静默不生效，日志里什么都看不到 |
 *
 * 都不是崩溃，都是"某个东西不亮"。所以用测试盯住**字段名集合**。
 *
 * ## 它不检查什么
 *
 * 不管注释、不管顺序、不管默认值，也不管 `@SerialName` 都叫什么 ——
 * 只要求**三份讲同一套消息、每套消息有同一批字段名**。
 * 这样正常的注释改动不会误报，而真的漏了一个字段一定会红。
 */
class ProtocolMirrorTest {

    /**
     * **还有几份副本** ✓（相对仓库根 ✓）。
     *
     * ⚠️ **原来是三份** ✗✓（`daemon` / `client` / `app` ✓）—— 2026-09-30 把 `client` 那份**收掉了** ✓：
     * `client` 现在**直接编 `app` 那一份** ✓（见 `client/build.gradle.kts` 里的 `srcDir` ✓）。
     * 收它的理由 ✓：实测两份会各自漂移 ✓（当时 `app` 47 个 `@SerialName`、`client` 46 个 ✓，
     * 差的正是新加的 `awaiting_approval` ✓）—— 而**Server服务端的 E2E 测试用的就是 `client`** ✓
     * ⇒ 应用侧改协议，**测试根本覆盖不到** ✓（"测试绿着"≠"协议对得上" ✓）。
     *
     * ⇒ 所以这里**只剩两份** ✓；而"`client` 不许再长出自己的副本"这件事，
     * 由下面 [`client 不许再有自己的协议副本`] 那条测试盯着 ✓✓ —— 别只靠这句注释 ✓。
     */
    private val copies = mapOf(
        "daemon" to "daemon/src/main/kotlin/dev/aircontrol/daemon/protocol",
        "app" to "app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol",
    )

    @Test
    fun `client 不许再有自己的协议副本`() {
        val root = repoRoot()
        val stale = File(root, "client/src/main/kotlin/dev/aircontrol/client/protocol/AirMessage.kt")
        assertFalse(
            stale.exists(),
            "client 又长出了自己的协议副本 ✗：${stale.path}\n" +
                "它应当直接编 app 那一份（见 client/build.gradle.kts 里的 srcDir）—— " +
                "否则两份会各自漂移，而且【Server服务端 E2E 测的就不是应用在用的协议】了。",
        )
        val build = File(root, "client/build.gradle.kts").readText()
        assertTrue(
            build.contains("app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol"),
            "client/build.gradle.kts 里那句 srcDir 不见了 ✗ —— 协议共用的唯一机制就是它。",
        )
    }

    private fun repoRoot(): File {
        // Gradle 的 test 任务工作目录是子项目目录，但别依赖它 —— 显式往上找，
        // 找"同时有 daemon/ 和 app/ 的那个目录"。找不到就把路径打出来，别猜。
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        val tried = mutableListOf<String>()
        while (dir != null) {
            tried += dir.path
            if (File(dir, "daemon/build.gradle.kts").isFile && File(dir, "app").isDirectory) {
                return dir
            }
            dir = dir.parentFile
        }
        throw AssertionError("找不到仓库根（找同时含 daemon/build.gradle.kts 与 app/ 的目录）。试过：$tried")
    }

    private fun sources(root: File): Map<String, String> = copies.mapValues { (who, rel) ->
        // 读【整个目录】而不是一个文件（2026-10-05 改 ✓）。
        // 原来写死 `AirMessage.kt` ⇒ 一旦把协议拆成几个文件，
        // 搬出去的那部分【在这里就看不见了】⇒ 集合变小 ⇒ 这条测试【会莫名其妙地红】。
        // 目录扫描之后，"加一个协议文件"不需要改测试。
        val d = File(root, rel)
        assertTrue(d.isDirectory, "$who 那个协议目录不在：${d.path}")
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".kt") }?.sortedBy { it.name }
        assertTrue(!files.isNullOrEmpty(), "$who 那个协议目录里没有 .kt：${d.path}")
        // 拼成一份"虚拟源码"：下面几条断言都是【按集合比】的
        // （`@SerialName` ／ 类型名 ／ 参数名 ／ 签名），
        // 所以"逐文件各算各的"和"拼在一起算"结果一致 —— 而拼起来最省事。
        files!!.joinToString("\n") { it.readText() }
    }

    // ── 解析（故意宽松：只认形状，不认注释与排版）─────────────────────────────

    /** 剥掉块注释（KDoc 也算）。坑见 [paramsOf]。 */
    private fun stripBlockComments(src: String): String =
        src.replace(Regex("""/\*[\s\S]*?\*/"""), " ")

    /** 所有 `@SerialName("x")` 的 x。 */
    private fun serialNames(src: String): Set<String> =
        Regex("""@SerialName\("([^"]+)"\)""").findAll(src).map { it.groupValues[1] }.toSet()

    /** 所有顶层的 `data class X` / `object X` / `enum class X` 名字。 */
    private fun typeNames(src: String): Set<String> =
        Regex("""^(?:data class|object|enum class|sealed interface|class)\s+(\w+)""", RegexOption.MULTILINE)
            .findAll(src).map { it.groupValues[1] }.toSet()

    /**
     * `data class X(...)` 的构造参数名。
     *
     * 做法：找到参数表的 `(`，按括号深度扫到配对的 `)`，再按**顶层逗号**切开，
     * 每段取第一个标识符（跳过 `val`/`var`/注解）。
     * 比正则靠谱的地方是它不会被参数里的括号/逗号骗到。
     */
    private fun paramsOf(src: String, type: String): List<String>? {
        // 先把块注释剥掉：参数表里常有 KDoc（`/** 本机标识 */ val deviceId: String`），
        // 不剥的话那一段的开头是 `/`，字段名就取不出来了 —— 表现为"少读了一个字段"。
        val head = Regex("""data class\s+$type\s*\(""").find(stripBlockComments(src)) ?: return null
        val clean = stripBlockComments(src)
        var i = head.range.last
        var depth = 0
        val start = i
        while (i < clean.length) {
            when (clean[i]) {
                '(', '<', '[', '{' -> depth++
                ')', '>', ']', '}' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            i++
        }
        if (i >= clean.length) return null
        val body = clean.substring(start + 1, i)

        val parts = mutableListOf<String>()
        var d = 0
        val cur = StringBuilder()
        for (c in body) {
            when (c) {
                '(', '<', '[', '{' -> d++
                ')', '>', ']', '}' -> d--
            }
            if (c == ',' && d == 0) {
                parts += cur.toString(); cur.clear()
            } else {
                cur.append(c)
            }
        }
        if (cur.isNotBlank()) parts += cur.toString()

        return parts.mapNotNull { raw ->
            // 去掉注解与 val/var，取第一个标识符
            val cleaned = raw.lineSequence()
                .joinToString(" ") { it.substringBefore("//").trim() }
                .replace(Regex("""@\w+(\([^)]*\))?"""), " ")
                .replace(Regex("""\b(val|var)\b"""), " ")
                .trim()
            Regex("""^(\w+)\s*:""").find(cleaned)?.groupValues?.get(1)
        }
    }

    /** 每个类型的参数名，拼成可比对的一整块签名。 */
    private fun signature(src: String): Map<String, List<String>> =
        typeNames(src).sorted().associateWith { paramsOf(src, it).orEmpty() }

    // ── 断言 ────────────────────────────────────────────────────────────────

    /** 三份的 `@SerialName` 集合必须一致 —— 少一个就是"那条消息发不出去/收不到"。 */
    @Test
    fun `三份协议的 SerialName 集合一致`() {
        val all = sources(repoRoot()).mapValues { serialNames(it.value) }
        val union = all.values.flatten().toSet()
        all.forEach { (who, names) ->
            val missing = (union - names).sorted()
            val extra = (names - union).sorted()
            assertTrue(
                missing.isEmpty() && extra.isEmpty(),
                "$who 那份和另外两份对不上：缺 $missing；多 $extra",
            )
        }
        assertTrue(union.isNotEmpty(), "一个 @SerialName 都没解出来 —— 解析写错了，不是文件的问题")
    }

    /** 三份的类型名集合必须一致。 */
    @Test
    fun `三份协议的类型名集合一致`() {
        val all = sources(repoRoot()).mapValues { typeNames(it.value) }
        val union = all.values.flatten().toSet()
        all.forEach { (who, names) ->
            val missing = (union - names).sorted()
            assertTrue(missing.isEmpty(), "$who 那份少了这些类型：$missing")
        }
    }

    /**
     * **每个消息的字段名集合必须一致。** 这是最有价值的一条 ——
     * 漏一个字段不会崩，只会让某个东西不亮。
     */
    @Test
    fun `三份协议每个消息的字段名一致`() {
        val all = sources(repoRoot()).mapValues { signature(it.value) }
        val union = all.values.flatMap { it.keys }.toSet()

        val problems = mutableListOf<String>()
        for (type in union.sorted()) {
            val perCopy = all.mapValues { (_, sig) -> sig[type]?.sorted() }
            // 只在"至少一份有这个类型"时比；缺类型本身由上面那条断言管
            val present = perCopy.filterValues { it != null }
            val baseline = present.values.first()!!
            present.forEach { (who, params) ->
                if (params != baseline) {
                    val missing = (baseline - params!!.toSet()).sorted()
                    val extra = (params - baseline.toSet()).sorted()
                    problems += "$type / $who：缺 $missing；多 $extra"
                }
            }
        }
        assertTrue(problems.isEmpty(), "字段漂了：\n" + problems.joinToString("\n"))
    }

    /**
     * **两边协议版本必须能对上。**
     *
     * 这是"两边独立升级"最容易出事的地方，而且**失败方式是全量**的：
     * 只升 daemon 的 `MIN_SUPPORTED_CLIENT_PROTOCOL` 而忘了升 App 的
     * `CLIENT_PROTOCOL_VERSION`，**每一台手机都会被拒**（E_CLIENT_TOO_OLD），
     * 而错误信息只说"App 版本过旧" —— 不知道是因为我们漏升了一侧。
     *
     * 这次把线上类型从 `brain*` 改名成 `agent*` 就是破坏性改动，所以升了版本；
     * 这条测试保证那次升级是**成对**的，也保证以后再升不会漏一侧。
     */
    @Test
    fun `daemon 与Client客户端的协议版本对得上`() {
        assertEquals(
            dev.aircontrol.daemon.protocol.PROTOCOL_VERSION,
            dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION,
            "daemon 与 client 的协议版本不一致 —— 两边必须同时升",
        )
        assertTrue(
            dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION >=
                dev.aircontrol.daemon.protocol.MIN_SUPPORTED_CLIENT_PROTOCOL,
            "Client客户端协议版本低于 daemon 的最低要求 —— **每一台手机都会被拒**。" +
                "升了 daemon 的最低要求就必须同时升Client客户端。",
        )
        assertTrue(
            dev.aircontrol.daemon.protocol.MIN_SUPPORTED_CLIENT_PROTOCOL <=
                dev.aircontrol.daemon.protocol.PROTOCOL_VERSION,
            "最低要求不能高于 daemon 自己讲的版本",
        )
    }

    /** 解析器本身自检：拿一个已知类型验它读得对，否则上面几条可能全是空跑。 */
    @Test
    fun `解析器能读出已知消息的字段`() {
        val daemon = sources(repoRoot())["daemon"]!!
        val hello = paramsOf(daemon, "Hello")
        assertTrue(hello != null, "读不出 Hello 的参数 —— 解析器坏了")
        assertTrue(
            hello!!.containsAll(listOf("pin", "clientName", "deviceId")),
            "Hello 的字段读错了：$hello",
        )
        val approval = paramsOf(daemon, "ApprovalRequest")
        assertTrue(
            approval!!.containsAll(listOf("id", "tool", "detail", "deadlineMs")),
            "ApprovalRequest 的字段读错了：$approval",
        )
        assertTrue(serialNames(daemon).contains("approval_request"), "SerialName 读错了")
    }

    /**
     * ⭐⭐ **自报的帧，自己必须认得** ✓✓（2026-09-26 加 —— 真机上抓到的 ✗）。
     *
     * 真机日志（Server服务端自己打的 ✓）：
     * ```
     * <- {"type":"ping","ts":1790399837189}
     * [daemon] dropping undecodable frame: {"type":"ping","ts":1790399837189}
     * ```
     * 也就是说：**心跳 `ping` 被当成"看不懂的帧"丢掉了** ✗✓ —— 手机不会报错 ✓、
     * Server服务端也只是一行 debug ✓，而**心跳与它搭车带的流量统计全都不工作** ✗。
     *
     * 这条用**字面 JSON**（不是 `encodeMessage` 出来的 ✗）来钉 ✓ ——
     * 差别很关键 ✓：三份协议"互相编码得出来"不等于"**线上那一串真能解**" ✓。
     */
    @Test
    fun `心跳 ping 的字面 JSON 必须解得出来`() {
        val raw = """{"type":"ping","ts":1790399837189}"""
        val msg = dev.aircontrol.daemon.protocol.decodeMessageOrNull(raw)
        assertNotNull(msg, "解不出来就会被当坏帧丢掉（真机日志：dropping undecodable frame ✗）：$raw")
        assertTrue(msg is dev.aircontrol.daemon.protocol.Ping, "应当是 Ping，实际 ${msg::class.simpleName}")
    }
}
