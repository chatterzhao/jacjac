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
 *    下载解压全程不问任何问题，所以**Server服务端安装脚本可以自动完成它**。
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

    /**
     * Windows 上换成 **psmux**（[psmux/psmux](https://github.com/psmux/psmux) ✓）。
     *
     * ## 为什么（2026-09-26 ✓）
     *
     * **tmux 没有 Windows 版** ✗ —— 它是 POSIX 程序（termios / `forkpty` / Unix socket ✓），
     * 官方 `tmux/tmux-builds` 只发 macOS 与 Linux ✓。想在 Windows 上用真 tmux 只有
     * WSL / MSYS2 两条路 ✓，而那两边的 tmux 管的是**那个 POSIX 环境里的进程** ✗ ——
     * 我们要托管的恰恰是 PowerShell / cmd 会话 ✓，方向正好相反 ✓。
     *
     * psmux 是用 Rust 重写的「Windows 上的 tmux」✓，产物里带 `psmux.exe` / `pmux.exe` /
     * **`tmux.exe`** 三个同体异名的可执行文件 ✓，而且 `tmux -V` 报的是 `tmux 3.3.8` ✓
     *（版本串做成 tmux 形状 ✓ → 已有的版本判断不用改 ✓）。
     *
     * ⚠️ **它是第三方** ✗✓（不是 tmux 官方 ✓）—— 所以：装的是**官方仓库的 release** ✓、
     * 版本**钉在常量里** ✓、装完仍然跑 `tmux -V` 验一遍 ✓（见 [installDetailed] 的最后一步 ✓）。
     *
     * ## 我们真正用到的那些命令，逐条实测过 ✓（2026-09-26，psmux 3.3.8 ✓）
     *
     * `has-session`（不存在 rc=1 ✓）/ `new-session -d -s` ✓ / `set-option`（mouse、status、
     * history-limit ✓）/ `list-windows -F` ✓ / `display-message -p`（`#{pane_current_path}`、
     * `#{pane_current_command}` ✓）/ `send-keys -l` + `Enter` ✓（**capture-pane 能读回注入的文字** ✓）/
     * `capture-pane -p -e` ✓ / `new-window -n` + `select-window` ✓ / `send-keys C-c` ✓ /
     * `kill-session` ✓ —— 而且**无效目标一律非零退出** ✓（`psmux: can't find pane/window` ✓），
     * 不会静默落到当前窗口 ✓（这一点对我们是硬要求 ✓）。
     */
    const val PSMUX_REPO = "psmux/psmux"

    /** psmux 的版本**钉死** ✓ —— 第三方二进制，不允许"今天装出来和昨天不一样" ✓。 */
    const val PSMUX_TAG = "v3.3.8"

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
     * Windows 走 **psmux** ✓（见 [PSMUX_REPO] ✓），产物名是
     * `psmux-v<版本>-windows-x64.zip` ✓（**带 `v`** ✓ —— 和 tmux 那条正好相反 ✗✓，
     * 两个都记在这儿，免得下次凭印象拼错 ✗）。
     *
     * 返回 null 表示这个平台官方没有构建。
     */
    internal fun assetName(tag: String, os: String, arch: String): String? {
        val version = tag.removePrefix("v")
        if (version.isEmpty()) return null

        val windows = os.startsWith("Windows", ignoreCase = true)
        val osSeg = when {
            os.startsWith("Mac", ignoreCase = true) -> "macos"
            os.startsWith("Linux", ignoreCase = true) -> "linux"
            windows -> "windows"
            else -> return null
        }
        // 各家报的架构名不一样，归一到官方用的两种
        val archSeg = when (arch.lowercase()) {
            "arm64", "aarch64" -> if (windows) "arm64" else "arm64"
            "x86_64", "amd64" -> if (windows) "x64" else "x86_64"
            else -> return null
        }
        // Windows：psmux 的命名是 `psmux-v3.3.8-windows-x64.zip`（**版本带 v** ✓）
        if (windows) return "psmux-v$version-$osSeg-$archSeg.zip"
        return "tmux-$version-$osSeg-$archSeg.tar.gz"
    }

    /** 某个平台该问哪个仓库（Windows 是 psmux ✓，其余是 tmux 官方 ✓）。 */
    internal fun repoFor(os: String): String =
        if (os.startsWith("Windows", ignoreCase = true)) PSMUX_REPO else BUILDS_REPO

    /** 某个 tag 下这个平台的下载地址（**仓库按平台挑** ✓：Windows 是 psmux ✓）。 */
    internal fun downloadUrl(
        tag: String,
        asset: String,
        os: String = System.getProperty("os.name").orEmpty(),
    ): String = "https://github.com/${repoFor(os)}/releases/download/$tag/$asset"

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
     *
     * ⚠️ **Windows 上不问"最新版"** ✗✓（2026-09-26 ✓）：那边装的是**第三方** psmux ✓，
     * 版本钉死在 [PSMUX_TAG] ✓ —— 第三方二进制"今天装出来和昨天不一样"是不能接受的 ✓；
     * 顺带也省掉一次网络请求 ✓（这台机器上 `api.github.com` 常常连不上 ✓）。
     */
    fun plan(
        os: String = System.getProperty("os.name").orEmpty(),
        arch: String = System.getProperty("os.arch").orEmpty(),
    ): Plan? {
        if (!supported(os, arch)) return null

        if (os.startsWith("Windows", ignoreCase = true)) {
            val asset = assetName(PSMUX_TAG, os, arch) ?: return null
            return Plan(PSMUX_TAG, asset, downloadUrl(PSMUX_TAG, asset, os))
        }

        val tag = runCatching {
            val out = ProcessBuilder(
                "curl", "-fsSL", "--max-time", "30",
                "https://api.github.com/repos/$BUILDS_REPO/releases/latest",
            ).redirectErrorStream(true).start()
                .inputStream.bufferedReader().readText()
            Regex(""" "tag_name"\s*:\s*"([^"]+)"""".trim()).find(out)?.groupValues?.get(1)
        }.getOrNull() ?: return null

        val asset = assetName(tag, os, arch) ?: return null
        return Plan(tag, asset, downloadUrl(tag, asset, os))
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
                // 带许可证的那个 tar.gz 不算 ✓；Windows 上捎带的是 psmux 的 zip ✓
                (n.startsWith("tmux-") && n.endsWith(".tar.gz") && !n.contains("LICENSES")) ||
                    (n.startsWith("psmux-") && n.endsWith(".zip", ignoreCase = true))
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

            // Windows 那份是个 **zip** ✓（psmux ✓），而且里面**没有** "可执行位"这回事 ✓；
            // 其余平台是官方 tmux 的 tar.gz ✓。两条路的落点都是同一个 `target` ✓。
            val isZip = tarball.fileName.toString().endsWith(".zip", ignoreCase = true)
            if (isZip) {
                val err = extractZip(tarball, tmp)
                if (err != null) return InstallResult(null, "解压失败（$err，来自 $from）")
            } else {
                val untar = ProcessBuilder("tar", "xzf", tarball.toString(), "-C", tmp.toString())
                    .redirectErrorStream(true).start()
                val untarExit = untar.waitFor()
                val untarErr = untar.inputStream.bufferedReader().readText().trim().takeLast(200)
                if (untarExit != 0) {
                    return InstallResult(null, "解压失败（tar $untarExit，来自 $from）：$untarErr")
                }
            }

            // 官方包里就一个 `tmux`；psmux 的 zip 里有 psmux.exe / pmux.exe / tmux.exe 三个同名程序 ✓
            val wanted = if (isZip) "tmux.exe" else "tmux"
            val extracted = tmp.resolve(wanted)
            if (!Files.isRegularFile(extracted)) {
                return InstallResult(null, "解压出来没有 $wanted 这个文件（来自 $from）")
            }

            Files.createDirectories(target.parent)
            Files.move(extracted, target, StandardCopyOption.REPLACE_EXISTING)
            makeExecutable(target)

            // ⭐ Windows 上把别名也放好 ✓✓（2026-09-27 加 ✓）。
            //   psmux 的 zip 里本来就带齐了三个名字 ✓，但**我们只装主名那一份** ✓ ——
            //   别名由我们复制出来 ✓（逐字节相同 ✓，省得包里/盘上各躺三份 ✗，
            //   见 Tmux.aliases 的注释 ✓）。
            //
            //   判据用**平台**而不是"文件名带 .exe" ✗✓：后者只是碰巧在这台机器上成立 ✓，
            //   换个平台（或者测试里传了个 .exe 名字 ✓）就会做出错误的决定 ✓。
            if (Tmux.isWindows()) {
                val made = installAliases(target)
                if (made.isNotEmpty()) {
                    // 记账 ✓：别名失败不影响可用性 ✓，但"到底放成没放成"得能从日志看出来 ✓
                    //（不打印的话，用户敲 `tmux` 失败时我们只能猜 ✗）。
                    println("[daemon] 会话工具别名已放好：${made.joinToString("、") { it.fileName.toString() }}")
                }
            }

            // 许可证跟着二进制一起放 ✓（psmux 是第三方，许可证更要留痕 ✓）
            runCatching {
                val license = (tmp.toFile().listFiles() ?: emptyArray())
                    .firstOrNull { it.isFile && it.name.startsWith("LICENSE", ignoreCase = true) }
                if (license != null) {
                    Files.move(
                        license.toPath(),
                        target.resolveSibling("${target.fileName}.LICENSE.txt"),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }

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

    /**
     * 光把**别名**补齐 ✓✓（2026-09-27 加 ✓）—— 给"已经装好了"那条路用 ✓。
     *
     * 为什么单独要一个入口 ✗✓：`DepsCli.install` 在"已经装好"时**跳过了下载** ✓，
     * 于是新加的别名校验根本没机会跑 ✗ → 老用户的机器上永远只有旧名字 ✓。
     * 而"装好了却敲不出来"正是最难查的那类 ✗。
     *
     * **幂等** ✓：别名已存在就覆盖成同一份内容 ✓（主名那份没变时，字节完全一样 ✓），
     * 所以每次启动都调也不会越跑越乱 ✓。
     *
     * 非 Windows 平台上是空操作 ✓（那边没有别名这回事 ✓）。
     *
     * @return 真正新放好的路径 ✓（空 = 该有的都有了、或主名那份不在这儿 ✓）
     */
    fun ensureAliases(home: Path = Path.of(System.getProperty("user.home"))): List<Path> {
        if (!Tmux.isWindows()) return emptyList()
        // 认**托管目录里现有的任何一个名字** ✓（老的 `tmux.exe` 也算 ✓）——
        // 拿它当源去复制 ✓，这样"主名还没改名"的机器也能被补齐 ✓。
        val source = Tmux.managedCandidates(home, windows = true)
            .firstOrNull { Files.isRegularFile(it) }
            ?: return emptyList()
        return installAliases(source)
    }

    /** 跑一下 `tmux -V`，确认这份二进制真的能用。 */
    private fun runs(bin: Path): Boolean = runCatching {
        ProcessBuilder(bin.toAbsolutePath().toString(), "-V")
            .redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    /**
     * 把主名那份**复制**成别名 ✓（Windows 上 `pmux.exe` / `tmux.exe` ✓）。
     *
     * 为什么是复制而不是符号链接 ✗✓：Windows 上建符号链接要么需要管理员
     * （`SYMBOLIC_LINK_FLAG` 的那个要求 ✓），要么得开发者模式 ✓ ——
     * 而"装个会话工具"绝不该跟用户要权限 ✓（这条在 [installDetailed] 的取舍里已经定过 ✓）。
     * 硬链接倒是不要权限 ✓，但**跨卷不行** ✗，而且 NTFS 之外的盘符上不一定有 ✓ ——
     * 为 7 MB 的磁盘去换一类难查的失败，不划算 ✓。
     *
     * 失败**不影响安装** ✓（主名好好的就能用 ✓）：别名只是顺手 ✓，
     * 所以这里吞掉异常 ✓，但把结果返回给调用方**记账** ✓（不闷着 ✗）。
     */
    private fun installAliases(target: Path): List<Path> {
        val parent = target.parent ?: return emptyList()
        val stem = target.fileName.toString().removeSuffix(".exe")
        // ⚠️ **主名与别名一视同仁** ✗✓（2026-09-27 实测纠正 ✓）：
        // 第一版只用 [Tmux.aliases] 当清单 ✓ → 在老机器上（源是 `tmux.exe` ✓）
        // 只会补出 `pmux.exe` ✗，**`psmux.exe` 反而没补** ✓✓ ——
        // 而 `psmux` 正是我们要主推、也是 [Tmux.displayName] 对用户说的那个名字 ✓。
        // 结果就是用户敲 `psmux` 仍然"没这个命令" ✗（正是这次要根治的那类 ✗）。
        // 所以清单 = 主名 + 别名 ✓，去掉和源**同一个**的那个 ✓（自己复制自己没意义 ✓）。
        val wanted = (listOf(Tmux.managedName(windows = true)) + Tmux.aliases(windows = true))
            .filter { !it.equals(stem, ignoreCase = true) }
        return wanted.mapNotNull { name ->
            val dest = parent.resolve("$name.exe")
            runCatching {
                Files.copy(target, dest, StandardCopyOption.REPLACE_EXISTING)
                dest
            }.getOrNull()
        }
    }

    /**
     * 把 psmux 的 zip 解开到 [into]。
     *
     * 用 `java.util.zip`（纯 JVM ✓）而不是去 shell 调 `unzip`/`tar` ✗ ——
     * Windows 的 Git Bash 里**默认没有 `unzip`** ✓（这个仓库已经为同一件事踩过两次 ✗），
     * 而解压这点活没必要让用户先去装个工具 ✓。
     *
     * 只解**顶层文件** ✓（那个 zip 是平的 ✓），顺带把名字里的目录部分剥掉 ✓。
     * 返回 null 表示成功，否则是给用户看的原因 ✓。
     */
    private fun extractZip(zip: Path, into: Path): String? = runCatching {
        java.util.zip.ZipInputStream(Files.newInputStream(zip)).use { zin ->
            var entry = zin.nextEntry
            var took = 0
            while (entry != null) {
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && name.isNotEmpty()) {
                    val out = into.resolve(name)
                    Files.newOutputStream(out).use { zin.copyTo(it) }
                    took++
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
            if (took == 0) return "zip 里一个文件都没有"
        }
        null
    }.getOrElse { "zip 解开时出错：${it.message ?: it::class.simpleName}" }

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
