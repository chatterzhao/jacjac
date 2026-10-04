package dev.aircontrol.app.terminal

/**
 * **连接身份** —— 用它判断"还是不是同一次连接" ✓✓。
 *
 * ## 为什么要单独拎出来 ✗✓（2026-10-05 加 ✓）
 *
 * 原来是 `AirTerminalRenderView` 里一个私有方法 ✗ —— 而它【不依赖任何状态】✗：
 * 给它 endpoint ／ pin ／ token，它就给一个字符串 ✓。
 * ★ 拎出来之后【两件事同时成立 ✗】**：
 *   · `TerminalConnection` 【少一行 ✗；
 *   · 它【可以在 `commonTest` 里【被测 ✗ —— ★ 而【那【正是【"搬"之前【该先有的判据 ✓。
 *
 * ## 为什么【不能只比 `host:port`】✗✓
 *
 * `/term` 的凭据会**在会话中途变** ✓ —— t1 建 `/ws` 时 Server服务端点头 →
 * 发来 `paired{token}` → Kuikly 把 `token` 这个 prop 设下来 ✓。
 * 只比地址的话，这次变化会被当成"同一次连接"✗ ⇒ 该重连的时候不重连 ✓。
 *
 * @param endpoint 形如 `host:port` ✓
 * @param pin 连接码（**临时 4 位 ／ 永久 6 位** ✓）
 * @param token 配对后由 Server服务端下发的令牌（可能为空 ✓）
 */
// ★ 它【必须是 public ✗】：调用方 `TerminalConnection` 在 `app/androidApp` 模块里，
//   而 `internal` 【跨模块不可见】✗ —— 这一程里同一个坑【已经是第 4 次】✗。
fun connectionKey(endpoint: String, pin: String, token: String): String =
    "$endpoint|pin=$pin|token=$token"
