package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.AdminWindow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **日志条目之间空一行** ✓✓（2026-09-25 加，用户要求④ ✓）。
 *
 * 用户原话 ✓："每条日志应该换行 ✓，**不同条的追加日志应该隔行显示** ✓。"
 *
 * ⚠️ 为什么这个小东西值得测 ✓：它最容易"顺手改成每行都空一行" ✗ ——
 * 而一条日志常常占好几行 ✓（换行开着之后更明显 ✓），那样会把一条自己的续行切开 ✓，
 * 结果**比不空行还难读** ✗。所以钉住"只在新条目**开头**空" ✓。
 */
class LogSpacingTest {

    @Test
    fun `两条日志之间空一行`() {
        val out = AdminWindow.separateEntries(
            listOf(
                "00:12:42 [daemon] 第一条",
                "00:12:43 [daemon] 第二条",
            ),
        )
        assertEquals(listOf("00:12:42 [daemon] 第一条", "", "00:12:43 [daemon] 第二条"), out)
    }

    @Test
    fun `一条日志自己的续行不空`() {
        val out = AdminWindow.separateEntries(
            listOf(
                "00:12:42 [daemon] 一条很长的日志",
                "  它的续行（没有时间戳）",
                "  还有一行续行",
                "00:12:50 [daemon] 下一条",
            ),
        )
        assertEquals(
            listOf(
                "00:12:42 [daemon] 一条很长的日志",
                "  它的续行（没有时间戳）",
                "  还有一行续行",
                "",
                "00:12:50 [daemon] 下一条",
            ),
            out,
            "续行不该被切开 ✗（那样比不空行还难读 ✓）",
        )
    }

    @Test
    fun `第一条前面不空，空输入也不炸`() {
        assertEquals(listOf("00:00:01 [daemon] 就一条"), AdminWindow.separateEntries(listOf("00:00:01 [daemon] 就一条")))
        assertEquals(emptyList(), AdminWindow.separateEntries(emptyList()))
        // 认不出的行原样留着 ✓（宁可难看，也不要吞掉内容 ✗）
        assertEquals(listOf("不是日志的一行"), AdminWindow.separateEntries(listOf("不是日志的一行")))
    }
}
