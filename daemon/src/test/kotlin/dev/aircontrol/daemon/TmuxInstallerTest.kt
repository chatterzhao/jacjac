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
     * **Windows 走 psmux** ✓✓（2026-09-26 改 ✓，用户指正 ✓）。
     *
     * 这条原来断言的是「Windows 返回 null」✗ —— 那时 Windows 上确实没有多路复用器 ✓
     *（tmux 是 POSIX 程序，官方不发 Windows 构建 ✓）。现在有 **psmux** 了 ✓：
     * Rust 重写的 Windows tmux ✓，带 `tmux.exe` 别名 ✓，我们**逐条实测过**
     * Server服务端真正会发的那些命令 ✓（见 [TmuxInstaller.PSMUX_REPO] 的 KDoc ✓）。
     *
     * ⚠️ 命名规则和 tmux 那条**不一样** ✗✓：psmux 的文件名**带 `v`**（`psmux-v3.3.8-windows-x64.zip` ✓），
     * 而官方 tmux 的**不带**（`tmux-3.7c-…` ✓）—— 凭印象拼必错一个 ✓，所以两个都钉在用例里 ✓。
     */
    @Test
    fun `Windows 用 psmux 的产物名（带 v，且是 zip）`() {
        assertEquals("psmux-v3.3.8-windows-x64.zip", TmuxInstaller.assetName("v3.3.8", "Windows 11", "amd64"))
        assertEquals("psmux-v3.3.8-windows-arm64.zip", TmuxInstaller.assetName("v3.3.8", "Windows 10", "aarch64"))
    }

    /** 仓库也要按平台挑 ✓：Windows 是 `psmux/psmux` ✓，其余是 tmux 官方 ✓。 */
    @Test
    fun `下载地址按平台挑仓库`() {
        assertTrue(
            TmuxInstaller.downloadUrl("v3.3.8", "psmux-v3.3.8-windows-x64.zip", "Windows 11")
                .startsWith("https://github.com/psmux/psmux/releases/download/"),
        )
        assertTrue(
            TmuxInstaller.downloadUrl("v3.7c", "tmux-3.7c-linux-x86_64.tar.gz", "Linux")
                .startsWith("https://github.com/tmux/tmux-builds/releases/download/"),
        )
    }

    /** 不认识的平台/架构**仍然要返回 null** ✓ —— 那才是"这个平台官方没有构建" ✓。 */
    @Test
    fun `不认识的平台与架构返回 null`() {
        assertNull(TmuxInstaller.assetName("v3.7c", "FreeBSD", "x86_64"))
        assertNull(TmuxInstaller.assetName("v3.7c", "Linux", "riscv64"))
        assertNull(TmuxInstaller.assetName("", "Linux", "x86_64"), "空 tag 拼不出东西")
    }

    /** [TmuxInstaller.supported] 是本机「能不能装」的唯一判据，得和 assetName 一致。 */
    @Test
    fun `supported 与 assetName 的判断一致`() {
        assertTrue(TmuxInstaller.supported(os = "Mac OS X", arch = "aarch64"))
        assertTrue(TmuxInstaller.supported(os = "Linux", arch = "amd64"))
        assertTrue(TmuxInstaller.supported(os = "Windows 10", arch = "amd64"), "Windows 上装的是 psmux ✓")
        assertFalse(TmuxInstaller.supported(os = "Linux", arch = "mips"))
    }

    /** 下载地址指向**官方 tmux 组织**的仓库，不是第三方打包站。 */
    @Test
    fun `下载地址指向官方仓库`() {
        // ⚠️ **必须显式给平台** ✗✓（2026-09-26 ✓）：不传就走**本机**的 `os.name` ✓，
        // 而在 Windows 上这条路现在指向 **psmux** ✓（见上面那条用例 ✓）——
        // 这条要验的是 **tmux 官方**那条路 ✓，所以把平台写死 ✓。
        val url = TmuxInstaller.downloadUrl("v3.7c", "tmux-3.7c-macos-arm64.tar.gz", os = "Mac OS X")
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

    // ── 包内捎带的那份 ───────────────────────────────────────────────────────

    /**
     * 从 `java.class.path` 反推发行目录、找出 `vendor/tmux-*.tar.gz`。
     *
     * 这条路是**给国内网络准备的**：GitHub 时通时断，而打包时 CI 在 Azure、拉得很快。
     * 所以 tmux 构建随包发出去，用户装的时候**完全不需要网络**。
     */
    @Test
    fun `能从发行目录里找到捎带的 tmux`() {
        val dist = java.nio.file.Files.createTempDirectory("airctl-dist").toFile()
        try {
            val lib = java.io.File(dist, "lib").apply { mkdirs() }
            val vendor = java.io.File(dist, "vendor").apply { mkdirs() }
            java.io.File(lib, "daemon.jar").createNewFile()
            java.io.File(vendor, "tmux-3.7c-macos-arm64.tar.gz").createNewFile()
            java.io.File(vendor, "tmux-LICENSES.tar.gz").createNewFile()

            // classpath 里 jar 都在 <dist>/lib/，所以退两级就是 <dist>/
            val found = TmuxInstaller.bundledTarball(java.io.File(lib, "daemon.jar").absolutePath)

            assertEquals(
                "tmux-3.7c-macos-arm64.tar.gz",
                found?.fileName?.toString(),
                "应当找到厂商包，且**不能**把 LICENSES 当成 tmux",
            )
        } finally {
            dist.deleteRecursively()
        }
    }

    /** 没有 `vendor/` 时返回 null —— 说明这是个开发构建，得走联网那条路。 */
    @Test
    fun `没有 vendor 目录时返回 null`() {
        val dist = java.nio.file.Files.createTempDirectory("airctl-dist2").toFile()
        try {
            val lib = java.io.File(dist, "lib").apply { mkdirs() }
            java.io.File(lib, "daemon.jar").createNewFile()
            assertNull(TmuxInstaller.bundledTarball(java.io.File(lib, "daemon.jar").absolutePath))
        } finally {
            dist.deleteRecursively()
        }
    }

    /** classpath 为空（比如在 IDE 里）也不能抛。 */
    @Test
    fun `classpath 为空时不抛`() {
        assertNull(TmuxInstaller.bundledTarball(null))
        assertNull(TmuxInstaller.bundledTarball(""))
    }

    /**
     * **没有可用的来源时，必须给出原因**，不能只说"没成功"。
     *
     * 这条是被实际排障逼出来的：一开始失败只报"下载或解压失败"，
     * 分不清是没网、下载被截断、还是解压炸了 —— 查了半天。
     */
    @Test
    fun `没有来源时给出明确原因`() {
        // 传一个不存在的 plan 也不行：bundledTarball 在有 vendor 的环境里可能非空，
        // 所以这里只断言"要么成功、要么有原因"，不能两个都空。
        val result = TmuxInstaller.installDetailed(null)
        if (!result.ok) {
            assertTrue(
                !result.reason.isNullOrBlank(),
                "失败必须带原因，否则线上只能看到一个'没成功'",
            )
        }
    }
}
