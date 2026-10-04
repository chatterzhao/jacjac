package dev.aircontrol.daemon.desktop

/**
 * 「**连接设备**」那页要显示什么、怎么排、展开还是折叠 ✓（2026-10-03 加 ✓）。
 *
 * ## 为什么把"排序 + 展开规则"单独拎出来 ✗✓
 *
 * 用户 2026-10-03 的口径 ✓（原话意思 ✓）：
 * ```
 *   ① 页签「终端会话」改名「连接设备」✓
 *   ② 进去是【设备列表】✓（不是 tmux 会话列表 ✗）
 *   ③ 每个设备【下面】管理它的终端列表 ✓
 *   ④ ★ 只有【一个】设备时 ⇒ 【默认展开】它的终端列表 ✓
 *   ⑤ 【多个】设备时 ⇒ 全部【折叠】✓
 * ```
 * ⚠️ ④⑤ 这两条**不是画界面的活** ✗✓ —— 它们是**规则** ✓：
 * 拿同一份数据，什么时候该展开、按什么顺序排 ✓。
 * ⇒ 拎成纯函数 ⇒ **能用单测钉住** ✓（而画在 Swing 里就只能靠眼睛看 ✓，
 *   而"看"是会发现不了的 ✗ —— 本仓那条「UI 判据是截图」说的是**形状** ✓，
 *   **规则对错还得靠测试** ✓）。
 *
 * ## ✅ 那条【做到了】✓（2026-10-03 ✓ —— 原文是"现在还做不到，如实写在这儿"✗）
 *
 * 「每个设备【下面】管理它的终端列表」✓ ——
 * 归属由 [SessionOwners] 记 ✓，[DevicePanel] 按设备过滤 ✓。
 *
 * ③ 要的"**每台设备下面的终端**" ✗ —— **现在填不出来** ✗✓，原因是数据不齐 ✓：
 * ```
 *   sessionDevices   只有 deviceId ✓，没有"这条连接用的是哪个 tmux 会话"✗
 *   tmux.ensureSession()  每个连接都会建一个 ✓，但【建完没记下是哪个】✗
 *   ⇒ 设计文档也如实写了这条（docs/controlled-indicator.md §3.2 ✓）：
 *     「今天 tmux 会话【不是严格按设备分的】✗ —— 同一个会话可能被两台设备同时 attach ✓」
 * ```
 * ⇒ 所以这一版：**设备列表是真的** ✓（`devices.tsv` 端到端验过 ✓），
 *   展开区里**先放现有的终端会话列表** ✓（那个面板本来就有 ✓，设计文档也建议"并进展开区"✓），
 *   **并且明说它不是严格按设备分的** ✗✓ —— 不假装 ✗。
 */
object DeviceList {

    /** 一台设备在界面上长什么样 ✓。 */
    data class Row(
        /** 设备 id ✓（现在只有这个 ✓，没有名字 ✗ —— 见 [ConnectedDevices] 的 KDoc ✓）。 */
        val deviceId: String,
        /** 凭据种类 ✓（`TOKEN` / `PERMANENT` / `ONE_TIME` ✓）。 */
        val cred: String,
        /** 连上（或断开）的时刻 ✓。 */
        val atEpochSec: Long,
        /** 现在连着吗 ✓。 */
        val connected: Boolean,
        /**
         * 这一行**默认展开**吗 ✓。
         *
         * ⚠️ **规则只有一条** ✗✓（用户 ④⑤ ✓）：
         * ```
         *   全场【只有一台】设备 ⇒ 展开它 ✓（就一台，还让用户点一下纯属添乱 ✓）
         *   【两台及以上】      ⇒ 全折叠 ✓（否则一屏全是终端，管理不过来 ✓ —— 用户原话"多个设备也管理得住"✓）
         * ```
         * ⚠️ **只对"现在连着"的设备算** ✗✓ —— 已断开那些**永远折叠** ✓：
         * 它们的历史终端已经没有意义了 ✓，展开只是噪音 ✓。
         */
        val expanded: Boolean,
    )

    /**
     * 把「现在连着的」＋「来过又走了的」拼成**界面要的那张表** ✓。
     *
     * 顺序（用户 ② ✓）：**已连接的排在上面** ✓、**已断开的排在下面** ✓。
     * ```
     *   连着的那批：按【连上时刻】从早到晚 ✓（先连的在上面 —— 稳定、不跳 ✓）
     *   断过的那批：按【断开时刻】从晚到早 ✓（最近断的最相关 ✓）
     * ```
     *
     * @param live     `devices.tsv` 读出来的 ✓
     * @param history  `connections.tsv` 读出来的 ✓（**已经新的在前** ✓，见 [ConnectedDevices.readHistory] ✓）
     * @param historyLimit 历史最多显示几条 ✓（列表是给人看的 ✓，不是账本 ✓）
     */
    fun build(
        live: List<ConnectedDevices.Entry>,
        history: List<ConnectedDevices.Entry>,
        historyLimit: Int = 20,
    ): List<Row> {
        // ⚠️ 同一台设备可能**既在 live 又在 history** ✗✓（刚断开又连上 ✓）
        // ⇒ 历史里那些 id **已经在 live 里出现的，就不重复列** ✓（否则同一台设备显示两遍 ✓）。
        val liveIds = live.map { it.deviceId }.toSet()
        val connected = live
            .sortedBy { it.atEpochSec }                       // 先连的在上 ✓（稳定 ✓）
            .map { Row(it.deviceId, it.cred, it.atEpochSec, connected = true, expanded = false) }
        val gone = history
            .filter { it.deviceId !in liveIds }
            .take(historyLimit)
            .map { Row(it.deviceId, it.cred, it.atEpochSec, connected = false, expanded = false) }

        // ★ 用户 ④⑤ 那条规则：全场只有【一台连着的】⇒ 展开它 ✓
        val onlyOne = connected.size == 1
        val rows = connected.map { if (onlyOne) it.copy(expanded = true) else it } + gone

        // ⚠️ 历史里同一台设备可能来过多次 ✗✓ ⇒ 只留**最近一次** ✓（不然列表会重复 ✓）。
        return rows.distinctBy { it.deviceId }
    }

    /** 标题上的计数 ✓（`已连接 1 · 历史 3` ✓）—— 纯函数 ✓，好钉 ✓。 */
    fun summary(rows: List<Row>): String {
        val live = rows.count { it.connected }
        val gone = rows.size - live
        return "已连接 $live · 历史 $gone"
    }

    /** 这一刻界面该怎么描述这台设备 ✓（`已连 12 分钟` / `断开于 10:32` ✓）。 */
    fun describe(row: Row, nowEpochSec: Long): String {
        if (row.connected) {
            val secs = (nowEpochSec - row.atEpochSec).coerceAtLeast(0)
            val mins = secs / 60
            return when {
                mins < 1 -> "刚连上"
                mins < 60 -> "已连 $mins 分钟"
                else -> "已连 ${mins / 60} 小时 ${mins % 60} 分"
            }
        }
        // 已断开的：给一个**绝对时刻** ✓（"断开于 10:32" ✓）—— 相对时间对历史没意义 ✗
        val t = java.time.Instant.ofEpochSecond(row.atEpochSec)
            .atZone(java.time.ZoneId.systemDefault())
        return "断开于 %02d:%02d".format(t.hour, t.minute)
    }

    /** 凭据种类说成人话 ✓（`PERMANENT` ⇒ 「永久码」✓）。不认识的原样显示 ✓（别编 ✗）。 */
    fun credLabel(cred: String): String = when (cred.uppercase()) {
        "PERMANENT" -> "永久码"
        "ONE_TIME" -> "临时码"
        "TOKEN" -> "令牌"
        else -> cred
    }
}
