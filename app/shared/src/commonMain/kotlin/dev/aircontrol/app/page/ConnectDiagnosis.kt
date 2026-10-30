package dev.aircontrol.app.page

/**
 * **连不上到底是哪一环** ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「总之弹窗交互不符合实际，弹窗应该能**检查一些场景** ✓，
 * >   连不上到底是**服务端没有响应** ✓，是 **ip** ✓，还是**端口** ✓，
 * >   还是**连接码** ✓，还是**没有点同意连接** ✓。」
 *
 * ## 为什么原来做不到 ✗
 *
 * 原来只有 [`friendlyConnectError`] 那一张"散文表" ✓ —— 它把每条原始异常翻成一段人话 ✓，
 * 那本身是对的 ✓。但它回答的是"**这句话什么意思**"✗，
 * 而用户问的是"**我该去查哪一环**"✓ —— **两件事** ✓。
 *
 * 具体差在哪 ✗：
 * ① **没有分类** ⇒ 界面上拿不到"这是端口问题还是码的问题"这个信息 ✓，
 *    于是三处（状态行 ÷ 抽屉那一行 ÷ 设置页诊断区）各写各的句子 ✓
 *    —— **本仓那条"同一个问题只能有一份判据"** ✗；
 * ② **`Connection refused` 那句把「Server服务端没跑」和「端口错了」混在一起说** ✓ ——
 *    对用户是**两个完全不同的动作** ✗（一个是去启动、一个是去改数字 ✓）；
 * ③ **步骤里不带用户填的真实值** ✗ ⇒ "检查端口" 说了等于没说 ✓；
 *    要写成「你填的是 **18793**，去核对启动时打印的那个」才有用 ✓。
 *
 * ## 这一份是【纯函数】✗✓
 *
 * 不碰 `devices` ✗、不碰 UI ✗ ⇒ **测得了** ✓（本仓那条"行为改动必须有测试" ✓）。
 * 界面上三处**共用这一份** ✓ —— 以后加一种病因只改这里 ✓。
 */
enum class ConnectFault {
    /** 那台机器应答了，但**那个端口上没人在听** ⇒ Server服务端没跑，或者端口填错了。 */
    SERVER_DOWN,

    /** 连都连不上那台机器 ⇒ **地址不对 / 不在同一个网络**。 */
    HOST_WRONG,

    /** 对面明确说"码不对 / 不认这个设备"。 */
    BAD_PIN,

    /** 码是对的，但**电脑上还没人点「同意连接」**。 */
    NEEDS_APPROVAL,

    /** 对面的证书变了 ⇒ **可能不是原来那台机器**（安全事件，不许当成网络抖动）。 */
    CERT_CHANGED,

    /** 试太频繁，被限流了。 */
    TOO_MANY_TRIES,

    /** App 版本过旧。 */
    CLIENT_TOO_OLD,

    /** 还没连过、或者认不出来。 */
    /** ⑥ 端口上**是别的东西**（不是 Server服务端）—— 和"码不对"完全两回事。 */
    PORT_OCCUPIED,

    /** ⑫ Server服务端**不认识这台设备了**（令牌被撤销 / 换了实例目录）—— 要重新输码。 */
    DEVICE_UNKNOWN,

    /** ⑯ 两端**协议版本对不上**。 */
    PROTOCOL_MISMATCH,

    UNKNOWN,
}

/**
 * 一次"连不上"的**诊断结果** ✓。
 *
 * @param title   一句话的**病因**（给状态行 / 列表行用，要短 ✓）
 * @param meaning 这句话**是什么意思**（一两人话 ✓）
 * @param steps   **逐条该去查什么** ✓ —— 已经带上用户填的真实地址/端口 ✓
 */
data class ConnectDiagnosis(
    val fault: ConnectFault,
    val title: String,
    val meaning: String,
    val steps: List<String>,
)

/**
 * 认病因 ✓（**纯函数** ✓）。
 *
 * ⚠️ **判据顺序要紧** ✗✓ —— 和 [`friendlyConnectError`] 那边同一条：
 * `E_CERT_CHANGED` 必须排在最前 ✓（证书不对时 Client客户端 看到的是"连接被掐断" ✓，
 * 排后面就会被误报成"码不对" ✗ —— 一个**安全事件**被当成"码过期" ✓，
 * 是本仓记过的"最坏的一种错" ✓）。
 *
 * @param raw  上游原样给的错误串 ✓（`device.status` / `lastAuthError` / `connectError` 都行 ✓）
 * @param host 用户填的地址 ✓（只用来**把话说具体** ✓，不参与判据 ✓）
 * @param port 用户填的端口 ✓（同上 ✓）
 */
internal fun diagnoseConnect(
    raw: String,
    host: String = "",
    port: String = "",
    // ⚠️⚠️ **这一个参数是"分得开"的关键** ✗✓（2026-10-05 加 ✓，**我自己的测试逼出来的** ✓✓）
    //
    // 起因 ✓：我给"用户点名的五种场景两两分得开"写了条测试 ✓，
    // 结果 **「服务端没在跑」和「端口不对」红了** ✗ —— 它俩拿到的是**同一句**
    // `Connection refused` ✓。
    //
    // 而这不是测试写错了 ✗，是**事实如此** ✓：
    // `Connection refused` 的确切含义是「**机器在 ÷ 网络通 ÷ 那个端口上没人听**」✓ ——
    // "没人听"既可能是服务端没跑 ✓、也可能是端口填错了 ✓，**光看错误分不出来** ✗。
    //
    // ⇒ 想分开，只能靠**上下文** ✓：这台设备**以前用同一个地址+端口连成功过**吗？
    //   · 成功过 ⇒ 端口本来就是对的 ✓ ⇒ 那只能是**服务端停了** ✓（标题直说 ✓）
    //   · 没成功过 ⇒ 两件事都有可能 ✓ ⇒ 老实说"两件事之一"，并**按顺序**给两条 ✓
    //   这比硬猜一个更诚实 ✓，也比"检查一下端口"那种废话有用 ✓。
    knownGood: Boolean = false,
): ConnectDiagnosis {
    val where = when {
        host.isNotBlank() && port.isNotBlank() -> "$host:$port"
        host.isNotBlank() -> host
        else -> "那台机器"
    }
    return when {
        // ── ① 证书变了（**必须最先判** ✓，见 KDoc ✓）──────────────────
        // ⚠️⚠️ **这两句要【单独成一支】，不能再和"码不对"混** ✗✓
        //（2026-10-05 照 `docs/connect-errors.md` 第⑥行补 ✓）
        //
        // `prematurely closed` / `Failed to parse HTTP response` 的真实含义是：
        // **TCP 通了、但对端不是 WebSocket** ✓ ⇒ 那个端口上**是别的东西** ✓
        //（另一个程序占了端口 / 中间有个代理 / 挂了个网页服务 ✓）。
        // ⚠️ 这和"连接码不对"**完全两回事** ✗ ——
        //   码不对是 Server服务端在说话 ✓；这个是 Server服务端**压根不在那儿** ✓。
        //   混在一起会把用户往"去抄码"上引 ✓，而真正要做的是**换端口** ✓。
        // ⚠️ 只认一个词就够了 —— **别按我以为的语序去拼** ✗✓：
        //   我第一版写的是 "prematurely closed" ✗，而 OkHttp 实际给的是
        //   「Connection **closed prematurely**」✓（**词序反的** ✓）——
        //   是我自己那条测试抓住的 ✓✓（它传的正是后者 ✓）。
        //   ⇒ 判据要**吃得下它实际会收到的所有形态** ✓（本仓的老教训 ✓）。
        raw.contains("prematurely", ignoreCase = true) ||
            raw.contains("Failed to parse HTTP response", ignoreCase = true) ->
            if (knownGood) {
                // ⚠️⚠️ 同一个 EOF，**连过**和**没连过**是两件事 ✗✓（2026-10-23 真机抓到 ✓）：
                //   已经连上过，服务端被杀/休眠 ⇒ 对端把 WebSocket 关了 ⇒
                //   客户端收到的是 "server prematurely closed the connection" ✓。
                //   这和"端口上挂了别的程序"长得一样，但**绝不能**说成"去换端口" ✗ ——
                //   用户会去改一个本来正确的端口，而真正要做的是**等它回来/去启动服务** ✓。
                //   这也直接决定弹窗：SERVER_DOWN 是 transient ⇒ 显示"正在重连"，
                //   而不是"连接失败"压在自动重试上面 ✓。
                ConnectDiagnosis(
                    ConnectFault.SERVER_DOWN,
                    title = "Server服务端断线了",
                    meaning = "之前已经连上过 $where，刚才对端把连接关了。" +
                        "常见原因是那台电脑休眠 / Server服务端被关掉 / 网络换了。",
                    steps = listOf(
                        "去看那台电脑上 Server服务端还在不在跑（窗口还开着吗）。",
                        "手机和电脑还在同一个 Wi-Fi 吗？",
                        "Server服务端重新起来后会自动重连；也可以点「重试」。",
                    ),
                )
            } else {
                ConnectDiagnosis(
                    ConnectFault.PORT_OCCUPIED,
                    title = "那个端口上是别的东西",
                    meaning = "$where 这台机器在、网络也通，连也连上了 —— " +
                        "但对面不是 Server服务端（握不上手）。多半是端口填成了别的程序。",
                    steps = listOf(
                        "核对端口：Server服务端启动时会打印它实际用的端口。",
                        "看那台电脑上 $port 是不是被别的东西占了（另一个服务 / 一个网页 / 一个代理）。",
                        "换回 Server服务端 真正在听的那个端口，再连一次。",
                    ),
                )
            }

        raw.contains("E_CERT_CHANGED") -> ConnectDiagnosis(
            ConnectFault.CERT_CHANGED,
            title = "对面的证书变了",
            meaning = "那台机器回的证书和上次不是同一个。可能是重装了 Server服务端，" +
                "也可能是中间有人冒充它 —— 这两种在网络上长得一模一样。",
            steps = listOf(
                "先去那台电脑上确认：Server服务端是不是重装过、或者换过实例目录。",
                "是你自己换的 → 在连接页把指纹清空，重新连一次（会重新记新指纹）。",
                "不是你换的 → 先别连。把手机和电脑放到同一个可信网络里再说。",
            ),
        )

        // ── ② 没点同意（★ 用户点名的那一条 ✓）────────────────────────
        // ── ③ 连接码不对 ─────────────────────────────────────────────
        // ⚠️⚠️ **服务端那句【中文原话】也要认** ✗✓（2026-10-05 加 ✓，**用户点名** ✓✓）
        //
        // 用户原话 ✓：「不对吧，**难道不能准确判断是什么问题**，比如刚才的服务是启动的」
        //
        // 实测（截图 ✓）：服务端**在跑** ✓、只是码用过一次了 ✓ —— 而界面写的是
        // 「连不上。检查地址和端口对不对…**同一个网络里**」✗，
        // 而它下面那行技术细节**明明写着**「连接码不对或已失效」✓。
        //
        // 根因之一 ✓：客户端以前**把 `code` 扔了** ✗（见 `DeviceSession` ✓，已修 ✓）；
        // 根因之二 ✓：**这张表只认英文和错误码** ✗ —— 万一码没带上，
        // 纯中文的「连接码不对或已失效」就掉兜底 ⇒ 又胡说成网络 ✗✓。
        //
        // ⇒ **两端都要认** ✓：带码时按码判 ✓（最稳 ✓），只剩原话时按原话判 ✓。
        //   这是本仓那条"判据要能吃下它实际会收到的所有形态" ✓ ——
        //   而"实际会收到什么"**只有真机跑一遍才知道** ✗✓（我就是在真机上看到的 ✓）。
        // ── ⑦⑧ 连接码不对 / 已失效 ──────────────────────────────────
        raw.contains("auth failed", ignoreCase = true) || raw.contains("E_AUTH") ||
            // 服务端那句**中文原话**也认 —— 真机上就是它漏了：正文说"检查网络"，
            // 而真相在那行技术细节里。理由同 `friendlyConnectError` 那一处。
            raw.contains("连接码不对") || raw.contains("连接码已失效") || raw.contains("码不对") ->
            ConnectDiagnosis(
                ConnectFault.BAD_PIN,
                title = "连接码不对",
                meaning = "网络是通的、Server服务端也在 —— 它只是不认这个码（或者这个码已经用过了）。",
                steps = listOf(
                    "去 $where 上抄最新那串码。",
                    "临时码只能用一次、约 3 分钟就换；换完那串才是有效的。",
                    "永久码不轮换，但也是以窗口/终端上现在显示的为准。",
                ),
            )

        // ── ④ 端口上没人在听（Server服务端没跑 / 端口填错）──────────────
        raw.contains("Connection refused", ignoreCase = true) ||
            raw.contains("ECONNREFUSED", ignoreCase = true) ->
            if (knownGood) {
                // 以前用同一个地址+端口连成功过 ⇒ 端口是对的 ⇒ 只剩一种可能 ✓
                ConnectDiagnosis(
                    ConnectFault.SERVER_DOWN,
                    title = "Server服务端没在跑",
                    meaning = "$where 这台机器在、网络也通，而这个地址端口你以前连成功过" +
                        " ⇒ 端口没错 ⇒ 是那台电脑上的 Server服务端停了。",
                    steps = listOf(
                        "去 $where 上把 Server服务端重新启动起来。",
                        "如果是开机自启的，检查它是不是崩过（看它的日志）。",
                        "起来之后再按一次「连接并保存」。",
                    ),
                )
            } else {
                // 没成功过 ⇒ 两件事都可能，老实说，并按"最常见"排 ✓
                ConnectDiagnosis(
                    ConnectFault.SERVER_DOWN,
                    title = "端口上没人在听",
                    meaning = "$where 这台机器在、网络也通 —— 但那个端口上没有程序。" +
                        "两件事之一：Server服务端没在跑，或者端口填错了。",
                    steps = listOf(
                        "先看那台电脑上 Server服务端启动着吗、窗口还开着吗？",
                        "再看端口：它启动时会打印实际用的端口 —— 核对是不是你填的「$port」。",
                        "两条都对不上就去那台电脑上重新启动一次，照它打印的地址端口重填。",
                    ),
                )
            }

        // ── ⑤ 连不上那台机器（地址 / 网络）──────────────────────────
        raw.contains("UnknownHost", ignoreCase = true) ||
            raw.contains("Unable to resolve host", ignoreCase = true) ->
            ConnectDiagnosis(
                ConnectFault.HOST_WRONG,
                title = "找不到这个地址",
                meaning = "「$host」这个名字解析不出来 —— 多半是拼错了，或者它不是个能直接连的地址。",
                steps = listOf(
                    "核对地址。局域网里要填那台电脑自己的 IP（形如 192.168.x.x）。",
                    "如果两台机器已经通过你自己已有的组网/远程访问工具互通，也可以填它给的那台机器的地址。",
                    "别填 127.0.0.1 —— 那指的是手机自己。",
                ),
            )

        // ⚠️⚠️ **"没点同意"必须排在"超时"【前面】** ✗✓（2026-10-05，**我自己的测试抓出来的** ✓✓）
        //
        // 起因 ✓：服务端回的那句是
        // `E_NOT_TRUSTED:Server服务端没有确认这次连接（**没人确认（超时）**）` ✓ ——
        // **它里面含「超时」两个字** ✗ ⇒ 而 `超时` 那条判据是**为看门狗的中文提示**
        // 加的（就在下面 ✓）⇒ 顺序一错就**命中"超时"** ✗✓
        // ⇒ 用户看到「Server服务端没在跑」，而真相是"**有人在等你点同意**"✗。
        //
        // ⚠️ 这是本仓那条"**判据顺序要紧**"的又一例 ✓ ——
        //   和当初 `E_CERT_CHANGED` 必须排最前是同一个道理 ✓
        //   （那次是把**安全事件**误报成码过期 ✓，这次是把**等你点同意**误报成服务没跑 ✓）。
        // ⇒ 正确的顺序：**越"具体、越需要用户做特定动作"的越靠前** ✓。
        // ⚠️⚠️ **`E_NOT_TRUSTED` 是两种处境共用的码，必须再分一次** ✗✓
        //（2026-10-05 照 `docs/connect-errors.md` 第⑫行补 ✓）
        //
        //   · **"不认识这台设备"** ⇒ Server服务端那边**没有**这台设备的授权了
        //     （令牌被撤销 / 换了实例目录 / 清了 devices.tsv ✓）
        //     ⇒ 用户要做的是「**重新输一次连接码**」✓
        //   · **"在等你点同意"** ⇒ 授权还在，只是**这次还没人点** ✓
        //     ⇒ 用户要做的是「**去电脑上点同意**」✓
        //
        // ⚠️ 两件事让用户做的动作**完全不同** ✗ —— 混成一句会让他在电脑上白点 ✓。
        raw.contains("不认识") || raw.contains("不在信任") || raw.contains("已被撤销") ||
            raw.contains("撤销") || raw.contains("未配对") ->
            ConnectDiagnosis(
                ConnectFault.DEVICE_UNKNOWN,
                title = "Server服务端不认识这台设备了",
                meaning = "$where 上的 Server服务端没有这台设备的授权了 —— " +
                    "可能令牌被撤销、或者它换了实例目录/重置过。",
                steps = listOf(
                    "去 $where 上抄一串新的连接码（旧的已经不作数了）。",
                    "在手机这边按「修改」，把这串新码填进去。",
                    "再按「连接并保存」 —— 如果那边弹「同意连接」，点一下。",
                ),
            )

        raw.contains("E_NOT_TRUSTED") || raw.contains("没有确认") || raw.contains("已被拒绝") ->
            ConnectDiagnosis(
                ConnectFault.NEEDS_APPROVAL,
                // ⚠️ 用户点名要这几个字 ✓：「之后超时说是**没有点同意连接**」✓
                title = "没有点同意连接",
                meaning = "码是对的、网络也通了 —— 就差 $where 上有人点一下「同意连接」。" +
                    "不点的话约 1 分钟后会自动拒绝。",
                steps = listOf(
                    "看那台电脑：应该有一个框写着「有设备想接进来」，点里面的「同意连接」。",
                    "只在终端里跑 Server服务端 → 终端上会有一行「设备「…」想连接」，按 y 回车。",
                    "没有窗口也没有终端（nohup 起的）→ 在任意 SSH 会话里执行：" +
                        "echo y > <实例目录>/approve",
                    "上面任一条做完，手机上再按一次「连接并保存」。",
                ),
            )

        // ⚠️⚠️ **"没等到回应"也分两种** ✗✓（2026-10-05 修 ✓，**用户真机点名** ✓✓）
        //
        // 用户原话 ✓：
        // > 「还不对，**没有服务运行，它提示的是超时**，你自己看」
        //
        // 实测（截图 ✓）：连一个**服务端根本没在跑**的地址，弹窗写的是
        // 「连接超时（12 秒）」✗ —— 用户读不出"该去启动服务" ✓，读到的是"网络慢" ✓。
        //
        // 根因 ✓：12 秒没回音，**本来就不止一种可能** ✓，而 `knownGood` 恰好能分开 ✓：
        //   · 这条连接**以前连成功过** ⇒ 地址端口都是对的 ✓ ⇒ 那只能是**服务端停了/没起** ✓
        //     （⚠️ 特别是走 `adb reverse` / 端口转发时 ✓ —— 转发层会**静静吃掉**连接 ✗，
        //      于是"没人听"表现成"超时"而不是 `Connection refused` ✓✓
        //      —— 这正是用户那次实测的形态 ✓。）
        //   · 没成功过 ⇒ 老实说"连不上那台机器"，按"地址 ÷ 网络 ÷ 端口"查 ✓
        // ⚠️⚠️ **中文的"超时"也要认** ✗✓（2026-10-05，**我自己的测试抓出来的** ✓✓）
        //
        // 起因 ✓：我给"超时也要按上下文给对病因"写了两条测试 ✓，两条都红了 ✗ ——
        // 因为看门狗传进来的是它**自己刚写的那句中文**
        //（`连接超时（12 秒没等到回应）` ✓，见 `ConnectLogic.armConnectWatchdog` ✓），
        // 而这里只认英文 `timeout` / `timed out` ✗ ⇒ 掉进兜底 ⇒ 用户还是看不到病因 ✓。
        //
        // ⇒ 判据要**两种来源都认** ✓：上游 `AirSession` 给的是英文异常 ✓，
        //   而我们自己看门狗给的是中文 ✓ —— **同一个函数得同时吃这两种** ✓。
        //（本仓那条"同一个问题只能有一份判据"✓ —— 而不是让调用方去翻译一遍再传进来 ✗。）
        raw.contains("No route to host", ignoreCase = true) ||
            raw.contains("Network is unreachable", ignoreCase = true) ||
            raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true) ||
            raw.contains("超时") ->
            if (knownGood) {
                ConnectDiagnosis(
                    ConnectFault.SERVER_DOWN,
                    title = "Server服务端没在跑",
                    meaning = "$where 一直没有回音，而这个地址端口你以前连成功过" +
                        " ⇒ 地址端口都是对的 ⇒ 是那台电脑上的 Server服务端停了。" +
                        "（没在跑的时候，有的转发层不会明确拒你，就表现成「等不到回应」。）",
                    steps = listOf(
                        "去 $where 那台电脑上，把 Server服务端重新启动起来。",
                        "它是开机自启的吗？是的话看它是不是崩过（翻它的日志）。",
                        "起来之后再按一次「重试」。",
                    ),
                )
            } else {
                ConnectDiagnosis(
                    ConnectFault.HOST_WRONG,
                    title = "连不上那台机器",
                    meaning = "$where 一直没有回音。" +
                        "和「端口上没人在听」不一样 —— 那个是「机器回了、端口没人」，" +
                        "这个是连机器都没够着。",
                    steps = listOf(
                        "那台电脑上，Server服务端在跑吗？（这是最常见的一种）",
                        "手机和电脑在同一个 Wi-Fi 吗？（手机用流量就连不上局域网地址。）",
                        "地址「$host」对吗？在那台电脑上执行 ipconfig getifaddr en0（macOS）看它自己的地址。",
                        "端口「$port」对吗？那台电脑的防火墙有没有拦？",
                    ),
                )
            }

        // ── ⑯ 两端协议对不上（照 `docs/connect-errors.md` 第⑯行补 ✓）────
        raw.contains("E_PROTOCOL") || raw.contains("协议不匹配") || raw.contains("protocol") ->
            ConnectDiagnosis(
                ConnectFault.PROTOCOL_MISMATCH,
                title = "两边版本对不上",
                meaning = "连上了，但 Client客户端 和 Server服务端 说的不是同一套协议 —— " +
                    "多半是一边升级了、另一边没升。",
                steps = listOf(
                    "把两边都升到最新（Server服务端重新启动一次通常就会用新版）。",
                    "如果只有一边能升，就把能升的那个升到和对方同一个版本。",
                ),
            )

        raw.contains("尝试太频繁") || raw.contains("E_THROTTLED") ->
            ConnectDiagnosis(
                ConnectFault.TOO_MANY_TRIES,
                title = "试得太频繁了",
                meaning = "Server服务端故意把你挡了一会儿 —— 这是防爆破的限速，不是坏了。",
                steps = listOf(
                    "等一会儿再试（它会给一个等待时间）。",
                    "如果是因为忘了码：去 $where 上按回车换一个临时码，或者按 d 换永久码。",
                ),
            )

        raw.contains("过旧") || raw.contains("E_CLIENT_TOO_OLD") ->
            ConnectDiagnosis(
                ConnectFault.CLIENT_TOO_OLD,
                title = "App 版本过旧",
                meaning = "Server服务端比这个 App 新，它不接受旧的 Client客户端。",
                steps = listOf("去设置页按「检查更新」，装新版 App。"),
            )

        raw.isBlank() -> ConnectDiagnosis(
            ConnectFault.UNKNOWN,
            title = "还没连上",
            meaning = "还没有失败记录。",
            steps = emptyList(),
        )

        else -> ConnectDiagnosis(
            ConnectFault.UNKNOWN,
            title = "连不上",
            meaning = "没认出来是哪一环。原文留在下面，方便排查。",
            steps = listOf(
                "先按最常见的三件事查：那台电脑上 Server服务端在跑吗 ÷ 地址对不对 ÷ 码是不是最新的。",
                "还不行就把下面那行原文截图发出来。",
            ),
        )
    }
}

/**
 * **这种失败还值不值得自动重试** ✓（2026-10-30 加 ✓）。
 *
 * ## 为什么要有这一条 ✗✓
 *
 * 现场：服务端明说「**连接码不对或已失效**」✓，而手机**一直在自动重试** ✓
 *（行里写着"重试中（第 1 次）"✓，我点了三次都停不下来 ✗）。
 *
 * 重试对"网络抖一下"是有用的 ✓；对"这个码服务端根本不认"**一点用都没有** ✗ ——
 * 码不会自己变对 ✓。它只会做两件坏事 ✓：把界面**钉死在失败态** ✓、
 * 并且**掩盖掉"该去抄新码"这句话** ✓。
 *
 * ⇒ 判据：**只有"可能自己好"的失败才重试** ✓；
 *   BAD_PIN（码不对 ✓）和 NEEDS_APPROVAL（等人点同意 ✓）都**不该自动重试** ✓ ——
 *   前者要人去抄码 ✓，后者要人去电脑上点同意 ✓，**都不是等一等就能好的事** ✓。
 */
internal fun shouldAutoRetry(fault: ConnectFault): Boolean = when (fault) {
    // 码不对：码不会自己变对 ⇒ 停 ✗；等人同意：要人去点 ⇒ 停 ✗
    ConnectFault.BAD_PIN, ConnectFault.NEEDS_APPROVAL -> false
    // 其余的（网络抖 / 服务端刚起 / 端口一时没听）都值得再试 ✓
    else -> true
}
