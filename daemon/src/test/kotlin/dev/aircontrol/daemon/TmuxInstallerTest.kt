package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.TmuxInstaller
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「帮你装 tmux」—— **下载官方构建**那条路。
 *
 * 只测**纯函数**（该下哪个文件、地址怎么拼），不真下载：测试里不该依赖网络，
 * 更不该往用户家里装东西。真正的下载+解压+验证是靠
 * `daemon deps install` 手工在临时 HOME 里跑通验的。
 *
 * ## 命名规则是踩出来的
 *
 * tag 是 `v3.7c`，而**文件名里的版本不带 `v`**（`tmux-3.7c-macos-arm64.tar.gz`）。
 * 拿 tag 原样拼会 404 —— 第一次就是这么挂的。
 */
class TmuxInstallerTest {

    // ── 该下哪个文件 ─────────────────────────────────────────────────────────

    @Test
    fun `tag 里的 v 要去掉再拼文件名`() {
        assertEquals(
            "tmux-3.7c-macos-arm64.tar.gz",
            TmuxInstaller.assetName("v3.7c", "Mac OS X", "arm64"),
        )
        // 万一上游开始带 v，也不能拼出 `tmux-v3.7c-...`
        assertEquals(
            "tmux-3.7c-linux-x86_64.tar.gz",
            TmuxInstaller.assetName("v3.7c", "Linux", "amd64"),
        )
    }

    /** 各平台/架构的映射都要对 —— 认错架构会下到一个跑不起来的二进制。 */
    @Test
    fun `平台与架构映射正确`() {
        assertEquals("tmux-3.7c-macos-x86_64.tar.gz", TmuxInstaller.assetName("v3.7c", "Mac OS X", "x86_64"))
        assertEquals("tmux-3.7c-linux-arm64.tar.gz", TmuxInstaller.assetName("v3.7c", "Linux", "aarch64"))
        assertEquals("tmux-3.7c-linux-arm64.tar.gz", TmuxInstaller.assetName("v3.7c", "Linux", "ARM64"))
        assertEquals("tmux-3.7c-linux-x86_64.tar.gz", TmuxInstaller.assetName("v3.7c", "Linux", "amd64"))
    }

    /**
     * **Windows 必须返回 null** —— 官方没有 Windows 构建，那边本来也没有 tmux。
     * 返回一个不存在的文件名只会让用户等到一个 404。
     */
    @Test
    fun `Windows 与不认识的架构返回 null`() {
        assertNull(TmuxInstaller.assetName("v3.7c", "Windows 11", "amd64"))
        assertNull(TmuxInstaller.assetName("v3.7c", "FreeBSD", "x86_64"))
        assertNull(TmuxInstaller.assetName("v3.7c", "Linux", "riscv64"))
        assertNull(TmuxInstaller.assetName("", "Linux", "x86_64"), "空 tag 拼不出东西")
    }

    /** [TmuxInstaller.supported] 是本机「能不能装」的唯一判据，得和 assetName 一致。 */
    @Test
    fun `supported 与 assetName 的判断一致`() {
        assertTrue(TmuxInstaller.supported(os = "Mac OS X", arch = "aarch64"))
        assertTrue(TmuxInstaller.supported(os = "Linux", arch = "amd64"))
        assertFalse(TmuxInstaller.supported(os = "Windows 10", arch = "amd64"))
        assertFalse(TmuxInstaller.supported(os = "Linux", arch = "mips"))
    }

    /** 下载地址指向**官方 tmux 组织**的仓库，不是第三方打包站。 */
    @Test
    fun `下载地址指向官方仓库`() {
        val url = TmuxInstaller.downloadUrl("v3.7c", "tmux-3.7c-macos-arm64.tar.gz")
        assertEquals(
            "https://github.com/tmux/tmux-builds/releases/download/v3.7c/tmux-3.7c-macos-arm64.tar.gz",
            url,
        )
        assertTrue(TmuxInstaller.BUILDS_REPO.startsWith("tmux/"), "必须是 tmux 官方组织下的仓库")
    }

    /** 本机真实平台应当是可装的（macOS / Linux 的常见架构）。 */
    @Test
    fun `本机平台可装`() {
        val os = System.getProperty("os.name").orEmpty()
        if (os.startsWith("Windows")) return // Windows 本来就没有，见上
        assertTrue(TmuxInstaller.supported(), "本机（$os / ${System.getProperty("os.arch")}）应当有官方构建")
    }
}
