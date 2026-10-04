package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `pollPickedUpload`（36 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.pollPickedUpload()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.reactive.handler.observableList
import com.tencent.kuikly.core.timer.setTimeout
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.scan.ScanBridge
import dev.aircontrol.app.scan.startQrScan
import dev.aircontrol.app.store.loadConnHistory
import dev.aircontrol.app.client.showUploadNote
import dev.aircontrol.app.client.uploadQueue


internal fun ConsoleCtx.pollPickedUpload(attempt: Int) {
    setTimeout(pagerId, 200) {
        if (!alive) return@setTimeout
        val hostNote = dev.aircontrol.app.files.UploadBridge.hostNote
        if (hostNote != null) {
            dev.aircontrol.app.files.UploadBridge.hostNote = null
            AirClient.active?.showUploadNote(hostNote)
        }
        if (!dev.aircontrol.app.files.UploadBridge.hasResult()) {
            println("[upload] poll #$attempt：还没有结果（alive=$alive active=${AirClient.active != null}）")
            if (attempt < PICK_TIMEOUT_TICKS) pollPickedUpload(attempt + 1)
            return@setTimeout
        }
        // 取到空 = 用户取消 ✓：不打扰用户，只把提示收回去 ✓
        val picked = dev.aircontrol.app.files.UploadBridge.takeResult()
        println("[upload] poll #$attempt：取到 ${picked.size} 个（active=${AirClient.active != null}）")
        if (picked.isEmpty()) {
            AirClient.active?.showUploadNote("")
            return@setTimeout
        }
        // 一次选了多个就**一个一个传** ✓（不并发 ✗ —— 一堆大文件同时冲一个 WebSocket，
        // 会把心跳/屏幕帧全挤住 ✓）。
        //
        // ⚠️ 这里**不能**写成 `AirClient.active?.uploadQueue(picked)` ✗ ——
        // `active` 为 null 时那句【静默什么都不做】✗✓，日志里也看不出来
        //（§154/§155：查"选了文件却没上传"时，就是卡在这个问号上）。
        // 展开成 if/else ⇒ null 会被**明说**出来 ✓。
        val client = AirClient.active
        if (client == null) {
            println("[upload] ✗ AirClient.active == null ⇒ 传不出去（断点就在这儿）")
        } else {
            println("[upload] ⇒ 交给 uploadQueue：${picked.joinToString { it.first }}")
            client.uploadQueue(picked)
        }
    }
}

internal fun ConsoleCtx.pollScanResult(attempt: Int) {
    setTimeout(pagerId, 200) {
        if (!alive) return@setTimeout
        if (!ScanBridge.hasResult()) {
            if (attempt < SCAN_TIMEOUT_TICKS) pollScanResult(attempt + 1)
            return@setTimeout
        }
        val raw = ScanBridge.takeResult()
        if (raw.isNullOrBlank()) {
            // 取消和识别失败不区分：对用户都是「这次没扫到」
            scanNote = "没扫到（取消了，或二维码不清晰）"
            return@setTimeout
        }
        pairingText = raw
        scanNote = "已扫到，正在连接…"
        // ⚠️ **第四段诊断** ✓（"连上了没" ✓）—— 扫到 ≠ 连上 ✓：连接串可能过期、
        // Server服务端可能拒了 ✓；不说清的话，用户只看到"已扫到"然后就没了 ✓，还是"没反应" ✓。
        setTimeout(pagerId, 2500) {
            if (!alive) return@setTimeout
            scanNote = if (connected) "已连接 ✓" else "扫到了，但还没连上 ✗ —— 看「连接历史」里的提示 ✓"
        }
        pair()
        settingsOpen = false
    }
}

internal fun ConsoleCtx.startScan() {
    // ⚠️⚠️ **一步步记下来** ✓✓（2026-09-25 加，用户报"扫码没反应" ✓）——
    // 真机上万一还不行 ✓，用户**念这一行**就知道卡在哪一段 ✓，不用互相猜 ✓。
    // 四段：宿主注册了没 → 调起了没 → 结果到了没 → 连上了没 ✓。
    val registered = ScanBridge.hasLauncher()
    scanNote = if (registered) "正在打开相机…（宿主已就绪 ✓）" else "调不起来：宿主没注册 ✗（退回上一页再进一次试试 ✓）"
    startQrScan()
    pollScanResult(attempt = 0)
    // 1.2 秒后回一句"相机到底开了没" ✓ —— 用户口语里的"没反应"多半就是这一段 ✓。
    setTimeout(pagerId, 1200) {
        if (!alive) return@setTimeout
        if (ScanBridge.hasResult()) return@setTimeout
        if (!ScanBridge.wasLaunched()) {
            scanNote = "相机没被调起 ✗（宿主收到了但没能拉起扫码界面 —— 多半是相机权限被拒了 ✓）"
        } else if (scanNote.startsWith("正在打开相机")) {
            scanNote = "相机已打开 ✓ 对准二维码 —— 扫到会自动连上 ✓"
        }
    // ⚠️ **这里原来那个 `}` 是 startScan 的收尾** ✓ —— 我替换 4 行时漏掉了它 ✗，
    // 结果多出一个大括号**提前关掉了 ConsoleCtx** ✓，下面所有成员都变成"找不到" ✗（编译器的症状很有迷惑性 ✓）。
}

}

internal fun ConsoleCtx.syncHistoryTokens() {
    if (connHistory.none { it.deviceToken.isBlank() }) return   // 都齐了 ⇒ 不读盘 ✓
    // ⚠️ **合并逻辑在 `store/mergeDeviceTokens`（纯函数 ✓，有单测 ✓）** ——
    //   一开始我把它写在这儿（私有方法 ✗），**测不到** ✓；挪下去才符合本仓那条
    //   "行为改动必须有测试" ✓。
    val fresh = loadConnHistory().associateBy { it.key }
    val merged = dev.aircontrol.app.store.mergeDeviceTokens(connHistory.toList(), fresh)
    // ⚠️⚠️ **替换要用 `clear()` ＋ `addAll()`，不能用角标赋值** ✗✓（2026-09-30 实测返工 ✓）
    //
    // 第一版我写的是 `connHistory[i] = merged[i]` ✗ —— **编得过、单测也过** ✓
    //（因为纯函数那层是对的 ✓），**可界面上那行字纹丝不动** ✗✓：
    // `observableList` 的角标赋值**不保证触发重组** ✗ ⇒ 数据改了、视图没重画 ✓。
    // ⇒ 本仓**已知能用**的写法就在上面 `persist()` 里 ✓：`clear()` ＋ `addAll()` ✓（`:3351` ✓）。
    //
    // ⇒ 教训 ✓：**"数据对"和"界面变了"是两件事** ✗✓ ——
    //   Kuikly 里改 `observable*` 的**方式**本身是有讲究的 ✓，
    //   不能拿"单测过了"当"界面会更新" ✓。
    var changed = false
    for (i in merged.indices) if (merged[i] != connHistory[i]) { changed = true; break }
    if (!changed) return                       // 没变就别重建（重建会重置列表的滚动位置 ✓）
    connHistory.clear()
    connHistory.addAll(merged)
}
