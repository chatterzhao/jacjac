package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 「该传到哪儿」。
 *
 * 判据盯的是**别把用户的意思猜错** ✗：猜错就会把文件丢到别处，
 * 而用户以为它在那儿 ✓（最典型的是"我以为传到 docs/ 了，结果在根目录" ✗）。
 */
class UploadTargetPathTest {

    @Test
    fun `留空就按老行为落在工作目录根下`() {
        assertEquals("photo.jpg", uploadTargetPath("", "photo.jpg"))
        assertEquals("photo.jpg", uploadTargetPath("   ", "photo.jpg"))
    }

    @Test
    fun `以斜杠结尾 = 传到这个目录里`() {
        assertEquals("build/photo.jpg", uploadTargetPath("build/", "photo.jpg"))
        assertEquals("a/b/c/photo.jpg", uploadTargetPath("a/b/c/", "photo.jpg"))
    }

    @Test
    fun `填了某个文件 = 传到它旁边（同一个目录）`() {
        assertEquals("docs/photo.jpg", uploadTargetPath("docs/notes.md", "photo.jpg"))
        assertEquals("photo.jpg", uploadTargetPath("notes.md", "photo.jpg"))
    }

    @Test
    fun `只填一个裸名字不猜 —— 目录还是文件分不出来，退回根目录`() {
        assertEquals("photo.jpg", uploadTargetPath("build", "photo.jpg"))
    }

    @Test
    fun `两端空格不算数`() {
        assertEquals("build/photo.jpg", uploadTargetPath("  build/  ", "photo.jpg"))
    }
}
