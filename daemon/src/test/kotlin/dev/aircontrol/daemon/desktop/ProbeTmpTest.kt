package dev.aircontrol.daemon.desktop

import java.nio.file.Path
import kotlin.test.Test

class ProbeTmpTest {
    @Test
    fun probe() {
        val home = Path.of("/tmp/v/h2")
        val live = ConnectedDevices.readLive(home)
        val history = ConnectedDevices.readHistory(home)
        val rows = DeviceList.build(live, history)
        println("PROBE live    = " + live.map { it.deviceId + "/" + it.cred + "/" + it.reason })
        println("PROBE history = " + history.map { it.deviceId + "/" + it.cred + "/" + it.reason })
        println("PROBE rows    = " + rows.size)
        println("PROBE 标题栏   = " + DeviceList.summary(rows))
        rows.forEach { r ->
            println("PROBE   行: " + r.deviceId + "  " + DeviceList.credLabel(r.cred) +
                "  " + DeviceList.describe(r, System.currentTimeMillis() / 1000) +
                "  connected=" + r.connected)
        }
    }
}
