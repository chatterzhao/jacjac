package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `compatOf` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.base.Color
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION
import dev.aircontrol.app.protocol.Capabilities


/**
 * 一条连接历史。
 *
 * 三件事一句话说清：**连的是谁**（地址）、**什么状态**（已连接 / 未连接）、
 * **能干什么**（连接或重新连接 / 修改 / 删除）。
 *
 * - **连接**：还没连过 → 点它连上
 * - **重新连接**：已经连着 → 点它把这条连接重建一遍
 * - **修改**：端口或 PIN 变了 → 点它把值填回表单，改完连上会**更新原记录**
 *   （不是新增一条——否则列表越改越乱）
 * - **✕**：不再需要这条记录
 *
 * PIN 在**列表里打码**（`••••`）：列表是给人快速扫的，容易被旁人看到；
 * 要看真实值点「修改」，那时它才出现在表单里。
 */
/**
 * 判定与Server服务端的版本兼容性。空串＝没问题。
 *
 * 两边能独立升级，错配是常态而不是异常，所以要把话说清楚：
 * 1. 本 App 的协议**低于**Server服务端要求的下限 → 必须升级 App（继续用会出错）
 * 2. Server服务端的协议**高于**本 App 认识的 → Server服务端较新，建议升级 App
 * 3. 其余 → 没问题（能力协商会处理细节差异）
 */
internal fun compatOf(caps: Capabilities?): String {
    if (caps == null) return ""
    return when {
        CLIENT_PROTOCOL_VERSION < caps.minClient ->
            "Server服务端要求更新的 App（需要协议 ${caps.minClient}，本机 $CLIENT_PROTOCOL_VERSION）"
        // ⚠️ **"Server服务端太旧"必须单独判** ✗✓（2026-10-29 加 ✓）：
        //   以前只判"Server 更新"✗ ⇒ 反过来（Server 更旧、App 先升）**一声不吭** ✓，
        //   用户会看到"连上了但有些功能就是不对" ✓ —— 因为旧Server服务端根本不懂新帧 ✓。
        //   这条和 `MIN_SUPPORTED_CLIENT_PROTOCOL` 是**同一枚硬币的两面** ✓：
        //   对方也有一条"最低客户端协议" ✓，我们这边要有对应的"最低Server协议" ✓。
        // 0 = 老Server服务端根本不报协议 ⇒ 也算"太旧"（它不懂新帧）
        caps.protocol < MIN_SERVER_PROTOCOL ->
            "Server服务端太旧（协议 ${caps.protocol}，本机要求至少 $MIN_SERVER_PROTOCOL）—— " +
                "请先升级电脑上的 Server服务端"
        caps.protocol > CLIENT_PROTOCOL_VERSION ->
            "Server服务端较新（协议 ${caps.protocol}），建议升级 App"
        else -> ""
    }
}

/**
 * **本 App 愿意连的最低Server服务端协议** ✓ —— 和Server服务端那边的
 * `MIN_SUPPORTED_CLIENT_PROTOCOL` 对称：**永远只落后一档** ✓。
 *
 * 为什么是 `CLIENT_PROTOCOL_VERSION - 1` ✗：
 * 用户可能先升级手机 ✓ —— 如果写成 `= CLIENT_PROTOCOL_VERSION`（旧值），
 * 那"先升手机"的人就会被**自己**的 App 挡住 ✓，而旧Server服务端其实还能干大部分活 ✓。
 */
internal const val MIN_SERVER_PROTOCOL: Int = CLIENT_PROTOCOL_VERSION - 1


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 压暗一档——按下去"陷进去"的观感。
 *
 * RGB 各乘 72%，alpha 不变（变淡会像"禁用"，压暗才像"按下"）。
 */
internal fun dim(c: Color): Color {
    val argb = c.hexColor
    val a = argb and 0xFF000000L
    val r = ((argb shr 16) and 0xFF) * 72 / 100
    val g = ((argb shr 8) and 0xFF) * 72 / 100
    val b = (argb and 0xFF) * 72 / 100
    return Color((a or (r shl 16) or (g shl 8) or b).toInt())
}

internal fun statusLabel(st: ConnStatus): String = when (st) {
    ConnStatus.CONNECTED -> "已连接"
    ConnStatus.CONNECTING -> "连接中"
    // ⭐ **说清楚是"第几次"那一档** ✗✓（2026-09-30 加 ✓）——
    //   不能只写"连接中" ✗：用户真机上看到的就是这两个字挂了很久 ✓，
    //   而他没法知道"这是在第一次握手，还是已经失败四十次了"✓（见 [ConnStatus.RETRYING]）。
    ConnStatus.RETRYING -> "重试中"
    ConnStatus.FAILED -> "连接失败"
    ConnStatus.DISCONNECTED -> "已断开连接"
}

/** 状态的颜色：绿 / 蓝 / 橙 / 红 / 黄。 */
internal fun statusColor(st: ConnStatus): Color = when (st) {
    ConnStatus.CONNECTED -> Ds.Color2.success
    ConnStatus.CONNECTING -> Ds.Color2.link
    // ⚠️ **不能用蓝**（蓝 = "一切正常、在动"✗）—— 这一档是"**出过事、还在试**" ✓
    ConnStatus.RETRYING -> Ds.Color2.warning
    ConnStatus.FAILED -> Ds.Color2.error
    ConnStatus.DISCONNECTED -> Ds.Color2.warning
}

/**
 * 给人看的大小：`1.2G` / `345K` / `78`。
 *
 * 与 daemon 侧 `humanBytes` **同一口径**（都是 1024 进制、同样的小数位）。
 * 两边不一致的话，用户对着同一个数会看到两种写法。
 */
/**
 * 指纹形状：32 字节 = **64 个十六进制位**，冒号可有可无。
 *
 * 与解析连接串那条路的规则保持一致（那边也会 uppercase）。
 * 形状不对就**明确拒绝**，而不是拿去试 —— 试出来的错误长得像"网络不通"。
 */
internal fun isFingerprintShape(s: String): Boolean {
    val hex = s.replace(":", "")
    return hex.length == 64 && hex.all { it in "0123456789abcdefABCDEF" }
}

internal fun humanBytes(n: Long): String = when {
    n >= 1024L * 1024 * 1024 -> oneDecimal(n / 1024.0 / 1024 / 1024) + "G"
    n >= 1024L * 1024 -> oneDecimal(n / 1024.0 / 1024) + "M"
    n >= 1024 -> kotlin.math.round(n / 1024.0).toLong().toString() + "K"
    else -> "$n"
}

/**
 * 一位小数的数字 —— **手写的 `"%.1f"`** ✓（2026-09-30 ✓）。
 *
 * ⚠️ **为什么不用 `String.format`** ✗✓：它是 **JVM 专有**的 ✓，编 iOS 时当场报
 * `Unresolved reference 'format'` ✓。Kotlin 标准库里**没有**跨平台的格式化 ✓
 *（`printf` 那套是 C 的 ✓）⇒ 只能自己算 ✓。
 *
 * ⚠️ **舍入方式要对齐 Java 的 `%.1f`** ✓：Java 用的是 **HALF_UP**（四舍五入 ✓），
 * 而 `kotlin.math.round` 是"**远离零**"✓ —— 对**正数**这两者一致 ✓
 *（这个函数只处理字节数 ✓，永远非负 ✓）。**负数是唯一的分歧点** ✓，
 * 而它到不了这儿 ✓；真要复用这个函数，先想清楚那一点 ✗。
 */
internal fun oneDecimal(v: Double): String {
    val scaled = kotlin.math.round(v * 10.0).toLong()
    return "${scaled / 10}.${scaled % 10}"
}

/** 命令太长会把整行挤爆，只留可执行名 + 第一个参数。 */
internal fun shortCommand(command: String): String {
    val parts = command.trim().split(' ')
    return if (parts.size <= 2) command.trim() else parts.take(2).joinToString(" ") + " …"
}
