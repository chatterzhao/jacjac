package dev.aircontrol.app.util

/**
 * Android：**直接跑** ✓（2026-09-30 ✓）。
 *
 * ⚠️ 这不是"偷懒" ✗ —— Android 的 Kuikly 只禁**主线程** ✓（`assert(!isMainThread())` ✓），
 * **后台线程碰它是允许的** ✓ ⇒ 现状本来就是对的 ✓，包一层等于没改 ✓ ⇒ **零风险** ✓✓。
 * ⚠️ **不要**改成 `Handler(Looper.getMainLooper()).post { }` ✗ —— 那会**正好**撞上断言 ✓。
 */
internal actual fun postToKuikly(block: () -> Unit) = block()
