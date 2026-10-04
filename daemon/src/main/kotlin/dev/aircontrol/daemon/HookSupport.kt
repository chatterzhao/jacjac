package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.protocol.airMessageJson
import io.ktor.websocket.close
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive


internal fun DaemonServer.describeHookRequest(body: String): Pair<String, String> {
    val obj = runCatching { airMessageJson.parseToJsonElement(body).jsonObject }.getOrNull()
        ?: return "unknown" to body
    val tool = obj["tool_name"]?.jsonPrimitive?.contentOrNull ?: "unknown"
    val input = obj["tool_input"]
    val detail = when (input) {
        null -> ""
        is JsonObject -> input["command"]?.jsonPrimitive?.contentOrNull
            ?: airMessageJson.encodeToString(JsonElement.serializer(), input)
        else -> input.toString()
    }
    return tool to detail
}


internal fun DaemonServer.installAgentShutdownHook() {
    if (agentHookInstalled) return
    agentHookInstalled = true
    runCatching {
        Runtime.getRuntime().addShutdownHook(
            Thread({
                runCatching { acp?.close() }
                runCatching { codex?.close() }
            }, "aircontrol-agent-shutdown"),
        )
    }
}
