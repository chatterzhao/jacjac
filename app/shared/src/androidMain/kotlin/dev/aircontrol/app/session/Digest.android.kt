package dev.aircontrol.app.session

import java.security.MessageDigest

/**
 * Android 侧：`MessageDigest` ✓ —— **就是原来那一行，一个字没改** ✓（2026-09-30 ✓）。
 *
 * 抽成 actual 只为 iOS 能编 ✓：Android 这边的**行为必须与改动前完全一致** ✓，
 * 否则用户手上已经配好对的设备会突然"怎么都连不上" ✗
 *（指纹算法一变，两边算出来的就不再相等 ✓ —— 见 `fingerprintOf` 的 KDoc ✓）。
 */
internal actual fun sha256Digest(bytes: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(bytes)
