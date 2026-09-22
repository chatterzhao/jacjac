package dev.aircontrol.app.client

import dev.aircontrol.app.protocol.AcpEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 转录合并规则的确定性测试。
 *
 * ## 为什么值得有
 *
 * 这条规则**在 daemon 与 app 里各有一份**（`AcpClient.appendOrReplace` /
 * [mergeAcpEvent]），两份曾经悄悄漂移 —— 症状是"界面上的条数和原始条数对不上"，
 * 而那种疑问很难查（当时我甚至拿两个不可比的计数做过对比）。
 *
 * 有这张表，两份实现各自的语义就都是可执行的、可回归的。
 * **daemon 侧对应的用例在 `AcpClientTest`，两边应当一致。**
 *
 * ## 规则（三处"保留首条"都是为了不让卡片在界面上跳）
 *
 * - `kind`：卡片始终是工具卡片，不中途换身份
 * - `text`：只在更新**真的带了标题**时才换（更新报文常常不带 title，
 *   直接覆盖会把标题抹成空）
 * - `atMs`：那是这张卡片**开始**的时间
 */
class AcpMergeTest {

    private fun tool(id: String, text: String? = null, status: String? = null, atMs: Long = 1L) =
        AcpEvent(kind = "tool_call", text = text, toolCallId = id, status = status, atMs = atMs)

    @Test
    fun `没有 toolCallId 的事件是追加`() {
        val list = listOf(AcpEvent(kind = "agent_message_chunk", text = "一", atMs = 1))
        val out = mergeAcpEvent(list, AcpEvent(kind = "agent_message_chunk", text = "二", atMs = 2))
        assertEquals(2, out.size)
        assertEquals("一", out[0].text)
        assertEquals("二", out[1].text)
    }

    @Test
    fun `同一个 toolCallId 就地更新，不追加第二张卡`() {
        val list = listOf(tool("c1", "读文件", "pending"))
        val out = mergeAcpEvent(list, tool("c1", status = "completed"))
        assertEquals(1, out.size, "同一张卡片必须就地更新")
        assertEquals("completed", out[0].status)
    }

    @Test
    fun `更新不带标题时不能把已有标题抹掉`() {
        // 这条是真踩过的：更新报文常常不带 title，直接覆盖会让卡片标题消失
        val list = listOf(tool("c1", "读文件", "pending"))
        val out = mergeAcpEvent(list, tool("c1", text = null, status = "in_progress"))
        assertEquals("读文件", out[0].text, "标题被抹掉了 —— 卡片会变成一张没有名字的卡")
        assertEquals("in_progress", out[0].status)
    }

    @Test
    fun `更新带了标题就换掉`() {
        val list = listOf(tool("c1", "读文件", "pending"))
        val out = mergeAcpEvent(list, tool("c1", text = "读 README", status = "completed"))
        assertEquals("读 README", out[0].text)
    }

    @Test
    fun `就地更新时 kind 与 atMs 保留首条的`() {
        // 都是"不让卡片跳一下"：身份不变、开始时间不变
        val list = listOf(tool("c1", "读文件", "pending", atMs = 111L))
        val out = mergeAcpEvent(list, tool("c1", "读文件", "completed", atMs = 999L))
        assertEquals("tool_call", out[0].kind)
        assertEquals(111L, out[0].atMs, "开始时间被后来的更新改掉了 —— 卡片时间会跳")
    }

    @Test
    fun `不同 toolCallId 是两张卡`() {
        val list = listOf(tool("c1", "读文件"))
        val out = mergeAcpEvent(list, tool("c2", "跑测试"))
        assertEquals(2, out.size)
    }

    @Test
    fun `就地更新不改位置`() {
        val list = listOf(tool("c1", "第一张"), tool("c2", "第二张"))
        val out = mergeAcpEvent(list, tool("c1", status = "completed"))
        assertEquals(2, out.size)
        assertEquals("c1", out[0].toolCallId, "更新后位置变了 —— 卡片会在列表里跳")
        assertEquals("c2", out[1].toolCallId)
    }

    @Test
    fun `追加超过上限时丢掉最旧的、留最新的`() {
        var list: List<AcpEvent> = emptyList()
        repeat(450) { i ->
            list = mergeAcpEvent(list, AcpEvent(kind = "agent_message_chunk", text = "第 $i", atMs = i.toLong()))
        }
        assertEquals(400, list.size, "上限没生效")
        assertEquals("第 50", list.first().text, "丢的应该是最旧的")
        assertEquals("第 449", list.last().text)
    }

    @Test
    fun `就地更新不受上限影响（不因为合并把老条目挤掉）`() {
        var list: List<AcpEvent> = emptyList()
        repeat(400) { i -> list = mergeAcpEvent(list, tool("c$i", "卡片 $i")) }
        assertEquals(400, list.size)
        // 更新第一张（最老的）——它不该因为合并而消失
        list = mergeAcpEvent(list, tool("c0", status = "completed"))
        assertEquals(400, list.size)
        assertEquals("c0", list[0].toolCallId)
        assertEquals("completed", list[0].status)
    }
}
