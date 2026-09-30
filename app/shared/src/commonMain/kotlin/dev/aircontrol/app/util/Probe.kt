package dev.aircontrol.app.util

/**
 * **临时诊断探针** ✓（2026-09-30 加 ✓，查明即撤 ✗）。
 *
 * ## 为什么必须包一层 ✗✓
 *
 * 要查的那条链（`dispatch` / `markAuthorized` / `notifyState` ✓）都在 **commonMain** ✓，
 * 而 **iOS 上 `println` 【不进】系统日志** ✗✓ ——
 * `simctl spawn <sim> log show` **捞不到** ✓（本仓 `AirTerminal.m` 的注释里就记着这条 ✓：
 * 「用 `NSLog` 走系统日志 ✓（模拟器里 `simctl spawn … log show` 能捞到 ✓）」✓）。
 *
 * ⇒ 只能 `expect/actual` ✓：iOS 走 `NSLog` ✓、Android/桌面走 `println` ✓。
 *
 * ⚠️ **它是诊断用的，不是日志设施** ✗✓ —— 查完**必须撤掉** ✓
 *（本仓的老规矩：70 轮那次也是"顺带清掉为查这条链加的三处诊断 println，grep 残留 0"✓）。
 */
internal expect fun probeLog(msg: String)
