package dev.aircontrol.app.discovery

/**
 * iOS 侧：**暂未接自动发现**。
 *
 * 不是"忘了"，是这一端需要 Bonjour / `NWBrowser`（或手工 BSD socket），
 * 与 Android 的 UDP 广播不是同一套实现；本轮先把 Android 这条走通，
 * iOS 仍用扫码 / 手动填地址（不强推一个按了没反应的"搜索"按钮）。
 *
 * 下一步：在 `iosApp` 里加一个 `NWBrowser` 的 Swift 桥，扫 `_aircontrol._udp` 服务，
 * 再把结果回灌到 [DiscoveryProtocol]（服务端届时也要补一个 Bonjour 注册）。
 */
actual class DiscoveryScanner actual constructor() {
    actual fun start(onFound: (DiscoveredServer) -> Unit) = Unit
    actual fun stop() = Unit
}

actual val discoverySupported: Boolean = false
