package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `friendlyConnectError` 的判据（2026-10-01 加 ✓，**真机实测逼出来的** ✓）。
 *
 * ## 怎么来的
 *
 * **Android 真机走查**（and-D1 ✓）上，界面写着：
 *
 * ```
 * 连接失败：Connection refused ÷ 重试中（第 74 次）…
 * ```
 *
 * ⇒ **前半中文、后半英文原文** ✗ —— 独立裁判把它列为 **#2「符合真实世界」的 major** ✓。
 * 根因：`friendlyConnectError` 的表里**没有 `Connection refused`** ✗，
 * 于是掉进 `else -> raw`，**把异常原文直接当正文** ✗。
 *
 * ⚠️ 而 `else -> raw` 本身是**更深的病** ✗：**表永远列不全** ✓，
 * 任何没列到的英文都会漏到用户脸上 ✗。
 */
class FriendlyConnectErrorTest {

    /**
     * ⭐ **主判据**：`Connection refused` 必须被翻掉 ✓，而且**要说清是"端口上没人听"** ✓。
     *
     * ⚠️ 为什么不能只说"连不上" ✗✓：它和"超时 / 网络不通"是**两回事** ✓ ——
     * 这条的意思是**机器在、网通、但那个端口没程序** ✓。
     * 用户照着"检查网络"去查**永远查不出来** ✗（真机实测就是这个后果 ✓）。
     */
    @Test
    fun `Connection refused 要翻成端口上没人听`() {
        val out = friendlyConnectError("java.net.ConnectException: Connection refused")
        assertFalse(
            out.contains("Connection refused"),
            "不许把英文原文当正文 ✗（真机实测就是这么漏出去的）——实得：$out",
        )
        assertTrue(out.contains("端口"), "必须点出是端口这一层 ✓——实得：$out")
        assertTrue(
            out.contains("Server服务端") && out.contains("跑"),
            "必须给出该做什么：去那台机器上把 Server服务端启动起来 ✓——实得：$out",
        )
    }

    /** `ECONNREFUSED` 是同义词 ✓（Linux 那边报这个 ✓）。 */
    @Test
    fun `ECONNREFUSED 走同一条`() {
        val out = friendlyConnectError("connect ECONNREFUSED 100.118.136.81:8080")
        assertFalse(out.contains("ECONNREFUSED"), "同样不许漏原文 ✗——实得：$out")
        assertTrue(out.contains("端口"), "实得：$out")
    }

    /**
     * ⚠️ **兜底那条也要说人话** ✗✓ —— 这条是**给未来兜底**的 ✓：
     * **任何没列进表里的异常，正文都必须是中文人话** ✓，原文只许在括号里 ✓。
     */
    @Test
    fun `没列进表里的异常也不许把原文当正文`() {
        val weird = "SomeBrandNewIOException: the flux capacitor exploded"
        val out = friendlyConnectError(weird)
        assertTrue(
            out.startsWith("连不上"),
            "正文第一句必须是中文人话 ✗——实得：$out",
        )
        assertTrue(
            out.contains("技术细节：$weird"),
            "原文不许丢，要挪进括号 ✓（诊断要看它）——实得：$out",
        )
    }

    /** 已经翻好的那几条**不许被这次改动碰坏** ✓（回归 ✓）。 */
    @Test
    fun `原有那几条不受影响`() {
        assertTrue(
            friendlyConnectError("E_THROTTLED").contains("太频繁"),
            "限流那条还在 ✓",
        )
        assertTrue(
            friendlyConnectError("E_CLIENT_TOO_OLD").contains("版本过旧"),
            "版本过旧那条还在 ✓",
        )
        assertTrue(
            friendlyConnectError("java.net.SocketTimeoutException: timeout").contains("连不上"),
            "超时那条还在 ✓",
        )
        assertTrue(
            friendlyConnectError("").contains("连不上"),
            "空串那条还在 ✓",
        )
    }

    /**
     * ⚠️ **顺序判据**：`E_CERT_CHANGED` 必须**排在"连接被掐断"那条前面** ✓
     * （代码里 `:7199` 那段的注释讲了为什么 ✓：证书不匹配会被误报成"码不对" ✗，
     * 那是这张表里最坏的一种错 ✗）。
     */
    @Test
    fun `证书变了不许被误报成码不对`() {
        val out = friendlyConnectError("E_CERT_CHANGED:证书指纹变了")
        assertTrue(out.contains("证书指纹变了"), "要透出 Server服务端 给的原话 ✓——实得：$out")
        assertFalse(out.contains("连接码"), "不许说成码的问题 ✗——实得：$out")
    }
}

/**
 * [`friendlyConnectErrorShort`] 的判据 ✓（2026-10-05 加 ✓，**用户实测逼出来的** ✓）。
 *
 * ## 怎么来的
 *
 * 用户原话 ✓：
 * > 「服务端进程没有了，client 客户端连接应该正确显示问题是**服务端不可达** ✓。
 * >   网络或服务进程没有运行 ✓。」
 *
 * 实测（OPPO PKA110，抽屉里）那一行是**原始英文异常** ✗：
 * ```
 *   ● 127.0.0.1   Connection refused
 * ```
 * 根因：`deviceRow` 直接 `text(device.status)` ✗ —— 长版**早就翻好了** ✓，
 * 只是它 20 多字，**塞不进抽屉那一行的紧凑布局** ✗。
 *
 * ## 三条判据 ✗✓
 *
 * ① `Connection refused` 必须说出**"服务端没在跑"** ✓（用户点名的就是这层意思 ✓）；
 * ② **一个字英文都不许漏** ✓（"界面要说人话"那条 ✓ —— 表列不全时兜底也得是人话 ✓）；
 * ③ **必须够短** ✓ —— 它是给"一行塞不下"的地方用的 ✓，
 *    哪天有人往表里塞长句，这条会先红 ✓。
 */
class FriendlyConnectErrorShortTest {

    /** ⭐ 主判据：用户点名的这一条 ✓。 */
    @Test
    fun `服务端没在跑要说人话`() {
        assertTrue(
            friendlyConnectErrorShort("Connection refused").contains("没在跑"),
            "`Connection refused` 的确切含义是'机器在、网络通、那个端口上没人听' ⇒ 该说'服务端没在跑' ✓",
        )
        assertTrue(
            friendlyConnectErrorShort("java.net.ConnectException: Connection refused").contains("没在跑"),
            "带异常类名的形态也要认得 ✓",
        )
    }

    @Test
    fun `长版也不把连接被掐断说成连接码不对`() {
        val out = friendlyConnectError(
            "Failed to parse HTTP response: the server prematurely closed the connection",
        )
        assertFalse(out.contains("连接码不对"), "应与诊断“服务端断线”一致：$out")
        assertTrue(out.contains("中断"), "要说出连接被中断：$out")
    }

    /** 服务端进程没了也会 prematurely closed；短版不能据此说成“连接码不对”。 */
    @Test
    fun `连接被掐断不再误报连接码不对`() {
        val out = friendlyConnectErrorShort(
            "Failed to parse HTTP response: the server prematurely closed the connection",
        )
        assertFalse(out.contains("连接码"), "抽屉那行应与诊断“服务端断线”一致：$out")
    }

    /** 判据②：**表列不全也不许漏英文** ✓（本仓那条"界面要说人话" ✓）。 */
    @Test
    fun `一个字英文都不许漏出来`() {
        val raws = listOf(
            "Connection refused",
            "timeout",
            "No route to host",
            "Network is unreachable",
            "UnknownHost: aircontrol.local",
            "prematurely closed",
            "E_AUTH",
            "E_NOT_TRUSTED",
            "E_THROTTLED",
            "E_CLIENT_TOO_OLD",
            "E_CERT_CHANGED:x",
            // ★ 一条**表里没有的**英文 —— 兜底也必须是人话 ✓
            "SomeBrandNewErrorNobodyMappedYet",
            "",
        )
        raws.forEach { raw ->
            val out = friendlyConnectErrorShort(raw)
            // 先把本仓【正式叫法】抠掉再看 —— 「Server服务端」/「Client客户端」是
            // 术语规矩里明文规定的两个名字（见 AGENTS.md §4.5），它们含拉丁字母但必须这么写。
            // 第一版判据没扣，于是把正确的「等Server服务端同意」判成了漏英文 ——
            // 判据太粗，不是代码错。
            // 三个都是本仓【正式用词】：「Server服务端」「Client客户端」（AGENTS.md §4.5 明文规定）
            // 和「App」（长版原话就是「App 版本过旧，Server服务端不接受了」）。
            // 判据漏一个就会把正确的话判成错的 —— 这一条已经栽了两次（先 Server、后 App）。
            val cleaned = out
                .replace("Server服务端", "")
                .replace("Client客户端", "")
                .replace("App", "")
            assertTrue(
                cleaned.none { it in 'a'..'z' || it in 'A'..'Z' },
                "「$raw」翻出来还带英文：「$out」 ✗ —— 界面要说人话 ✓",
            )
            assertTrue(out.isNotBlank(), "「$raw」翻出来是空的 ✗")
        }
    }

    /** 判据③：**够短** ✓（它是给紧凑行用的 ✓）。 */
    @Test
    fun `每一条都要短到塞得进一行`() {
        val raws = listOf(
            "Connection refused", "timeout", "No route to host", "UnknownHost",
            "prematurely closed", "E_AUTH", "E_NOT_TRUSTED", "E_THROTTLED",
            "E_CLIENT_TOO_OLD", "E_CERT_CHANGED:x", "没见过的错",
        )
        raws.forEach { raw ->
            val out = friendlyConnectErrorShort(raw)
            assertTrue(out.length <= 10, "「$raw」⇒「$out」有 ${out.length} 字，太长了 ✗（抽屉那一行放不下）")
        }
    }

    /** 两个"不知道"要分开 ✓：没读到 ≠ 连不上 ✓。 */
    @Test
    fun `空白输入说还没连上`() {
        assertTrue(friendlyConnectErrorShort("").contains("还没"))
        assertTrue(friendlyConnectErrorShort("   ").contains("还没"))
    }
}

/**
 * [`friendlyLiveNote`] 的判据 ✓（2026-10-05 加 ✓，**用户实测逼出来的** ✓）。
 *
 * 连接历史那一行显示的是上游 `AirSession` 给的整句 ✓：
 * ```
 *   连接断开（Connection refused），重连中（第 6 次）…
 * ```
 * ⇒ 不翻的话用户看到的就是**半句中文 + 半句英文** ✗。
 */
class FriendlyLiveNoteTest {

    @Test
    fun `括号里的原始异常要被翻掉`() {
        val out = friendlyLiveNote("连接断开（Connection refused），重连中（第 6 次）…")
        assertTrue(out.contains("没在跑"), "该说「服务端没在跑」✓——实得：$out")
        assertFalse(out.contains("Connection refused"), "英文原文不许漏 ✗——实得：$out")
    }

    @Test
    fun `括号外面那半句【一个字都不许动】`() {
        // ⚠️ 这一条很要紧：`retryCountPart` 靠那个逗号切分 ✓（`PageModels.kt`）——
        //   整句换掉会把它的判据弄坏 ✗。
        val out = friendlyLiveNote("连接断开（Connection refused），重连中（第 6 次）…")
        assertTrue(out.startsWith("连接断开（"), "开头要原样 —— 实得：$out")
        assertTrue(out.endsWith("，重连中（第 6 次）…"), "结尾要原样（含那个逗号）—— 实得：$out")
        // 而且切分仍然有效 ✓
        assertEquals("重连中（第 6 次）…", retryCountPart(out))
    }

    @Test
    fun `形状②：连接失败 冒号 原始异常 除号 重试中`() {
        // ⚠️ 上游【另一条路】（`AirSession.kt:376 + 389`）—— 我第一版只认形状①，
        //   真机上主页那一行照样漏英文。这条钉的就是它。
        val raw = "连接失败：Connection refused ÷ 重试中（第 3 次 · 已试 12 秒）…"
        val out = friendlyLiveNote(raw)
        assertTrue(out.contains("没在跑"), "该说「服务端没在跑」✓——实得：$out")
        assertFalse(out.contains("Connection refused"), "英文原文不许漏 ✗——实得：$out")
        assertTrue(out.endsWith(" ÷ 重试中（第 3 次 · 已试 12 秒）…"), "后半句一个字都不许动 —— 实得：$out")
        assertTrue(out.startsWith("连接失败："), "前缀要原样 —— 实得：$out")
    }

    @Test
    fun `形状②里已经是人话的也不动`() {
        val already = "连接失败：连接码不对 ÷ 重试中（第 1 次）…"
        assertEquals(already, friendlyLiveNote(already))
    }

    @Test
    fun `认不出来就原样返回 —— 宁可留原文也别把话吞掉`() {
        val noParen = "连接断开，重连中（第 3 次）…"
        assertEquals(noParen, friendlyLiveNote(noParen))
        assertEquals("", friendlyLiveNote(""))
        assertEquals("随便什么", friendlyLiveNote("随便什么"))
        // 括号里已经是人话 ⇒ 不动它 ✓
        val already = "连接断开（连接码不对），重连中（第 1 次）…"
        assertEquals(already, friendlyLiveNote(already))
    }

    @Test
    fun `翻完之后还是人话`() {
        listOf(
            "连接断开（Connection refused），重连中（第 6 次）…",
            "连接断开（timeout），重连中（第 2 次）…",
            "连接断开（UnknownHost），重连中（第 9 次）…",
        ).forEach { raw ->
            val out = friendlyLiveNote(raw)
            val inner = out.substringAfter("（").substringBefore("）")
            val cleaned = inner.replace("Server服务端", "").replace("Client客户端", "").replace("App", "")
            assertTrue(
                cleaned.none { it in 'a'..'z' || it in 'A'..'Z' },
                "「$raw」⇒「$out」里那段还不是人话 ✗",
            )
        }
    }

    @Test
    fun `iOS 的 -1004 也要翻成"端口上没人听"`() {
        // 现场（2026-10-26 E2E）：停掉 Server服务端后，iOS 报的是
        //   NSURLErrorDomain Code=-1004 "Could not connect to the server."
        // 它和 Connection refused 是同一件事（机器在、网络通、端口没人听），
        // 但原来一个都匹配不上 ⇒ 掉进兜底那句"检查地址和端口、是不是同一个网络"。
        val raw = "连接失败：Exception in http request: Error Domain=NSURLErrorDomain Code=-1004 " +
            "\"Could not connect to the server.\""
        // 短版（列表那一行）：说"服务没在跑" ✓
        assertEquals("服务没在跑", friendlyConnectErrorShort(raw))
        // 长版（弹窗）：说清"端口上没有程序在听" ✓
        val long = friendlyConnectError(raw)
        assertTrue(
            long.contains("端口上没有程序在听"),
            "要说清是端口没人听，而不是让人去查网络：$long",
        )
    }

}
