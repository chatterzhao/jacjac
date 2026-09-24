package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「再点一次下载」的决策。
 *
 * 三条判据都对着"**悄悄给用户一个坏文件**"这种错法 ✗：
 * 从错的地方要 ✗ / 把攒的清了 ✗ / 不告诉他在接着下 ✗。
 */
class DownloadResumeTest {

    @Test
    fun `同一个文件断了之后再点 = 接着下，且留着手里那半截`() {
        val p = DownloadResume.plan(
            "big.zip",
            DownloadResume.State(path = "big.zip", receivedChunks = 7, interrupted = true),
        )
        assertTrue(p.resuming)
        assertEquals(7, p.fromChunk, "该从第 7 块开始（前面 0..6 已经拿到了 ✓）")
        assertTrue(p.keepPartial, "手里那半截必须留着 —— 清了就少前半截 ✗")
    }

    /** ★ 换了文件还接着上一份的偏移 = 张冠李戴 ✗。 */
    @Test
    fun `换了文件就从零开始，并且把旧缓冲清掉`() {
        val p = DownloadResume.plan(
            "other.zip",
            DownloadResume.State(path = "big.zip", receivedChunks = 7, interrupted = true),
        )
        assertFalse(p.resuming)
        assertEquals(0, p.fromChunk)
        assertFalse(p.keepPartial, "换文件必须清缓冲 ✗（否则新文件接在旧内容后面 ✓）")
    }

    @Test
    fun `上次已经下完了 —— 再点是全新下载，不是续传`() {
        val p = DownloadResume.plan(
            "big.zip",
            DownloadResume.State(path = "big.zip", receivedChunks = 40, interrupted = false),
        )
        assertFalse(p.resuming, "下完了就不叫续传 ✓（再点一次是重新下 ✓）")
        assertEquals(0, p.fromChunk)
        assertFalse(p.keepPartial)
    }

    @Test
    fun `一块都没收到就别提续传`() {
        val p = DownloadResume.plan(
            "big.zip",
            DownloadResume.State(path = "big.zip", receivedChunks = 0, interrupted = true),
        )
        assertFalse(p.resuming)
        assertEquals(0, p.fromChunk)
    }

    @Test
    fun `路径为空不算同一个`() {
        val p = DownloadResume.plan("", DownloadResume.State(path = "", receivedChunks = 3, interrupted = true))
        assertFalse(p.resuming)
    }

    /** 断线提示**必须说清拿到多少** ✓ —— 不然用户不知道能不能省事 ✓。 */
    @Test
    fun `断线提示里带上已拿到多少`() {
        val s = DownloadResume.interruptedNote(receivedChunks = 4, receivedBytes = 1024 * 1024)
        assertTrue(s.contains("4 块"), "要说清块数：$s")
        assertTrue(s.contains("1 MB"), "要说清大概多少数据：$s")
        assertTrue(s.contains("接着下"), "要告诉用户下一步怎么做：$s")
    }

    @Test
    fun `一块都没有时的断线提示不说接着下`() {
        val s = DownloadResume.interruptedNote(0, 0)
        assertFalse(s.contains("接着下"), "什么都没有就别说接着下 ✓：$s")
        assertTrue(s.contains("重来"))
    }

    @Test
    fun `接着下的提示说清从第几块开始`() {
        val s = DownloadResume.resumingNote(fromChunk = 3, receivedBytes = 3 * 256 * 1024)
        assertTrue(s.contains("已有 3 块"), s)
        assertTrue(s.contains("接着下"), s)
    }
}
