package dev.aircontrol.app.client

import dev.aircontrol.app.protocol.AcpState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AcpStateRulesTest {
    @Test
    fun `空 agent 的 AcpState 归零`() {
        assertNull(normalizeAcpState(AcpState(agent = "", label = "")))
        assertNull(normalizeAcpState(AcpState(agent = "   ", label = "x")))
    }

    @Test
    fun `真实 agent 原样保留`() {
        val st = AcpState(agent = "opencode", label = "OpenCode", busy = true)
        assertEquals(st, normalizeAcpState(st))
    }
}
