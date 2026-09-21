package dev.aircontrol.daemon.setup

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * shell 启动配置的安全读写。
 *
 * ## 为什么这个类要写得这么小心
 *
 * 它改的是用户的 **shell 启动脚本**（`~/.zshrc` 之类）——**用户所有终端都读它**。
 * 写坏一个字符，用户打开终端就是一堆报错，而且他多半不知道是我们干的。
 *
 * 所以这个类不做"聪明"的事，只做四件必须的事：
 *
 * 1. **只动自己那一块** —— 用标记围起来，标记之外一个字节都不碰
 * 2. **幂等** —— 重复执行结果相同，不会越写越多
 * 3. **改前备份** —— 用户自己也能回滚
 * 4. **原子写** —— 临时文件 + rename，杜绝"写一半断电把配置毁掉"
 *
 * ## 为什么用 Kotlin 写文件而不是调 `sed`
 *
 * 因为 `sed -i` 在 macOS（BSD）和 Linux（GNU）上**语法不同**：
 * BSD 要 `sed -i ''`，GNU 要 `sed -i`。写错一个，`.zshrc` 就烂了。
 * 直接用 [Files] 读写就完全没有这个问题——**这也是我们不调用任何 shell 命令的原因**。
 *
 * 设计依据见 `docs/setup-and-tools.md` §3.7–§3.9。
 */
object ShellConfig {

    /** 标记块的开始行。**不要改这个字符串**——改了会让已经写过的块认不出来。 */
    const val MARK_BEGIN = "# >>> airctl managed >>>"

    /** 标记块的结束行。 */
    const val MARK_END = "# <<< airctl managed <<<"

    /** 备份文件的后缀。 */
    private const val BACKUP_SUFFIX = ".airctl.bak"

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /**
     * 这台机器上可能要用到的 shell。
     *
     * [configPath] 是相对 home 的路径；`null` 表示该 shell **没有标准启动脚本**
     * （目前只有 cmd 是这样）。
     */
    enum class Shell(val id: String, val displayName: String, val configPath: String?) {
        ZSH("zsh", "zsh", ".zshrc"),
        BASH("bash", "bash", ".bashrc"),
        FISH("fish", "fish", ".config/fish/config.fish"),

        /**
         * PowerShell 的 profile 路径**因平台和版本而异**（Windows PowerShell 5 与
         * PowerShell 7 就不是一个位置），所以要实际去问它，不能写死。
         */
        POWERSHELL("pwsh", "PowerShell", null),

        /**
         * cmd **没有启动脚本**——它靠注册表 `AutoRun`。
         * 改注册表比改文本文件危险得多，所以这里**只报告"它存在"，不做任何写入**。
         */
        CMD("cmd", "cmd", null),
    }

    /** 一次写入的结果。 */
    data class WriteResult(
        /** 实际写入的文件。 */
        val written: List<Path>,
        /** 跳过及原因（如"配置文件不存在，不主动创建"）。 */
        val skipped: List<Pair<Path, String>>,
        /** 备份文件（只在真正改动时产生）。 */
        val backups: List<Path>,
    )

    /**
     * 检测 home 下**实际存在**的 shell 配置文件。
     *
     * **判据是"配置文件存在"，不是"可执行文件在 PATH 里"。**
     * 理由：我们最终要写的是配置文件；PATH 里有 zsh 但用户从不改 `.zshrc` 的情况，
     * 写进去等于白发。反过来 `.zshrc` 存在就说明用户真的在用 zsh。
     *
     * 结果按 [Shell] 的声明顺序返回，保证界面上的顺序稳定。
     */
    fun detectShells(home: Path): List<Shell> =
        Shell.entries.filter { shell ->
            when (shell) {
                Shell.ZSH -> Files.isRegularFile(home.resolve(".zshrc"))
                Shell.BASH -> Files.isRegularFile(home.resolve(".bashrc")) ||
                    Files.isRegularFile(home.resolve(".bash_profile"))
                Shell.FISH -> Files.isRegularFile(home.resolve(".config/fish/config.fish"))
                // PowerShell：**profile 存在就说明用户真的在用**——
                // 和 zsh 那条判据（看配置文件在不在）一致。
                // 不存在就不列出来：我们不去替人创建 profile。
                Shell.POWERSHELL -> POWERSHELL_PROFILE_CANDIDATES
                    .any { Files.isRegularFile(home.resolve(it)) }
                // cmd 靠注册表，本模块不处理——永远不列出来。
                Shell.CMD -> false
            }
        }

    /**
     * 在 [detectShells] 的基础上，额外允许调用方显式指定要处理的 shell。
     *
     * 用途：PowerShell / cmd 这类"没有现成配置文件"的，要靠实际探测它们的可执行文件
     * 来决定要不要出现在列表里，而那个探测不属于这个类的职责（它只管文件读写）。
     */
    fun resolveConfigPath(home: Path, shell: Shell): Path? = when (shell) {
        Shell.ZSH -> home.resolve(".zshrc")
        // macOS 上 bash 的交互式启动文件是 .bash_profile，Linux 上是 .bashrc。
        // 两个都存在时优先 .bashrc（用户自己的习惯），否则用存在的那一个，
        // 都不存在时不主动创建——避免凭空给用户造一个配置文件出来。
        Shell.BASH -> {
            val rc = home.resolve(".bashrc")
            val profile = home.resolve(".bash_profile")
            when {
                Files.isRegularFile(rc) -> rc
                Files.isRegularFile(profile) -> profile
                else -> rc
            }
        }
        Shell.FISH -> home.resolve(".config/fish/config.fish")

        // PowerShell 的 profile 路径**因版本和平台而异**，不能写死：
        //   Windows PowerShell 5.x → Documents/WindowsPowerShell/…
        //   PowerShell 7+          → Documents/PowerShell/…
        //   非 Windows 上的 pwsh   → .config/powershell/…
        // 所以按已知候选逐个看，**存在哪个用哪个**。
        // 都不存在就返回 null——和别的 shell 一样，**不主动创建**配置文件。
        Shell.POWERSHELL -> POWERSHELL_PROFILE_CANDIDATES
            .map { home.resolve(it) }
            .firstOrNull { Files.isRegularFile(it) }

        // cmd **没有启动脚本**，它靠注册表 `AutoRun`。
        // 改注册表比改文本文件危险得多（写坏了影响所有 cmd 会话，
        // 而且没有"备份文件"这种东西可回滚），所以**不做**——
        // 返回 null 让调用方明确跳过，而不是悄悄尝试。
        Shell.CMD -> null
    }

    /** PowerShell profile 的已知位置，按"更可能"排序。 */
    private val POWERSHELL_PROFILE_CANDIDATES = listOf(
        "Documents/PowerShell/Microsoft.PowerShell_profile.ps1",          // pwsh 7+ (Windows)
        "Documents/WindowsPowerShell/Microsoft.PowerShell_profile.ps1",   // Windows PowerShell 5
        ".config/powershell/Microsoft.PowerShell_profile.ps1",            // pwsh (macOS/Linux)
    )

    /**
     * 把 [aliases] 写进 [shells] 各自的配置文件的**标记块**。
     *
     * **幂等**：同一个 shell 写一百遍，结果和写一遍一样——因为我们整块替换，
     * 而不是往里追加。
     *
     * [aliases] 是**完整的别名行**（如 `alias airctl-dsh-ds-flash-auto='...'`），
     * 这个类不解析它们的语义，只负责安全地搬运文本。
     *
     * 返回每个文件的结果；**任何一个文件写失败都会抛异常**——
     * 因为"部分成功"在用户看来就是"有时行有时不行"，比直接报错更难查。
     */
    fun writeAliases(home: Path, shells: List<Shell>, aliases: List<String>): WriteResult {
        // **别名列表为空 = 应该把整块删掉**，而不是写一个空壳。
        //
        // 这是实测抓到的：删掉最后一个档案后，.zshrc 里留下
        //     # >>> airctl managed >>>
        //     # <<< airctl managed <<<
        // 两行孤零零的注释。用户看到会以为是垃圾，而且下次"到底有没有生效"
        // 也说不清。文档里本来就写了"区块空了整块删掉"，这里补上。
        if (aliases.isEmpty()) return removeAliases(home, shells)

        val body = buildBlock(aliases)
        val written = mutableListOf<Path>()
        val skipped = mutableListOf<Pair<Path, String>>()
        val backups = mutableListOf<Path>()

        for (shell in shells) {
            val path = resolveConfigPath(home, shell)
            if (path == null) {
                skipped.add(home.resolve(shell.id) to "该 shell 的配置路径需要运行时探测，本模块不处理")
                continue
            }
            if (!Files.isRegularFile(path)) {
                // **不主动创建**。用户没在用这个 shell，凭空造一个配置文件出来
                // 是一种我们不该做的"贴心"。
                skipped.add(path to "配置文件不存在，不主动创建")
                continue
            }

            val original = readTextPreservingNewlines(path)
            val updated = replaceOrAppendBlock(original.text, body)
            if (updated == original.text) {
                // 内容没变——**不写、不备份**。重复保存不该产生任何副作用。
                written.add(path)
                continue
            }

            backup(path)?.let { backups.add(it) }
            atomicWrite(path, updated, original.newline)
            written.add(path)
        }

        return WriteResult(written, skipped, backups)
    }

    /**
     * 把我们写过的标记块**整块删掉**（含标记本身），不留两行孤零零的注释。
     *
     * 块不存在时不动文件、不备份、不报错——"已经没有"就是"已经不在了"。
     */
    fun removeAliases(home: Path, shells: List<Shell>): WriteResult {
        val written = mutableListOf<Path>()
        val skipped = mutableListOf<Pair<Path, String>>()
        val backups = mutableListOf<Path>()

        for (shell in shells) {
            val path = resolveConfigPath(home, shell)
            if (path == null) {
                skipped.add(home.resolve(shell.id) to "该 shell 的配置路径需要运行时探测")
                continue
            }
            if (!Files.isRegularFile(path)) {
                skipped.add(path to "配置文件不存在")
                continue
            }

            val original = readTextPreservingNewlines(path)
            val updated = removeBlock(original.text)
            if (updated == original.text) {
                written.add(path)
                continue
            }

            backup(path)?.let { backups.add(it) }
            atomicWrite(path, updated, original.newline)
            written.add(path)
        }

        return WriteResult(written, skipped, backups)
    }

    // ── 内部：块操作 ──────────────────────────────────────────────────────────

    /** 生成标记块。**块内只有别名行**，前后各留一个换行。 */
    internal fun buildBlock(aliases: List<String>): String = buildString {
        appendLine(MARK_BEGIN)
        aliases.forEach { appendLine(it) }
        append(MARK_END)
    }

    /**
     * 有则整块替换，无则追加到末尾。
     *
     * 用**字面量查找**而不是正则——标记里有 `>` 和空格，
     * 走正则要转义一串字符，而转义出错的表现是"块认不出来、于是又追加一块"，
     * 那正好破坏了幂等。字面量查找没有这个风险。
     */
    internal fun replaceOrAppendBlock(original: String, block: String): String {
        val begin = original.indexOf(MARK_BEGIN)
        val end = original.indexOf(MARK_END)

        if (begin >= 0 && end >= 0 && end > begin) {
            // 找到完整的块：替换它（连同后面的换行，避免留下一行空行）
            var after = end + MARK_END.length
            while (after < original.length && (original[after] == '\n' || original[after] == '\r')) after++
            return original.substring(0, begin) + block + "\n" + original.substring(after)
        }

        if (begin >= 0 || end >= 0) {
            // **只有一半**——说明上次写到一半被打断了（或用户手改坏了）。
            // 这种情况不能猜：把残留标记清掉，然后重新追加一个干净的块。
            // 清掉的是"我们自己写的标记"，不是用户的内容。
            val cleaned = original
                .replace(MARK_BEGIN, "")
                .replace(MARK_END, "")
                .trimEnd('\n', '\r', ' ', '\t')
            return if (cleaned.isEmpty()) block + "\n" else cleaned + "\n" + block + "\n"
        }

        // 完全没有：追加。**注意原文件末尾可能没有换行**，得先补一个，
        // 否则我们的标记会和用户的最后一行粘在一起。
        val base = if (original.isEmpty() || original.endsWith("\n")) {
            original
        } else {
            original + "\n"
        }
        return base + block + "\n"
    }

    /** 整块删除。找不到完整块时原样返回。 */
    internal fun removeBlock(original: String): String {
        val begin = original.indexOf(MARK_BEGIN)
        val end = original.indexOf(MARK_END)
        if (begin < 0 || end < 0 || end <= begin) return original

        // 连同块**前面**的空白行一起删——否则每删一次就多留一行空行。
        var start = begin
        while (start > 0 && (original[start - 1] == '\n' || original[start - 1] == '\r')) start--
        // 如果前面还有内容，保留一个换行作为分隔
        if (start > 0) start++

        var after = end + MARK_END.length
        while (after < original.length && (original[after] == '\n' || original[after] == '\r')) after++

        return original.substring(0, start) + original.substring(after)
    }

    // ── 内部：文件读写 ────────────────────────────────────────────────────────

    /** 读文件时记下它用的行尾，写回时保持一致——不把用户的 LF 悄悄换成 CRLF。 */
    internal data class Text(val text: String, val newline: String)

    internal fun readTextPreservingNewlines(path: Path): Text {
        val raw = Files.readString(path, StandardCharsets.UTF_8)
        // 统一成 \n 处理，写回时再还原。这样"块查找"不用同时考虑两种行尾。
        val newline = if (raw.contains("\r\n")) "\r\n" else "\n"
        return Text(raw.replace("\r\n", "\n"), newline)
    }

    /**
     * 备份到 `<文件名>.airctl.bak`。
     *
     * **只在首次备份**：已经存在就不覆盖——否则用户改了几次之后，
     * 备份里剩的是"上一次改动前"，而不是"我们动手前"的原始状态。
     * 用户要的是后者。
     */
    internal fun backup(path: Path): Path? = runCatching {
        val bak = path.resolveSibling(path.fileName.toString() + BACKUP_SUFFIX)
        if (Files.exists(bak)) return@runCatching null
        Files.copy(path, bak, StandardCopyOption.COPY_ATTRIBUTES)
        bak
    }.getOrNull()

    /**
     * 原子写。
     *
     * **必须是"临时文件 + ATOMIC_MOVE"，不能直接写目标文件。**
     * 直接写的话，写到一半断电/被杀，用户的 `.zshrc` 就是半截——
     * 那是所有终端都打不开的故障。rename 在同一文件系统上是原子的，
     * 所以要么是旧的，要么是新的，不存在中间态。
     *
     * 临时文件放在**同一个目录**（不是 /tmp）——跨文件系统的 rename 不原子。
     */
    internal fun atomicWrite(path: Path, normalized: String, newline: String) {
        val dir = path.parent ?: error("配置文件没有父目录：$path")
        val tmp = Files.createTempFile(dir, ".airctl-", ".tmp")
        try {
            val out = if (newline == "\r\n") normalized.replace("\n", "\r\n") else normalized
            Files.writeString(tmp, out, StandardCharsets.UTF_8)
            // 尽量保留原文件的权限位（.zshrc 一般无所谓，但保持一致没坏处）
            runCatching {
                val perms = Files.getPosixFilePermissions(path)
                Files.setPosixFilePermissions(tmp, perms)
            }
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }

    /** 备份文件名（给界面展示用）。 */
    fun backupPathOf(path: Path): Path = path.resolveSibling(path.fileName.toString() + BACKUP_SUFFIX)

    @Suppress("unused")
    private fun stamp(): String = LocalDateTime.now().format(STAMP)
}
