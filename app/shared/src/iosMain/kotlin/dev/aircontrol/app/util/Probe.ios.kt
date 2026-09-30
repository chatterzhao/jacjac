package dev.aircontrol.app.util

import platform.Foundation.NSLog

internal actual fun probeLog(msg: String) {
    NSLog("%s", msg)
}
