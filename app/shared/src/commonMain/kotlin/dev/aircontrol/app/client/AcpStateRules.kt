package dev.aircontrol.app.client

import dev.aircontrol.app.protocol.AcpState

/**
 * daemon 对 `AcpSync` 的“这边没有会话”会回 `AcpState(agent="", label="")`。
 *
 * 这是 wire 层约定的空值，**不是**一个叫“空名字”的真实会话；界面必须把它
 * 归零成 null，否则 `canPrompt()` 会误判成“有会话”，跳过 agent 选择入口。
 * 抽成纯函数是为了让这条判据有单测（2026-10-23 真机踩到）。
 */
internal fun normalizeAcpState(state: AcpState): AcpState? =
    state.takeIf { it.agent.isNotBlank() }
