package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `openSession`（8 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.openSession()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import dev.aircontrol.app.client.AirClient


internal fun ConsoleCtx.openSession(name: String, running: Boolean) {
    if (activeStatus() != ConnStatus.CONNECTED) {
        blockedSession = name
        return
    }
    if (running) switchSession(name) else reopenSession(name)
    drawerOpen = false
}

internal fun ConsoleCtx.openAgent(command: String) {
    val name = command.substringAfterLast('/').substringBefore(' ')
    status = "正在打开 ${name}…"
    openingAgent = name
    AirClient.openAgent(command)
    // ⚠️ **顺手把「转录」视图打开。**
    //
    // 为什么必须：结构化会话的**全部信息都在转录视图里** —— 包括
    // 「这一步需要先登录」（`authMethods`，`ConsolePage.kt:3828` 那里渲染的）。
    // 而「打开」原来**不切视图** ✗ → 用户停在终端上，看到的就是"点了没反应" ✓。
    //
    // 实测（2026-09-22）：点「Qwen Code」（那台机器上它没登录）→ Server服务端日志写得很清楚
    // （`需要登录=[…]` ✓），界面上**一个字都没有** ✗ —— 因为那句话在**另一个视图**里 ✓。
    //
    // 和「现在截屏」同一个做法：**动作做完，把结果所在的地方推到眼前** ✓。
    showTranscript = true
}

internal fun ConsoleCtx.newSession() = AirClient.newSession()

internal fun ConsoleCtx.reopenSession(name: String) = AirClient.reopenSession(name)

internal fun ConsoleCtx.forgetSession(name: String) = AirClient.forgetSession(name)

internal fun ConsoleCtx.switchSession(name: String) = AirClient.switchSession(name)
