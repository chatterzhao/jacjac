package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `pair`（41 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.pair()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.views.Input
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.pairing.parseConnectUri
import dev.aircontrol.app.client.Device


internal fun ConsoleCtx.pair() {
    val info = parseConnectUri(pairingText)
    println("[connect] pair() raw=[$pairingText] 解析=${info != null}")
    if (info == null) {
        // 贴在输入框下面（一直留着 ✓），不走 status（那是几秒就没的浮层 ✗）
        // ⚠️ 界面上这些字**不解析 Markdown** ✗ —— 别在给用户看的句子里写 `**强调**` ✓
        //（2026-09-29 我自己踩过：第一版写了 `**整条**`，真机上把两个星号原样显示出来了 ✗）
        pairingError = "这串认不出来。要么粘Server服务端打印的整条 aircontrol://connect?…，" +
            "要么用上面的「扫码连接」或「IP 连接」。"
        return
    }
    pairingError = ""
    // 回填到输入框，让人看得见「连的是哪儿」
    host = info.host
    portText = info.port.toString()
    pinText = info.pin
    // ⚠️⚠️ **用户刚给了一个连接码 ⇒ 把旧令牌丢掉** ✗✓（2026-10-30 修 ✓，B3 ✓）
    //
    // 现场（服务端日志 ✓）：删掉连接记录、拿新码重连，日志还是
    //   `认证失败（码不对）… 带令牌=true` ✓ ——
    // 因为 `AirSession.connect()` 会先按 `host:port` 从磁盘**捞出旧令牌** ✓，
    // 令牌一旦存在就**优先走令牌认证** ✗ ⇒ 新码根本没被用上 ✓。
    // 而界面把它归成"连接码不对"✗ ⇒ 用户按提示反复抄新码，**永远连不上** ✗✓。
    // ⇒ 语义很简单：**人刚给了码，就用码** ✓（令牌是"不用输码"的便利 ✓，不是优先权 ✓）。
    runCatching { dev.aircontrol.app.store.saveDeviceToken("${info.host}:${info.port}", "") }
    AirClient.addDevice(
        Device(id = info.deviceId, name = info.host, host = info.host, port = info.port, pin = info.pin, fp = info.fp),
    )
    settingsOpen = false
    // ⚠️⚠️ **回填完就直接走 `connect()`，别在这里自己再写一遍** ✗✓（2026-09-27 修 ✓）。
    //
    // 原来这里是一段**和 `connect()` 几乎逐行相同**的复制品 ✓：
    // `AirClient.addDevice` ＋ `pendingSave` ＋ `CONNECTING` ＋ 一个超时看门狗 ✓ ——
    // 看起来一样，**但少了 `connect()` 里那句 `autoReconnect = true`** ✓，
    // 而且**它没把上一次的失败状态清掉** ✗。
    //
    // 后果实测过（模拟器 ✓）：**同一个目标【第二次】收到深链时不会重连** ✗ ——
    // 界面停在「连接失败」，而Server服务端日志里**一个新连接都没有** ✓
    //（判据：`grep '<- ListAiProfiles' daemon.log` 没有新增 ✓）。
    // 用户得自己想到去点那个「重试」按钮 ✓ ⇒ 扫码之后还得多点一下 ✓。
    //
    // 而「重试」按钮走的是 `retryConnect()` ⇒ **先把 `connectPhase` 置回 `IDLE`** ✓
    // ⇒ 再 `connect()` ✓ —— 它能成，靠的正是**这里缺的那一步** ✓。
    //
    // ⇒ 现在两条路合成一条：回填 → `connect()` ✓。
    //   复制品最容易出的就是这种「看着一样、少一句」的错 ✗✓，而它**不在编译期露** ✗。
    connect()
    // 故意不清空输入框：Kuikly 的 Input 不会同步外部改值（ref {} 只在创建时执行一次），
    // 清了状态反而会让「框里有串、状态是空」对不上。留着也正好让人看见刚才连的是哪儿。
    // 重复点「配对」是幂等的（addDevice 对同一 host:port 直接切焦点）。
}
