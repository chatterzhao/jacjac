package dev.aircontrol.app.page

import com.tencent.kuikly.core.timer.setTimeout

import dev.aircontrol.app.discovery.DiscoveredServer
import dev.aircontrol.app.discovery.DiscoveryScanner
import dev.aircontrol.app.discovery.discoverySupported
import dev.aircontrol.app.util.postToKuikly

/**
 * 打开「附近的电脑」扫描。用户手动点，不自动常驻 —— 省电，也避免一进设置就弹权限/流量。
 *
 * 扫描 8 秒后自己停；期间收到的包按 host+ws 端口去重。
 */
internal fun ConsoleCtx.startDiscovery() {
    if (!discoverySupported) {
        status = "这个平台暂不支持自动发现，请用扫码或手动输入地址。"
        return
    }
    if (discoveryRunning) return
    discovered.clear()
    discoveryNote = ""
    discoveryRunning = true
    discoveryScanner?.stop()
    discoveryScanner = DiscoveryScanner().also { scanner ->
        scanner.start { server ->
            // 回调在后台线程：必须回 Kuikly 线程再改 observable
            postToKuikly { addDiscovered(server) }
        }
    }
    setTimeout(pagerId, 8_000) {
        if (!discoveryRunning) return@setTimeout
        stopDiscovery()
        if (discovered.isEmpty()) {
            discoveryNote = "没搜到。模拟器/NAT、不同网段或访客 Wi-Fi 都可能收不到广播；" +
                "如果电脑和手机确认在同一个 Wi-Fi，改用「IP 连接」或扫码。"
        }
    }
}

internal fun ConsoleCtx.restartDiscovery() {
    stopDiscovery()
    startDiscovery()
}

internal fun ConsoleCtx.stopDiscovery() {
    discoveryScanner?.stop()
    discoveryScanner = null
    discoveryRunning = false
}

/** 收到一条广播：同 host+端口只留一条（改名的更新成新名字）。 */
internal fun ConsoleCtx.addDiscovered(server: DiscoveredServer) {
    if (!discoveryRunning) return
    val i = discovered.indexOfFirst { it.key == server.key }
    if (i >= 0) {
        if (discovered[i] != server) discovered[i] = server
    } else {
        discovered.add(server)
    }
}

/**
 * 点「用这台」：只把地址/端口/指纹填好，**连接码仍然要人输**。
 *
 * 为什么不用广播里的信息直接连：广播不带 PIN；而且第一次连接必须在电脑上点同意。
 * 让用户看着电脑上那串码输入，是"发现"与"授权"之间必须保留的一步。
 */
internal fun ConsoleCtx.useDiscovered(server: DiscoveredServer) {
    val useTls = server.wssPort != null && server.fingerprint.isNotBlank()
    host = server.host
    portText = (if (useTls) server.wssPort else server.port).toString()
    fpText = if (useTls) server.fingerprint else ""
    pinText = ""
    editingEntryKey = ""
    connectMode = MODE_IP
    newConnOpen = true
    connSectionOpen = true
    settingsOpen = true
    stopDiscovery()
    status = "已填入「${server.name}」，输入电脑上显示的连接码。"
}
