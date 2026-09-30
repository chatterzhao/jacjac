package dev.aircontrol.app.session

/**
 * **Server服务端那句 error 的 `code` → 给人看的一句话** ✓✓（2026-09-29 ③ ✓）。
 *
 * ## 为什么要有它（用户 2026-09-29 的原话）
 *
 * > 「我连接的时候Client客户端**直接就连上了**，正常应该是**连接转圈并提示请去Server服务端点弹窗的同意**，
 * >   或者是 Linux 等无桌面的**去终端输入 y 回车**。」
 *
 * 而现实是：Server服务端的 `E_NOT_TRUSTED`（"没人在那台电脑上确认" ✓）这台机器上**从来没被显示过** ✗
 * —— 全仓只在 `AirSession` 的一句注释里提到过这个码 ✗ ⇒ 用户看到的就是"连上了、然后什么都没有" ✗。
 *
 * ## 为什么抽成纯函数
 *
 * 和 `ScreenCaptureHint` / `PermApproval` 同一个理由 ✓：**文案判据内联在协程/界面里就测不到** ✗，
 * 只能靠上真机点 ✓ —— 而这条恰恰是"用户看不懂发生了什么"的那一类 ✓。
 */
fun connectErrorText(code: String, rawMessage: String): String = when (code) {
    // ⭐ 用户点名要的那句：说清"在等谁 + 去哪儿点/按" ✓（两种环境各给一条动作 ✓）
    "E_NOT_TRUSTED" ->
        "正在等那台电脑确认 —— 有桌面就点它弹窗里的「同意」；" +
            "无桌面（Linux 等）就在那台机的终端里按 y 回车 ✓"
    "E_THROTTLED" -> "试得太频繁了，等一会儿再连 ✓"
    "E_AUTH" -> rawMessage.ifBlank { "连接码不对或已失效 ✓" }
    else -> rawMessage.ifBlank { "连接失败（$code）" }
}
