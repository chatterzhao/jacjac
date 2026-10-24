package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.ServiceStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SecondInstanceTest {
    private fun rec(version: String) = ServiceStatus.PidRecord(42, 8080, 0, version)

    @Test
    fun `same version is not an error and points at status admin`() {
        val r = rec("0.2.8")
        assertEquals(0, secondInstanceExitCode(r, "0.2.8"))
        val msg = secondInstanceMessage(r, "0.2.8")
        assertTrue(msg.contains("同版本"))
        assertTrue(msg.contains("daemon status"))
        assertTrue(msg.contains("daemon admin"))
    }

    @Test
    fun `different version asks to stop old first`() {
        val r = rec("0.2.7")
        assertEquals(3, secondInstanceExitCode(r, "0.2.8"))
        val msg = secondInstanceMessage(r, "0.2.8")
        assertTrue(msg.contains("旧版本 0.2.7"))
        assertTrue(msg.contains("daemon stop"))
        assertTrue(msg.contains("不要直接杀"))
    }

    @Test
    fun `unknown version still refuses with exit 3`() {
        val r = rec("")
        assertEquals(3, secondInstanceExitCode(r, "0.2.8"))
        assertTrue(secondInstanceMessage(r, "0.2.8").contains("别起第二个"))
    }
}
