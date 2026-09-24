package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 半截文件落盘的**规矩**。
 *
 * 只有一条铁律 ✓：**磁盘上记的块数，绝不能超过文件里真正有的字节数** ✓。
 * 少记几块最多重下一两块 ✓（无害 ✓）；**虚报一块就会让下次续传接错位置** ✓ →
 * 拼出来是个坏文件 ✓，而且**没有任何一步会报错** ✗✗。
 */
class PartialDownloadTest {

    private fun meta(path: String = "big.zip", chunks: Int = 0, bytes: Long = 0, total: Long = 10_000) =
        PartialDownload.Meta(path, chunks, bytes, total)

    @Test
    fun `连续来块就累加`() {
        var m = meta()
        m = PartialDownload.afterChunk(m, chunkIndex = 0, payloadBytes = 256)
        m = PartialDownload.afterChunk(m, chunkIndex = 1, payloadBytes = 256)
        assertEquals(2, m.chunks)
        assertEquals(512, m.bytes)
    }

    /** ★ 跳号 = 中间少了一块 → 账**不能动** ✗（动了就是虚报 ✓ → 下次接错位置 ✓）。 */
    @Test
    fun `跳号的块不记账`() {
        var m = meta(chunks = 2, bytes = 512)
        m = PartialDownload.afterChunk(m, chunkIndex = 5, payloadBytes = 256)
        assertEquals(2, m.chunks, "跳号绝不能记账 ✗（记了就虚报 ✓）")
        assertEquals(512, m.bytes)
    }

    @Test
    fun `重发的同一块也不重复记账`() {
        var m = meta(chunks = 2, bytes = 512)
        m = PartialDownload.afterChunk(m, chunkIndex = 1, payloadBytes = 256)
        assertEquals(2, m.chunks, "同一块来两遍不该记两次 ✓")
        assertEquals(512, m.bytes)
    }

    @Test
    fun `空载荷不记账`() {
        var m = meta(chunks = 1, bytes = 100)
        m = PartialDownload.afterChunk(m, chunkIndex = 1, payloadBytes = 0)
        assertEquals(1, m.chunks)
        assertEquals(100, m.bytes)
    }

    @Test
    fun `能不能接着下：同一个文件且有东西才行`() {
        assertTrue(PartialDownload.canResumeFrom(meta(path = "big.zip", chunks = 3, bytes = 768), "big.zip"))
        assertFalse(PartialDownload.canResumeFrom(null, "big.zip"), "没有元信息就不能接着下 ✓")
        assertFalse(PartialDownload.canResumeFrom(meta(path = "other.zip", chunks = 3, bytes = 768), "big.zip"), "换了文件不能接着下 ✗")
        assertFalse(PartialDownload.canResumeFrom(meta(path = "big.zip", chunks = 0, bytes = 0), "big.zip"), "一块都没有别提接着下 ✓")
    }

    @Test
    fun `文件名当 key 用：非法字符被换掉，也不会是空的`() {
        assertEquals("big.zip", partialKey("big.zip"))
        assertEquals("a_b_c.bin", partialKey("a/b:c.bin"), "路径分隔符要换掉 ✓（它只当 key 用 ✓）")
        assertTrue(partialKey("///").isNotBlank(), "全是分隔符也不能返回空 key ✓")
        assertTrue(partialKey("很长的名字".repeat(50)).length <= 120, "key 不能无限长 ✓")
    }
}
