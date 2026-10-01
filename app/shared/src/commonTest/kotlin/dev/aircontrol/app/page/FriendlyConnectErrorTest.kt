package dev.aircontrol.app.page

import kotlin.test.Test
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
