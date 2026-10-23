package dev.aircontrol.app.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 局域网发现：Server服务端每隔约 2 秒广播一条小 JSON，Client客户端在
 * [DISCOVERY_PORT] 上收。
 *
 * ## 为什么不带连接码
 *
 * 广播包**故意只包含**「我是谁 / 明文端口 / 加密端口 / 证书指纹 / 版本」——
 * **没有 PIN**。所以"发现"不等于"能连"：
 * 用户点一下只是把地址/端口/指纹填好，仍要输入电脑上显示的连接码，
 * 第一次还要在电脑上点「同意」。这样发现本身不会成为一条攻击面。
 *
 * ## 为什么 host 不在包里
 *
 * 接收端用 **UDP 包的源地址**当 host。多网卡（有线 + Wi-Fi + Tailscale）时，
 * 这样拿到的才是"从手机这个网络看过去"的那个地址 —— 让服务端去猜自己的 IP
 * 一定会猜错其中一张网卡。
 *
 * ## 包格式
 *
 * ```json
 * {"kind":"aircontrol","v":1,"name":"zhaoyu 的 Mac","ws":8080,
 *  "wss":8443,"fp":"AB:CD:…","ver":"0.2.7"}
 * ```
 */
const val DISCOVERY_PORT: Int = 47823

/** 一条发现结果。`host` 来自 UDP 源地址，不是包里写的。 */
data class DiscoveredServer(
    val name: String,
    val host: String,
    val port: Int,
    val wssPort: Int? = null,
    val fingerprint: String = "",
    val version: String = "",
) {
    /** 同一台机器的标识：同 host + 同明文端口。 */
    val key: String get() = "$host:$port"
}

object DiscoveryProtocol {
    private val json = Json { ignoreUnknownKeys = true }

    /** 解析失败一律 null —— 局域网里什么都可能有，绝不让一个坏包把扫描线程弄崩。 */
    fun parse(text: String, sourceHost: String): DiscoveredServer? {
        val obj: JsonObject = runCatching {
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null
        if (obj["kind"]?.jsonPrimitive?.contentOrNull != "aircontrol") return null
        if (obj["v"]?.jsonPrimitive?.intOrNull != 1) return null
        val ws = obj["ws"]?.jsonPrimitive?.intOrNull ?: return null
        if (ws !in 1..65535) return null
        val wss = obj["wss"]?.jsonPrimitive?.intOrNull?.takeIf { it in 1..65535 }
        val host = sourceHost.trim().removePrefix("[").removeSuffix("]")
        if (host.isBlank()) return null
        return DiscoveredServer(
            name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: host,
            host = host,
            port = ws,
            wssPort = wss,
            fingerprint = obj["fp"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            version = obj["ver"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }
}

/**
 * 平台扫描器。Android：UDP 广播监听；iOS：暂未接（返回 unsupported）。
 *
 * 回调在**后台线程**触发；页面必须用 `postToKuikly { }` 再改 UI 状态
 * （见 docs/kuikly-thread-discipline.md）。
 */
expect class DiscoveryScanner() {
    fun start(onFound: (DiscoveredServer) -> Unit)
    fun stop()
}

/** 这个平台有没有实现扫描。false 时界面不该给"搜索"按钮（按了也没用比没有更糟）。 */
expect val discoverySupported: Boolean
