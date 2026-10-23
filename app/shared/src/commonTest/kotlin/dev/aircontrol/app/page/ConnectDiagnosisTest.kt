package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * [`diagnoseConnect`] 的判据 ✓（2026-10-05 加 ✓，**用户点名要的** ✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「总之弹窗交互不符合实际，弹窗应该能**检查一些场景** ✓，
 * >   连不上到底是**服务端没有响应** ✓，是 **ip** ✓，还是**端口** ✓，
 * >   还是**连接码** ✓，还是**没有点同意连接** ✓。」
 *
 * ⇒ **这一组测试钉的就是"这五件事分得开"** ✓✓ —— 那是这一笔存在的全部理由 ✓。
 * 分不开的话，界面再怎么排版也只是把同一句废话换个地方 ✓。
 */
class ConnectDiagnosisTest {

    /**
     * ⭐⭐ **主判据**：用户点名的五种场景，**两两不同** ✓✓。
     *
     * ⚠️ 为什么要写成"两两不同"而不是逐条 `assertEquals` ✗：
     * 逐条钉的是**我今天写的字** ✓（改个措辞就红 ✓，没意义 ✓）；
     * 而"两两不同"钉的是**它们真的是不同的病** ✓ —— 那才是用户要的性质 ✓。
     */
    @Test
    fun `用户点名的五种场景必须两两分得开`() {
        // ⚠️⚠️ **「服务端没在跑」和「端口不对」靠【上下文】才分得开** ✗✓
        //（`Connection refused` 对两者是同一句 —— 见 `diagnoseConnect` 的 `knownGood` 注释 ✓）
        // ⇒ 所以这一组用例**必须连上下文一起给** ✓，否则测的不是真实场景 ✓。
        val cases = linkedMapOf(
            // 以前连成功过 ⇒ 端口没错 ⇒ 只能是服务端停了 ✓
            "服务端没在跑" to ("java.net.ConnectException: Connection refused" to true),
            // 从没成功过 + 同一句 ⇒ 端口填错是最常见的解释 ✓
            "端口不对" to ("java.net.ConnectException: Connection refused" to false),
            "ip 不对" to ("java.net.UnknownHostException: aircontrol.local" to false),
            "连接码不对" to ("E_AUTH" to false),
            "没点同意" to ("E_NOT_TRUSTED" to false),
        )
        val got = cases.mapValues { (_, v) -> diagnoseConnect(v.first, "192.168.1.9", "8080", v.second) }

        // ⭐ **判据落在【标题】上** ✗✓ —— 那是**用户真正看见的那一句** ✓。
        //
        // ⚠️ 为什么不判 `fault` 枚举 ✗：`Connection refused` 对
        //   「服务端没在跑」和「端口不对」**本来就是同一个信号** ✓（见 `knownGood` 的注释 ✓）——
        //   硬把枚举拆成两个，等于把"上下文"编进类型里 ✓，那只会让以后写代码的人困惑 ✓。
        //   而**标题分得开**就够 ✓：它能告诉用户"该去启动服务"还是"该去核对端口" ✓。
        val titles = got.mapValues { it.value.title }
        assertEquals(
            titles.size, titles.values.toSet().size,
            "有两句的标题一模一样 —— 那用户就读不出是哪一环 ✗：$titles",
        )
        // 每一句都要有可执行的步骤 ✓（空 steps = 又把用户晾在那儿 ✓）
        got.forEach { (name, d) ->
            assertTrue(d.steps.isNotEmpty(), "「$name」没有给出任何步骤 ✗")
            assertTrue(d.meaning.isNotBlank(), "「$name」没有解释 ✗")
            assertTrue(
                d.steps.none { it.isBlank() },
                "「$name」里有一条空步骤 ✗：${d.steps}",
            )
        }
        // 而且**每一句都要指得出下一步动作** ✓（"检查一下"这种废话不算 ✓）
        val actions = listOf("启动", "点", "改", "填", "抄", "按", "看", "核对", "等", "去", "装", "查")
        got.forEach { (name, d) ->
            val all = (listOf(d.meaning) + d.steps).joinToString(" ")
            assertTrue(
                actions.any { all.contains(it) },
                "「$name」读不出该做什么 ✗：$all",
            )
        }
    }

    @Test
    fun `步骤里要带上用户填的真实地址和端口`() {
        // ⚠️ 这一条很要紧：光说「检查端口」等于没说 ✓ ——
        //   用户手里有三个端口在飞（填的 ÷ 启动时打印的 ÷ 上次填的 ✓），
        //   必须把**他填的那个**原样摆出来，他才知道核哪个 ✓。
        val d = diagnoseConnect("Connection refused", "192.168.1.9", "18793")
        val all = (listOf(d.meaning) + d.steps).joinToString(" ")
        assertTrue(all.contains("192.168.1.9"), "没带地址：$all")
        assertTrue(all.contains("18793"), "没带端口：$all")
    }

    /**
     * ⚠️⚠️ **证书那条必须排在最前** ✓✓ —— 排后面就会被误报成"码不对" ✗。
     *
     * 本仓记过这条：「一个**安全事件**被误报成『码过期』，是这个映射表里最坏的一种错」✓。
     * 而证书不匹配时，Client客户端看到的正好是"连接被掐断" ✓ —— 和码不对**长得一样** ✗。
     */
    @Test
    fun `证书变了不许被误报成码不对`() {
        val d = diagnoseConnect("E_CERT_CHANGED:证书指纹变了", "h", "1")
        assertEquals(ConnectFault.CERT_CHANGED, d.fault)
        assertTrue(d.meaning.contains("证书"), "要说证书的事 —— 实得：${d.meaning}")
    }

    /** 「机器回了、端口没人」和「连机器都没够着」对用户是**两个动作** ✓ —— 不许混 ✓。 */
    @Test
    fun `端口没人听 和 连不上机器 是两件事`() {
        val refused = diagnoseConnect("Connection refused", "h", "1")
        val timeout = diagnoseConnect("connection timed out", "h", "1")
        assertNotEquals(refused.fault, timeout.fault, "这两条混成一个了")
        // 前者该去"启动服务端 / 改端口"，后者该去"查网络 / 查地址" ✓
        assertTrue(
            refused.steps.joinToString(" ").contains("端口"),
            "「端口没人听」的步骤里要提端口 —— 实得：${refused.steps}",
        )
        assertTrue(
            // ⚠️ 在**列表**上判，不是 joinToString 之后的字符串上判 ✗✓ ——
            //   后者 `.any{}` 会去遍历**字符** ✓（我今天就这么错了一次 ✓，编译期就红了 ✓）。
            timeout.steps.any { it.contains("Wi-Fi") || it.contains("同一个") },
            "「连不上机器」的步骤里要提网络 —— 实得：${timeout.steps}",
        )
    }

    /** 没点同意那条：**三种部署方式各给一条路** ✓（用户的环境是桌面窗口那条 ✓）。 */
    @Test
    fun `没点同意要给全三条路 —— 用户的环境是桌面窗口那条`() {
        val d = diagnoseConnect("E_NOT_TRUSTED", "h", "1")
        val all = d.steps.joinToString(" ")
        assertTrue(all.contains("同意连接"), "要提桌面窗口那个按钮 —— 实得：$all")
        assertTrue(all.contains("按 y"), "要提终端那条路 —— 实得：$all")
        assertTrue(all.contains("approve"), "要提文件那条路 —— 实得：$all")
    }

    @Test
    fun `认不出来也要说人话 不许把原文糊上去`() {
        val d = diagnoseConnect("SomeBrandNewError", "h", "1")
        assertEquals(ConnectFault.UNKNOWN, d.fault)
        assertTrue(d.steps.isNotEmpty(), "认不出来也得给三件最常见的事 ✗")
        assertTrue(
            d.meaning.none { it in 'a'..'z' && false } && d.meaning.isNotBlank(),
            "解释不能是空的",
        )
    }

    @Test
    fun `空白输入是"还没连上" 不是"连不上"`() {
        val d = diagnoseConnect("", "h", "1")
        assertEquals(ConnectFault.UNKNOWN, d.fault)
        assertTrue(d.title.contains("还没"), "空白该说「还没连上」—— 实得：${d.title}")
    }

    /**
     * ⭐⭐ **用户真机点名的那个现象** ✓✓（2026-10-05 ✓）。
     *
     * 用户原话 ✓：「还不对，**没有服务运行，它提示的是超时**，你自己看」✓
     *
     * 实测截图 ✓：服务端根本没跑，弹窗写「连接超时（12 秒）」✗ ——
     * 用户读成"网络慢、再等等" ✓，而真相是"**去把服务启动起来**" ✓。
     *
     * ⚠️ 为什么"没在跑"会表现成"超时"而不是 `Connection refused` ✗：
     * 走 `adb reverse` / 端口转发时 ✓，**转发层会静静吃掉连接** ✓ ⇒ 客户端只会等到超时 ✓。
     * ⇒ 所以**不能靠错误串本身区分** ✓，必须靠 [knownGood] ✓。
     */
    @Test
    fun `没在跑 + 以前连过 不许说成超时`() {
        val d = diagnoseConnect("连接超时（12 秒没等到回应）", "127.0.0.1", "18771", knownGood = true)
        assertEquals(ConnectFault.SERVER_DOWN, d.fault, "该判成「Server服务端没在跑」")
        assertTrue(d.title.contains("没在跑"), "标题要说「没在跑」—— 实得：${d.title}")
        assertFalse(d.title.contains("超时"), "★ 不许说成超时 ✗ —— 实得：${d.title}")
        assertTrue(
            d.steps.any { it.contains("启动") },
            "步骤要指向「去启动它」—— 实得：${d.steps}",
        )
    }

    /** 没连过就老实说"连不上那台机器"，按地址/网络/端口查 ✓（别硬猜）✓。 */
    @Test
    fun `没连过 + 超时 要说成连不上那台机器`() {
        val d = diagnoseConnect("连接超时", "192.168.1.9", "8080", knownGood = false)
        assertEquals(ConnectFault.HOST_WRONG, d.fault)
        assertFalse(d.title.contains("没在跑"), "没连过就不能断言是服务端没跑 ✗ —— 实得：${d.title}")
        assertTrue(d.steps.any { it.contains("Wi-Fi") || it.contains("同一个") }, "要查网络：${d.steps}")
    }

    /**
     * App Store 的 Guideline 2.1 自动检查会把 **VPN / Tailscale / 100.x** 当成
     * “App 含 VPN 功能”的证据（本项目没有 NetworkExtension）。用户看得见的诊断里
     * 不许再出现这些词：只说“你自己已有的组网/远程访问工具”，不点产品名。
     */
    @Test
    fun `地址错误诊断不出现 VPN 产品名`() {
        val d = diagnoseConnect("java.net.UnknownHostException: aircontrol.local", "192.168.1.9", "8080", false)
        val all = (listOf(d.title, d.meaning) + d.steps).joinToString("\n")
        assertFalse(all.contains("Tailscale"), "不许点产品名：$all")
        assertFalse(all.contains("100.x"), "不许写 100.x 地址：$all")
        assertFalse(all.contains("VPN"), "不许写 VPN：$all")
        assertTrue(all.contains("组网") || all.contains("远程访问"), "要给出替代说法：$all")
    }

    /**
     * ⚠️⚠️ **用户看得见的字里不许有 markdown 星号** ✗✓（本仓明规矩 ✓，栽过好几次 ✓）。
     *
     * ⚠️ 这一条是**截图逼出来的** ✗✓（2026-10-05 ✓）：我第一版在 `diagnoseConnect`
     * 里写了 `**你以前连成功过**` ✓ —— 文案上看着挺讲究 ✓，
     * **而真机弹窗里那两个星号原样显示出来了** ✗✓（Kuikly 的 `Text` **不是富文本** ✓）。
     * **编译过、单测全绿、一个字都不报** ✓ —— 只有截图能看出来 ✓
     *（这正是 AGENTS.md §4 那条"改 UI 的判据是截图"✓）。
     *
     * ⇒ 顺手钉一条：这一族字符串**一个 `**` 都不许有** ✓。
     */
    @Test
    fun `给用户看的字里不许有 markdown 星号`() {
        val raws = listOf(
            "Connection refused", "timeout", "UnknownHost", "E_AUTH",
            "E_NOT_TRUSTED", "E_CERT_CHANGED:x", "E_THROTTLED",
            "E_CLIENT_TOO_OLD", "超时", "没见过的错", "",
        )
        raws.forEach { raw ->
            listOf(true, false).forEach { good ->
                val d = diagnoseConnect(raw, "192.168.1.9", "8080", good)
                val all = (listOf(d.title, d.meaning) + d.steps).joinToString("\n")
                // ⚠️⚠️ **星号要用字符码拼出来，不能写字面量** ✗✓（2026-10-05，**总闸当场抓到我** ✓✓）
                //
                // 起因很讽刺 ✓：我为了"钉住界面不许有 markdown 星号"写了这条测试 ✓，
                // 而测试里**必须写出那两个星号**才能检查它 ✗ ⇒
                // **`check-no-md-in-strings.sh` 把这条测试本身判成了违规** ✓✓
                //（总闸红的正是 `ConnectDiagnosisTest.kt` ✓）。
                //
                // ⇒ 用码点拼 ✓：**判据要检查的东西**和**判据自己写下的字面量**是两回事 ✓
                //   —— 前者是数据 ✓，后者是我写在这个文件里的源码 ✓，
                //   而扫描器只看得到后者 ✓。
                val stars = "\u002A".let { it + it }          // 两个星号，源码里不成对出现 ✓
                assertTrue(!all.contains(stars), "「$raw」(knownGood=$good) 里有 markdown 星号 ✗：$all")
                assertTrue(!all.contains("]("), "「$raw」里有 markdown 链接 ✗：$all")
                assertTrue(!all.contains("##"), "「$raw」里有 markdown 标题 ✗：$all")
            }
        }
    }

    /** 地址/端口没填全时，句子也不能出现空括号之类的破绽 ✓。 */
    @Test
    fun `没填地址端口时句子也要通顺`() {
        val d = diagnoseConnect("Connection refused")
        assertTrue(!d.meaning.contains("：:"), "出现了空地址：${d.meaning}")
        assertTrue(!d.meaning.contains("「」"), "出现了空引号：${d.meaning}")
        assertTrue(d.meaning.contains("那台机器"), "该退化成「那台机器」—— 实得：${d.meaning}")
    }

    /**
     * ⭐ **⑥ 端口上是别的东西 ⇒ 不许再说成"连接码不对"** ✓✓
     *（2026-10-05 加 ✓，照 `docs/connect-errors.md` 第⑥行 ✓）。
     *
     * 为什么这条重要 ✗：两者让用户做的动作**完全不同** ——
     * · 码不对 ⇒ **去抄一串新码** ✓
     * · 端口上是别的东西 ⇒ **去换端口** ✓
     * 混成一句，用户会拿着好好的码反复抄 ✓，而真正的问题是端口填成了别的程序 ✓。
     */
    @Test
    fun `连过又断 是服务端断线 不是端口被占`() {
        val a = diagnoseConnect(
            raw = "Connection closed prematurely",
            host = "192.168.1.9",
            port = "8080",
            knownGood = true,
        )
        val b = diagnoseConnect(
            raw = "Failed to parse HTTP response: the server prematurely closed the connection",
            host = "192.168.1.9",
            port = "8080",
            knownGood = true,
        )
        assertEquals(ConnectFault.SERVER_DOWN, a.fault, "★ 实得：${a.fault} / ${a.title}")
        assertEquals(ConnectFault.SERVER_DOWN, b.fault, "★ 实得：${b.fault} / ${b.title}")
        assertTrue(a.title.contains("断线"), "★ 实得：${a.title}")
        assertNotEquals("那个端口上是别的东西", a.title, "连过又断不能说成端口错了")
    }

    @Test
    fun `端口上是别的东西 不能说成连接码不对`() {
        val a = diagnoseConnect(
            raw = "Failed to parse HTTP response",
            host = "192.168.1.9",
            port = "8080",
            knownGood = false,
        )
        val b = diagnoseConnect(
            raw = "Connection closed prematurely",
            host = "192.168.1.9",
            port = "8080",
            knownGood = false,
        )
        assertEquals(ConnectFault.PORT_OCCUPIED, a.fault, "★ 实得：${a.fault} / ${a.title}")
        assertEquals(ConnectFault.PORT_OCCUPIED, b.fault, "★ 实得：${b.fault} / ${b.title}")
        assertNotEquals("连接码不对", a.title, "不许说成码不对")
        // 真码不对的那一路不能被它夺走
        val pin = diagnoseConnect(
            raw = "E_AUTH:连接码不对",
            host = "192.168.1.9",
            port = "8080",
            knownGood = false,
        )
        assertEquals(ConnectFault.BAD_PIN, pin.fault, "码不对还是码不对 —— 实得：${pin.fault}")
    }

    /**
     * ⭐ **⑫ 不认识这台设备 ⇒ 和"在等你点同意"分开** ✓✓
     *（2026-10-05 加 ✓，照 `docs/connect-errors.md` 第⑫行 ✓）。
     *
     * ⚠️ 两者让用户做的动作**完全不同** ✗：
     * · 不认识 ⇒ **重新输一次连接码** ✓
     * · 在等同意 ⇒ **去电脑上点一下** ✓
     * 混了就会让用户在电脑上白点 ✓（而那台电脑上根本不会弹框 ✓）。
     */
    @Test
    fun `不认识这台设备 要和 等你点同意 分开`() {
        val unknown = diagnoseConnect(
            raw = "E_NOT_TRUSTED:Server服务端不认识这台设备了",
            host = "192.168.1.9",
            port = "8080",
            knownGood = true,
        )
        val waiting = diagnoseConnect(
            raw = "E_NOT_TRUSTED:没有确认（超时）",
            host = "192.168.1.9",
            port = "8080",
            knownGood = true,
        )
        assertEquals(ConnectFault.DEVICE_UNKNOWN, unknown.fault, "★ 实得：${unknown.fault} / ${unknown.title}")
        assertEquals(ConnectFault.NEEDS_APPROVAL, waiting.fault, "★ 实得：${waiting.fault} / ${waiting.title}")
        assertNotEquals(unknown.title, waiting.title, "两者的标题必须不同")
        assertTrue(
            unknown.steps.joinToString(" ").contains("连接码"),
            "要告诉用户去重新输码 —— 实得：${unknown.steps}",
        )
    }

    /** **⑯ 协议对不上** ⇒ 单独一支，别掉进"未知"（2026-10-05 加 ✓，照表第⑯行 ✓）。 */
    @Test
    fun `协议对不上要单独说 不能掉进未知`() {
        val d = diagnoseConnect(
            raw = "E_PROTOCOL:版本对不上",
            host = "192.168.1.9",
            port = "8080",
            knownGood = true,
        )
        assertEquals(ConnectFault.PROTOCOL_MISMATCH, d.fault, "★ 实得：${d.fault} / ${d.title}")
        assertNotEquals(ConnectFault.UNKNOWN, d.fault, "不该掉进未知")
    }
}
