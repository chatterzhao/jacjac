package dev.aircontrol.daemon

import dev.aircontrol.daemon.files.FileSearch
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `@` 补全的兜底搜索（不再只对 codex 有效 ✓）。
 *
 * 判据分两类：**排序对不对**（纯函数 ✓）与**走路有没有边界**（真建目录 ✓）。
 * 后者才是要紧的 —— 一个没有边界的搜索会把Server服务端拖住，而用户只看到转圈 ✗。
 */
class FileSearchTest {

    private fun tree(vararg paths: String): java.io.File {
        val root = Files.createTempDirectory("file-search").toFile()
        for (p in paths) {
            val f = java.io.File(root, p)
            f.parentFile.mkdirs()
            f.writeText("x")
        }
        return root
    }

    @Test
    fun `文件名命中排在路径命中前面`() {
        val root = tree("src/main/kotlin/Main.kt", "docs/main-notes.md", "other.txt")
        val hits = FileSearch.search(root, "main")
        assertEquals("src/main/kotlin/Main.kt", hits.first(), "文件名命中的该排第一：$hits")
        assertTrue(hits.contains("docs/main-notes.md"), "别的也该在：$hits")
    }

    @Test
    fun `子序列匹配（像编辑器那样）`() {
        val root = tree("src/main/kotlin/dev/App.kt", "README.md")
        val hits = FileSearch.search(root, "smk")
        assertTrue(hits.any { it.endsWith("App.kt") }, "smk 该能搜到 src/main/kotlin/…：$hits")
    }

    @Test
    fun `不匹配就是空，不硬凑`() {
        val root = tree("a.txt", "b.txt")
        assertEquals(emptyList(), FileSearch.search(root, "zzzz"))
        assertEquals(emptyList(), FileSearch.search(root, ""), "空查询不该返回一堆 ✗")
    }

    /** ⚠️ 重目录必须跳过：它们占文件数的大头，而且用户几乎不会想 @ 里面的东西 ✗。 */
    @Test
    fun `跳过重目录与隐藏目录`() {
        val root = tree(
            "src/App.kt",
            "node_modules/pkg/index.js",
            ".git/config",
            "build/out.class",
            ".hidden/secret.txt",
        )
        val hits = FileSearch.search(root, "a")
        assertTrue(hits.none { it.contains("node_modules") }, "node_modules 不该进结果：$hits")
        assertTrue(hits.none { it.contains(".git") }, ".git 不该进结果：$hits")
        assertTrue(hits.none { it.contains("build") }, "build 不该进结果：$hits")
        assertTrue(hits.any { it == "src/App.kt" }, "正常的文件要在：$hits")
    }

    @Test
    fun `有界返回`() {
        val root = Files.createTempDirectory("file-search-many").toFile()
        repeat(60) { java.io.File(root, "file$it.txt").writeText("x") }
        assertEquals(5, FileSearch.search(root, "file", limit = 5).size)
        assertTrue(FileSearch.search(root, "file").size <= FileSearch.DEFAULT_LIMIT)
    }

    /** 深度也要有界：造一条很深的链，不能一路走到底 ✗。 */
    @Test
    fun `深度有界`() {
        val root = Files.createTempDirectory("file-search-deep").toFile()
        var dir = root
        repeat(FileSearch.MAX_DEPTH + 5) { i ->
            dir = java.io.File(dir, "d$i").apply { mkdirs() }
        }
        java.io.File(dir, "deep.txt").writeText("x")
        val hits = FileSearch.search(root, "deep")
        assertTrue(hits.isEmpty(), "超过深度上限的不该被找到（实际 $hits）")
    }
}
