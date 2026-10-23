package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `checkUpdate`（36 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.checkUpdate()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.timer.setTimeout
import kotlinx.coroutines.launch
import dev.aircontrol.app.protocol.CLIENT_VERSION
import dev.aircontrol.app.update.UpdateResult
import dev.aircontrol.app.update.checkForUpdate
import dev.aircontrol.app.update.probeSources
import dev.aircontrol.app.update.compareVersions
import dev.aircontrol.app.update.openUrl
import dev.aircontrol.app.update.installApkFromUrl
import dev.aircontrol.app.update.canInstallApk
import dev.aircontrol.app.update.UpdateRetry
import dev.aircontrol.app.update.openUnknownSourcesSettings
import dev.aircontrol.app.update.ApkInstallResult
import dev.aircontrol.app.store.nowMs


internal fun ConsoleCtx.checkUpdate() {
    if (updateNote == CHECKING) return // 防连点
    updateNote = CHECKING
    updateUrl = ""
    updateSha256 = ""
    updateInstallNote = ""
    // 带上Server服务端的基地址：多源回退的第一跳就是它，也是唯一能让手机
    // **完全不碰外网**的路径（见 update/Updater.kt 的多源说明）。
    val daemonBase = if (connected) "http://$activeHost:$activePort" else null
    updateScope.launch {
        val result = checkForUpdate(daemonBase)
        // 回到主线程再改 observable——Kuikly 的 observable 不是线程安全的。
        // 用 setTimeout(pagerId, 0) 桥回去，跟 refresh() 一个路子。
        setTimeout(pagerId, 0) {
            if (!alive) return@setTimeout
            updateNote = when (result) {
                // 限流不是故障——说清楚该「等一会儿」，别让人去查网络
                UpdateResult.RateLimited -> "查得太频繁，过一会儿再试"
                is UpdateResult.Failed -> "检查失败（${result.detail}）"
                is UpdateResult.Ok -> {
                    if (compareVersions(result.latest, CLIENT_VERSION) > 0) {
                        // 有直链就直接下（Server服务端/附件），否则去下载页
                        updateUrl = result.apkUrl ?: result.pageUrl
                        updateSha256 = result.sha256
                        updateCandidates.clear()
                        result.candidates.forEach { updateCandidates.add(it) }
                        // 把这一版的**变化**也说出来 —— 以前只有"有新版本"，
                        // 用户在手机上看不到 release 页面，等于只被告知"变了"却不知道变了什么。
                        // notes 来自 latest.json；老版本没这个字段，空串就不加这段。
                        "有新版本 ${result.latest}（当前 $CLIENT_VERSION）· 来自${result.source}" +
                            if (result.notes.isNotBlank()) "\n\n这版的变化：${result.notes}" else ""
                    } else {
                        "已是最新（$CLIENT_VERSION）· 来自${result.source}"
                    }
                }
            }
        }
    }
}

/** 等用户从设置回来；最多等 2 分钟，避免一个永久定时器。 */
private fun ConsoleCtx.watchInstallPermission() {
    val deadline = nowMs() + 120_000
    fun tick() {
        setTimeout(pagerId, 500) {
            if (!alive) return@setTimeout
            if (UpdateRetry.consume()) {
                lastDownloadAt = 0
                downloadNewVersion()
            } else if (nowMs() < deadline) {
                tick()
            }
        }
    }
    tick()
}

internal fun ConsoleCtx.downloadNewVersion() {
    // 防连点：测速期间直接吞掉后续点击。
    // 再加上一个**冷却期**——测速完到浏览器真正接管之间有个空窗，
    // 那段时间里用户很容易以为"没点上"而再点一次，于是又测一遍、又开一个页面。
    if (pickingSource || downloadingUpdate) return
    val now = nowMs()
    if (now - lastDownloadAt < DOWNLOAD_COOLDOWN_MS) return
    lastDownloadAt = now
    val candidates = updateCandidates.toList()
    // 首次更新：Android 8+ 默认不允许从本 App 装 APK。先带用户去开那个开关，
    // 而不是等系统弹「不允许安装未知应用」再让他在设置里自己找。
    if (updateUrl.contains(".apk", ignoreCase = true) && !canInstallApk()) {
        updateInstallNote = "首次更新要先允许 AirControl 安装未知应用；已打开系统设置，开启后自动继续"
        openUnknownSourcesSettings()
        watchInstallPermission()
        return
    }
    if (candidates.isEmpty()) {
        openUrl(updateUrl)
        return
    }
    pickingSource = true
    status = "正在测速，挑最快的下载源…"
    updateScope.launch {
        val ranked = probeSources(candidates)
        // 回到主线程再改 observable（Kuikly 的 observable 不是线程安全的）
        setTimeout(pagerId, 0) {
            if (!alive) return@setTimeout
            pickingSource = false
            val best = ranked.firstOrNull()
            if (best == null) {
                // 一个都探不通：留在原地给「重试」，不要把用户丢去浏览器再下一次
                lastDownloadAt = 0
                updateInstallNote = "下载源都连不上；点「重试」，或从下面的 Gitee/GitHub 链接手动下载"
            } else {
                status = "下载源：${best.name}（${best.ms}ms）"
                if (best.url.contains(".apk", ignoreCase = true)) {
                    // 应用内下载 + 系统安装器：不必再把用户丢给浏览器
                    downloadingUpdate = true
                    updateInstallNote = "正在下载更新…"
                    updateScope.launch {
                        val result = installApkFromUrl(best.url, updateSha256) { pct ->
                            setTimeout(pagerId, 0) {
                                if (alive && downloadingUpdate) updateInstallNote = "正在下载更新… $pct%"
                            }
                        }
                        setTimeout(pagerId, 0) {
                            if (!alive) return@setTimeout
                            downloadingUpdate = false
                            when (result) {
                                ApkInstallResult.OPENED ->
                                    updateInstallNote = "安装器已打开，按系统提示完成安装"
                                ApkInstallResult.CHECKSUM_MISMATCH ->
                                    // **绝不能**在校验失败时回退到浏览器再下一次
                                    updateInstallNote = "更新包校验失败，已丢弃；请确认下载源可信后重试"
                                ApkInstallResult.SIGNATURE_MISMATCH ->
                                    updateInstallNote = "更新包签名与当前 App 不一致，已丢弃"
                                ApkInstallResult.FAILED -> {
                                    // 失败**不要**自动把用户丢去浏览器（那等于再下一次）；
                                    // 留在原地给「重试」，下面还有 Gitee/GitHub 手动链接。
                                    lastDownloadAt = 0
                                    updateInstallNote = "下载失败；点「重试」，或从下面的 Gitee/GitHub 链接手动下载"
                                }
                            }
                        }
                    }
                } else {
                    openUrl(best.url)
                }
            }
        }
    }
}
