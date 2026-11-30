package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `handleDeepLink`（56 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.handleDeepLink()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import dev.aircontrol.app.pairing.parseConnectUri
import dev.aircontrol.app.deeplink.DeepLinkAction
import dev.aircontrol.app.deeplink.parseDeepLink


internal fun ConsoleCtx.handleDeepLink(uri: String) {
    if (!alive) return // 页面已销毁：别再往一个死掉的 pager 里塞更新
    when (val action = parseDeepLink(uri)) {
        is DeepLinkAction.Connect -> {
            // ⚠️ **深链必须让人先看一眼再连。**
            //
            // 这个 URI 来自导出的 BROWSABLE 过滤器：任何 app、以及网页上点一下
            // 链接都能触发它。以前是**静默连接**——连到哪台机器、带上什么连接码，
            // 用户全程看不到，而Client客户端会把这台设备的稳定标识发过去、
            // 并接受Server服务端推来的终端与画面。连接目标是安全决定，得由人来做。
            val info = parseConnectUri(uri)
            if (info == null) {
                status = "这条链接里的地址不合法，没有连接。"
                return
            }
            // 新链接先翻篇：上一条畸形链的错误不能盖住这次有效连接。
            status = ""
            // **连过的机器不再拦一次。**
            //
            // 这层确认的作用是"让人看见要连到哪台机器"，而"连接历史"里那条
            // 正是**他自己**连成过、并且特意留着的目标 —— 同一台机器再问一遍，
            // 只会让每次扫码/点链接都多一步，久了就变成无脑点「连接」，
            // 那才真的把这道关废掉。
            //
            // **信任清单就用连接历史，不另造一套**：想"忘记"就去历史里删掉那条
            // （删除即撤销）。换了机器、或者换了端口，照样会问。
            val knownTarget = connHistory.any { it.host == info.host && it.port == info.port }
            if (knownTarget) {
                status = "已连过 ${info.host}:${info.port}，直接连接…"
                pairingText = uri
                pair()
                settingsOpen = false
                drawerOpen = false
                return
            }
            askConfirm(
                title = "连接「${info.host}:${info.port}」？",
                body = "这个链接要你把 Client客户端连到上面那台机器。" +
                    "如果不是你自己扫的码或点的链接，就选「取消」——" +
                    "连上之后Server服务端能看到你的操作、也能往这台手机推内容。" +
                    "（连过的机器以后不再问；要撤销就去「连接历史」里删掉那条。）",
                confirmLabel = "连接",
            ) {
                pairingText = uri
                pair()
                settingsOpen = false
                drawerOpen = false
            }
        }
        DeepLinkAction.Open -> {
            // 只是"把应用打开"。审批卡是主页内联的，有就看得见——
            // 所以这里只需要把浮层收掉，别挡住它。
            settingsOpen = false
            drawerOpen = false
        }
        DeepLinkAction.Unknown -> status = "认不出的链接：$uri"
    }
}
