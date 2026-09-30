package dev.aircontrol.app.util

/** Android 侧探针 ✓：`println` 就够（`adb logcat` 里能看到 ✓）。 */
internal actual fun probeLog(msg: String) {
    println(msg)
}
