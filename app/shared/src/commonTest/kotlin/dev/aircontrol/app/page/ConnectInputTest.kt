package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 连接表单的形状校验 ✓（2026-10-26 加 ✓）。
 *
 * 案发现场：焦点跑偏 ⇒ PIN 的 `246835` 被追加进地址栏 ⇒
 * `192.16848099246835` 被原样拿去连 ✗（第三十八轮 E2E ✓）。
 */
class ConnectInputTest {

    @Test
    fun `合法地址放行`() {
        assertNull(connectHostShapeError("192.168.43.199"))
        assertNull(connectHostShapeError("10.0.0.1"))
        assertNull(connectHostShapeError("macbook.local"))
        assertNull(connectHostShapeError("my-mac"))
        assertNull(connectHostShapeError(" 192.168.1.5 "))
    }

    @Test
    fun `多打一位的地址要拦住`() {
        val e = connectHostShapeError("192.16848099246835")
        assertNotNull(e, "纯数字又不是四段 ⇒ 多半是笔误")
    }

    @Test
    fun `段超范围和非法字符要拦住`() {
        assertNotNull(connectHostShapeError("192.168.300.1"))
        assertNotNull(connectHostShapeError("192.168.1.5 6"))
        assertNotNull(connectHostShapeError("主机.local"))
        assertNotNull(connectHostShapeError("192..1.1"))
        assertNotNull(connectHostShapeError(""))
    }

    @Test
    fun `端口范围`() {
        assertNull(connectPortShapeError(""))
        assertNull(connectPortShapeError("8088"))
        assertNull(connectPortShapeError("65535"))
        assertNotNull(connectPortShapeError("0"))
        assertNotNull(connectPortShapeError("65536"))
        assertNotNull(connectPortShapeError("80a"))
        assertEquals("端口只能是数字", connectPortShapeError("80a"))
    }
}
