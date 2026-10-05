package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **"服务在跑但连不上"必须说准是哪一环** ✓✓（2026-10-05 加 ✓，**用户真机点名** ✓✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「不对吧，难道不能准确判断是什么问题，**比如刚才的服务是启动的**」
 *
 * ## 病灶（截图拍到的 ✓）
 *
 * 服务端**在跑** ✓、只是连接码用过一次了 ✓ —— 而界面写的是：
 * ```
 *   连不上。检查地址和端口对不对、手机和Server服务端在不在同一个网络里。
 *   （技术细节：连接码不对或已失效（3 分钟过期、用过一次也作废））
 * ```
 * ⇒ **正文把人往"网络"上引，而括号里的原文才是真相** ✗✓ ——
 *   用户照着查网络，永远查不出来 ✓。
 *
 * ## 根因 ✗✓（这条测试钉的就是它）
 *
 * 服务端**本来就发准了** ✓：`Error(code = "E_AUTH", message = "连接码不对或已失效…")` ✓。
 * 而客户端**只存了 `message`，把 `code` 扔了** ✗ ⇒ 下游两张表（[friendlyConnectError] /
 * [diagnoseConnect]）都是**按 code 判**的 ✓ ⇒ 拿到纯中文 ⇒ **双双掉兜底** ✗✓。
 *
 * ⚠️ **这不是"表不够全"** ✗ —— 是**判据的输入被我们自己丢了** ✓。
 *   所以这里钉的不是"再多认几个中文词" ✗，而是
 *   **`CODE:原话` 这个形态必须被认出来** ✓（`DeviceSession` 现在就是这么存的 ✓）。
 */
class AuthCodeDiagnosisTest {

    /** ⭐⭐ 主判据：**服务在跑、码不对 ⇒ 必须说"码不对"，不许说网络** ✓✓。 */
    @Test
    fun `服务在跑但码不对 不许说成网络问题`() {
        val raw = "E_AUTH:连接码不对或已失效（3 分钟过期、用过一次也作废）"

        val d = diagnoseConnect(raw, "127.0.0.1", "18807")
        assertEquals(ConnectFault.BAD_PIN, d.fault, "该判成「连接码不对」—— 实得：${d.fault}")
        val all = (listOf(d.title, d.meaning) + d.steps).joinToString(" ")
        assertFalse(all.contains("同一个网络"), "★ 不许把人往网络上引 ✗ —— 实得：$all")
        assertFalse(all.contains("Wi-Fi"), "★ 不许提 Wi-Fi ✗ —— 实得：$all")

        // 长版（弹窗正文那句）也一样 ✓ —— 它就是原来那句胡说 ✓
        val long = friendlyConnectError(raw)
        assertFalse(long.contains("同一个网络"), "★ 长版也不许说网络 ✗ —— 实得：$long")
        assertTrue(long.contains("码"), "长版要说码的事 ✓ —— 实得：$long")
    }

    /** 同族：**没点同意**也要说准（用户点名要的那句 ✓）。 */
    @Test
    fun `服务在跑但没人点同意 要说"没有点同意连接"`() {
        val raw = "E_NOT_TRUSTED:Server服务端没有确认这次连接（没人确认（超时））"
        val d = diagnoseConnect(raw, "127.0.0.1", "18807")
        assertEquals(ConnectFault.NEEDS_APPROVAL, d.fault, "该判成「没点同意」—— 实得：${d.fault}")
        // ⚠️ 注意字面：是「**没有**点同意连接」（不是我脑子里那个「没点同意」✓）——
        //   我第一版断言就栽在这个字上 ✗，而**代码是对的** ✓。
        assertTrue(d.title.contains("没有点同意"), "标题要说这个 ✓ —— 实得：${d.title}")
        assertFalse(
            (listOf(d.meaning) + d.steps).joinToString(" ").contains("同一个网络"),
            "不许说网络 ✗",
        )
    }

    /** 安全事件：**证书变了**不许被误报成码不对（本仓记过"最坏的一种错" ✓）。 */
    @Test
    fun `证书变了要排在码不对前面`() {
        val raw = "E_CERT_CHANGED:证书指纹变了"
        assertEquals(ConnectFault.CERT_CHANGED, diagnoseConnect(raw, "h", "1").fault)
        assertTrue(friendlyConnectError(raw).contains("证书"), "长版也要说证书")
    }

    /**
     * ⚠️ **没有 code 的老形态仍然要能兜住** ✓ —— 上游万一改回只发中文 ✓，
     * 也不能又变成"检查网络" ✗（那是这一轮之前的行为 ✓）。
     */
    @Test
    fun `就算只剩中文原话 也要说准是码不对`() {
        val raw = "连接码不对或已失效（3 分钟过期、用过一次也作废）"
        val d = diagnoseConnect(raw, "127.0.0.1", "18807")
        // ⚠️ **不只要"别说错"，还要"说对"** ✗✓ ——
        //   只断言"不含网络"的话，返回「连不上（认不出来）」也能过 ✓，
        //   而用户要的恰恰是**准确说出是哪一环** ✓（他的原话：「难道不能准确判断」✓）。
        assertEquals(ConnectFault.BAD_PIN, d.fault, "只剩中文原话时该判成码不对 —— 实得：${d.fault}")
        assertTrue(d.title.contains("码"), "标题要说码 —— 实得：${d.title}")
        assertFalse(
            (listOf(d.title, d.meaning) + d.steps).joinToString(" ").contains("同一个网络"),
            "又胡说成网络了 ✗：${d.title} / ${d.meaning}",
        )
        // 长版同理 ✓
        assertTrue(friendlyConnectError(raw).contains("码"), "长版也要说码")
    }
}
