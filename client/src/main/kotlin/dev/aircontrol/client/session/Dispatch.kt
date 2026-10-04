package dev.aircontrol.client.session

// ⚠️ **从 `AirSession.kt` 的 `AirSession` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`AirSession.xxx()` 照样调 ✓）。

import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Screenshot
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close


    internal suspend fun AirSession.dispatch(text: String) {
    // ⚠️ **原始帧转储**（2026-09-30 ✓，诊断用 ✓）——
    //   为的是回答一个具体问题 ✓：Server服务端说"已发出" ✓，而应用**没收到** ✗
    //   ⇒ 到底是「没发到线上」✗ 还是「Client客户端丢了解码」✗ ✓。
    //   打**原始文本**（不是解析后的类型 ✓）⇒ 两种情况一眼可分 ✓。
    //   ⚠️ 只在 client（命令行探针 ✓）里加 ✓ —— 应用那边另有一句更克制的 ✓。
    println("[probe] ← " + text.take(300))
    when (val msg = decodeMessageOrNull(text)) {
        // 宽容错：未知 type / 坏帧直接忽略
        null -> Unit
        is ProtocolError ->
            if (_state.value is SessionState.Authenticating && msg.code == "E_AUTH") {
                // 认证失败是永久错误：终止会话，不重连
                terminated.set(true)
                authOutcome.completeExceptionally(AirSessionException("auth failed: ${msg.message}"))
                _state.value = SessionState.Closed("auth failed: ${msg.message}")
                runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "auth failed")) }
            } else {
                pendingScreenshot?.complete(null)
                _messages.tryEmit(msg)
            }
        is Screenshot -> {
            pendingScreenshot?.complete(msg.dataBase64)
            _messages.tryEmit(msg)
        }
        is Capabilities -> {
            _capabilities.value = msg
            _messages.tryEmit(msg)
        }
        is ApprovalRequest -> _messages.tryEmit(msg)
        else -> {
            // daemon 对正确 pin 静默：Auth 阶段出现任何非 Error 帧即视为握手通过
            if (_state.value is SessionState.Authenticating) authOutcome.complete(Unit)
            _messages.tryEmit(msg)
        }
    }
}
