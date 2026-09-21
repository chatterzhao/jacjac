package dev.aircontrol.daemon.terminal

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/**
 * 装一个 tmux —— **下载官方构建，解压到 `~/.aircontrol/bin/`**。
 *
 * ## 为什么是这个路子（而不是 brew / apt）
 *
 * 1. **不用 sudo、不用包管理器**。装在自己家里，**不碰系统目录**，
 *    卸载就是删一个文件。对"帮用户装软件"来说这是最小侵入的做法。
 * 2. **免交互**。`brew install` 慢且要装一大堆依赖；`apt` 要 sudo 密码。
 *    下载解压全程不问任何问题，所以**服务端安装脚本可以自动完成它**。
 * 3. **官方源**。`tmux/tmux-builds` 是 **tmux 组织自己**发的构建
 *    （不是第三方打包站），产物就是单个静态二进制，只依赖系统 libc。
 * 4. 和项目已有的「便携 JRE」是同一个模式 —— `install.sh` 就是这么准备 Java 的。
 *
 * ## 装到哪儿
 *
 * `~/.aircontrol/bin/tmux`，和 `install.sh` 放 `daemon` 的 `bin/` 同一个目录。
 * **不写 PATH** —— PATH 是用户自己管的东西，替他改会污染他所有终端。
 * 所以代码里跑 tmux 一律走 [Tmux.executable]，它认识这个位置。
 *
 * ## 拿不到官方构建时
 *
 * 不是错误。没有 tmux 只是**少几个能力**（见 [Dependency]），不阻塞使用 ——
 * 终端照常开，走 [PtySession.bareShellCommand] 那条降级路。
 */
object TmuxInstaller {

    /** 官方构建仓库。**tmux 组织自己发的**，不是第三方打包。 */
    const val BUILDS_REPO = "tmux/tmux-builds"

    /** 单次操作的总预算。GitHub 在国内可能慢，但也不能无限等。 */
    private const val DOWNLOAD_TIMEOUT_SEC = "240"

    /** 一个可执行的安装方案 —— 只描述"该下哪个文件"，不下载。 */
    data class Plan(val tag: String, val asset: String, val url: String)

    // ── 纯函数部分（能测） ────────────────────────────────────────────────────

    /**
     * 该下哪个产物文件。
     *
     * 命名规则（实测）：tag 是 `v3.7c`，文件是 `tmux-3.7c-<os>-<arch>.tar.gz`
     * —— **文件名里的版本不带 `v`**。踩过一次：拿 tag 原样拼会 404。
     *
     * 返回 null 表示这个平台官方没有构建（Windows 就是 —— 那边本来也没有 tmux）。
     */
    internal fun assetName(tag: String, os: String, arch: String): String? {
        val version = tag.removePrefix("v")
        if (version.isEmpty()) return null

        val osSeg = when {
            os.startsWith("Mac", ignoreCase = true) -> "macos"
            os.startsWith("Linux", ignoreCase = true) -> "linux"
            else -> return null
        }
        // 各家报的架构名不一样，归一到官方用的两种
        val archSeg = when (arch.lowercase()) {
            "arm64", "aarch64" -> "arm64"
            "x86_64", "amd64" -> "x86_64"
            else -> return null
        }
        return "tmux-$version-$osSeg-$archSeg.tar.gz"
    }

    /** 某个 tag 下这个平台的下载地址。 */
    internal fun downloadUrl(tag: String, asset: String): String =
        "https://github.com/$BUILDS_REPO/releases/download/$tag/$asset"

    /** 本机能不能装（**不联网**，只看平台）。 */
    internal fun supported(
        os: String = System.getProperty("os.name").orEmpty(),
        arch: String = System.getProperty("os.arch").orEmpty(),
    ): Boolean = assetName("v0.0", os, arch) != null

    // ── 联网部分 ──────────────────────────────────────────────────────────────

    /**
     * 问 GitHub「最新版是哪个」，拼出下载方案。
     *
     * 返回 null 表示**拿不到**（没网 / 限流 / 平台不支持），调用方照常往下走。
     */
    fun plan(
        os: String = System.getProperty("os.name").orEmpty(),
        arch: String = System.getProperty("os.arch").orEmpty(),
    ): Plan? {
        if (!supported(os, arch)) return null
        val tag = runCatching {
            val out = ProcessBuilder(
                "curl", "-fsSL", "--max-time", "30",
                "https://api.github.com/repos/$BUILDS_REPO/releases/latest",
            ).redirectErrorStream(true).start()
                .inputStream.bufferedReader().readText()
            Regex(""""tag_name"\s*:\s*"([^"]+)"""").find(out)?.groupValues?.get(1)
        }.getOrNull() ?: return null

        val asset = assetName(tag, os, arch) ?: return null
        return Plan(tag, asset, downloadUrl(tag, asset))
    }

    /** 一次安装的结果。**失败必须带原因** —— 不然线上只能看到一个"没成功"。 */
    data class InstallResult(val installed: Path?, val reason: String?) {
        val ok: Boolean get() = installed != null
    }

    /**
     * 包**自己捎带**的那份官方 tmux 构建（`vendor/tmux-*.tar.gz`），没有则 null。
     *
     * ## 为什么优先用它
     *
     * GitHub 在国内时通时断（实测一台国内 Linux 30 秒只拉到 78% 就断了，
     * 另一台直接连不上）。而打包时 CI 在 Azure，拉 GitHub 很快 ——
     * 所以**发版时**就把它捎进包里了（见 `scripts/pack-daemon.sh`）。
     *
     * 于是用户装 tmux **完全不需要网络**。而且包本身已经在 `SHA-256SUMS` 里，
     * 这个二进制跟着一起受校验，不用另立一套清单。
     *
     * 定位方式和 `libaircontrol_capture.dylib` 一样：从 `java.class.path` 反推
     * 发行目录（jar 都在 `<dist>/lib/`，所以退两级就是 `<dist>/`）。
     */
    internal fun bundledTarball(classPath: String? = System.getProperty("java.class.path")): Path? {
        val roots = classPath.orEmpty().split(java.io.File.pathSeparator)
            .filter { it.endsWith(".jar") }
            .mapNotNull { java.io.File(it).parentFile?.parentFile }

        return roots.asSequence()
            .map { it.toPath().resolve("vendor") }
            .filter { Files.isDirectory(it) }
            .flatMap { dir -> (dir.toFile().listFiles() ?: emptyArray()).asSequence() }
            .map { it.toPath() }
            .firstOrNull {
                val n = it.fileName.toString()
                n.startsWith("tmux-") && n.endsWith(".tar.gz") && !n.contains("LICENSES")
            }
    }

    /**
     * 真的去装。
     *
     * **优先用包里捎带的那份**（[bundledTarball]），没有才联网下。
     *
     * 联网那条路用了**重试 + 断点续传**：GitHub 在国内经常是"能连、但很慢、还断"，
     * 实测一台国内 Linux 上 30 秒只拉到 78%（约 26 KB/s）就被截断。
     * `--retry` 配合 `-C -` 能让断掉的那次接着传，而不是从头再来。
     *
     * 全程**不问任何问题**，所以能被 `install.sh` 直接调用。
     */
    fun installDetailed(
        plan: Plan?,
        home: Path = Path.of(System.getProperty("user.home")),
    ): InstallResult {
        val target = Tmux.managed(home)
        val tmp = runCatching { Files.createTempDirectory("airctl-tmux") }.getOrNull()
            ?: return InstallResult(null, "建不了临时目录")

        return try {
            val bundled = bundledTarball()
            val tarball: Path
            val from = if (bundled != null) {
                tarball = bundled
                "包内自带（${bundled.fileName}）"
            } else {
                if (plan == null) return InstallResult(null, "包里没带 tmux，联网也拿不到官方版本号")
                val downloaded = tmp.resolve(plan.asset)
                val dl = ProcessBuilder(
                    "curl", "-fL",
                    "--retry", "5", "--retry-delay", "2", "--retry-all-errors",
                    "-C", "-",                       // 断了接着传，不从头来
                    "--connect-timeout", "20",
                    "--max-time", DOWNLOAD_TIMEOUT_SEC,
                    "-o", downloaded.toString(), plan.url,
                ).redirectErrorStream(true).start()
                val dlExit = dl.waitFor()
                val dlErr = dl.inputStream.bufferedReader().readText().trim().takeLast(200)
                if (dlExit != 0) {
                    return InstallResult(null, "下载失败（curl $dlExit）：$dlErr")
                }
                tarball = downloaded
                "刚从 GitHub 下的（${plan.asset}）"
            }

            // 官方包里就一个 `tmux`
            val untar = ProcessBuilder("tar", "xzf", tarball.toString(), "-C", tmp.toString())
                .redirectErrorStream(true).start()
            val untarExit = untar.waitFor()
            val untarErr = untar.inputStream.bufferedReader().readText().trim().takeLast(200)
            if (untarExit != 0) {
                return InstallResult(null, "解压失败（tar $untarExit，来自 $from）：$untarErr")
            }

            val extracted = tmp.resolve("tmux")
            if (!Files.isRegularFile(extracted)) {
                return InstallResult(null, "解压出来没有 tmux 这个文件（来自 $from）")
            }

            Files.createDirectories(target.parent)
            Files.move(extracted, target, StandardCopyOption.REPLACE_EXISTING)
            makeExecutable(target)

            // **装完必须验一下。** 下到一个坏文件（截断、架构不对）却不报错，
            // 用户拿到的是"装好了但一用就失败"，最难查。
            if (!runs(target)) {
                runCatching { Files.deleteIfExists(target) } // 别留个坏二进制在那儿冒充装好了
                return InstallResult(null, "装好的 tmux 跑不起来（来自 $from）—— 架构不对或被截断")
            }
            InstallResult(target, null)
        } catch (e: Exception) {
            InstallResult(null, "异常：${e.message ?: e::class.simpleName}")
        } finally {
            runCatching { tmp.toFile().deleteRecursively() }
        }
    }

    /** 跑一下 `tmux -V`，确认这份二进制真的能用。 */
    private fun runs(bin: Path): Boolean = runCatching {
        ProcessBuilder(bin.toAbsolutePath().toString(), "-V")
            .redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    private fun makeExecutable(path: Path) {
        runCatching {
            val perms = Files.getPosixFilePermissions(path).toMutableSet()
            perms += PosixFilePermission.OWNER_EXECUTE
            perms += PosixFilePermission.GROUP_EXECUTE
            perms += PosixFilePermission.OTHERS_EXECUTE
            Files.setPosixFilePermissions(path, perms)
        }.onFailure {
            // 非 POSIX 文件系统（Windows）——那边根本走不到这里，忽略
            path.toFile().setExecutable(true)
        }
    }
}
