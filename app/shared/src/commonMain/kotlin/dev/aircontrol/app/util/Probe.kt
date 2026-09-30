package dev.aircontrol.app.util

/** 临时诊断探针 ✓（2026-09-30 ✓，查明即撤 ✗）—— iOS 上 `println` 不进系统日志 ✗，必须走 `NSLog` ✓。 */
internal expect fun probeLog(msg: String)
