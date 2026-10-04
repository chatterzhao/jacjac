package dev.aircontrol.daemon.terminal

import dev.aircontrol.daemon.setup.ShellConfig
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * 把一套**推荐的 tmux 设置**给用户安排上。
 *
 * ## 为什么要有这个
 *
 * 装完 tmux 不等于好用。默认配置下：鼠标滚动不生效（手机上翻不了历史）、
 * 回滚只有 2000 行、ESC 有半秒延迟（TUI 的 CLI 会明显发钝）。
 * 用户不会自己去查这些 —— 所以**我们替他配好**。
 *
 * ## 怎么放（两个文件，各管一件事）
 *
 * 1. **我们自己的设置文件**：`~/.aircontrol/tmux.conf`
 *    —— 内容归我们，可以随版本更新、也能一键移除。
 * 2. **用户 tmux 配置里的一个标记块**：只有一行 `source-file ~/.aircontrol/tmux.conf`
 *
 * 这样做的好处：用户的配置里**只多两行标记 + 一行 source**，其余一个字节不动；
 * 而且要改设置时改的是**我们自己那个文件**，不用再动用户的配置。
 * 标记块那套逻辑直接复用 [ShellConfig] 的 —— 它已经踩过幂等、备份、原子写的坑。
 *
 * ## ⚠️ 只放「对所有人都更好」的通用项
 *
 * 这个文件是**全局**生效的（用户的 tmux 会话也读它）。所以：
 *   - ✅ `mouse on` / `history-limit` / `escape-time` / `mode-keys vi` —— 通用改进
 *   - ❌ **`status off`** —— 那是**只给 AirControl 会话**的（手机界面上不该出现
 *     tmux 的 UI），放进全局会把**用户自己的状态栏也关掉**。它由
 *     [TmuxSession.configureSession] 按会话设。
 */
object TmuxConfig {

    /** 我们自己的设置文件，相对 home。 */
    const val SETTINGS_RELATIVE = ".aircontrol/tmux.conf"

    /** 我们要用户 source 的那一行。 */
    private const val SOURCE_LINE = "source-file ~/.aircontrol/tmux.conf"

    fun settingsPath(home: Path): Path = home.resolve(SETTINGS_RELATIVE)

    /**
     * 用户的 tmux 配置该写哪个文件。
     *
     * 优先**已经存在的**那个 —— 用户在用哪个就接着用哪个，不另起一个让他困惑。
     * 两个都不存在时用 `~/.tmux.conf`（tmux 一直认这个，最通用）。
     */
    internal fun targetConfig(home: Path): Path {
        val xdg = home.resolve(".config/tmux/tmux.conf")
        if (Files.isRegularFile(xdg)) return xdg
        val classic = home.resolve(".tmux.conf")
        if (Files.isRegularFile(classic)) return classic
        return classic
    }

    /**
     * 我们推荐的设置。
     *
     * 每一项都是冲着「默认配置下会让人难受的地方」来的，注释里写了为什么。
     */
    internal fun settings(): String = """
        # ─────────────────────────────────────────────────────────────────────
        # AirControl 推荐的 tmux 设置
        #
        # 这个文件由 AirControl 生成并维护，**你改它会被覆盖**。
        # 想改就把它从你的 tmux 配置里 source 掉，或者直接删掉那两行标记。
        #
        # 这里放的都是「对所有人都更好」的通用项。只给 AirControl 会话用的设置
        # （比如关掉状态栏）不在这儿 —— 那是按会话设的，不会动到你自己的会话。
        # ─────────────────────────────────────────────────────────────────────

        # 鼠标/触摸滚动、点选窗格。**手机上翻历史全靠它** ——
        # 不开的话滚轮事件被 pane 里的程序吃掉，根本翻不动。
        set -g mouse on

        # 历史行数。默认只有 2000 行，往上翻两下就到底了。
        set -g history-limit 50000

        # ESC 的等待时间。默认 500ms 是为了兼容古老终端，代价是 vim / TUI 类 CLI
        # 按 ESC 要顿一下才响应。10ms 在现代终端上完全够用。
        set -g escape-time 10

        # 让 tmux 内部的 TERM 支持 256 色。默认给的是 plain `screen`（16 色），
        # CLI 出来的东西会灰扑扑的。
        set -g default-terminal "screen-256color"

        # 焦点变化事件要转发给 pane 里的程序（一些 TUI 靠它判断窗口是否激活）
        set -g focus-events on

        # copy-mode 里用 vim 键位（j/k 翻页、/ 搜索）
        setw -g mode-keys vi

        # 滚到历史的**底部**时自动退回实时画面。
        #
        # 默认行为是一旦进了 copy-mode 就得按 q 才出来。手机上滑了半天想回到
        # "现在"，却要先找到 q 键 —— 很别扭。这条让它滚到底就自己回去。
        bind -n WheelUpPane if-shell -F -t = "#{mouse_any_flag}" "send-keys -M" "if -Ft= '#{pane_in_mode}' 'send-keys -M' 'select-pane -t=; copy-mode -e; send-keys -M'"
    """.trimIndent() + "\n"

    /** 一次安排的结果。 */
    data class ApplyResult(
        val settingsWritten: Path?,
        val configFile: Path,
        val configChanged: Boolean,
        val backup: Path?,
        val note: String,
    )

    /**
     * 把设置落盘，并在用户的 tmux 配置里挂上 source。
     *
     * 幂等：重复调用内容不变、不重复备份。用户配置里**只动标记块**。
     */
    fun apply(home: Path): ApplyResult {
        val settingsPath = settingsPath(home)
        Files.createDirectories(settingsPath.parent)
        val body = settings()

        val settingsWritten = if (
            Files.isRegularFile(settingsPath) && Files.readString(settingsPath) == body
        ) {
            null // 内容没变就不动它，也不留备份噪音
        } else {
            atomicWrite(settingsPath, body)
            settingsPath
        }

        val configFile = targetConfig(home)
        // ⚠️ 块**末尾不能带换行** —— [ShellConfig.replaceOrAppendBlock] 的约定是
        // "块本身以 MARK_END 结尾，后面那个换行由它补"。多带一个的话每跑一次就
        // 长出一个空行，而且因为内容"变了"，还会每跑一次生成一个备份。
        // 实测踩到：第二次跑把 .tmux.conf 从 3 行写成 4 行。
        val block = "${ShellConfig.MARK_BEGIN}\n$SOURCE_LINE\n${ShellConfig.MARK_END}"

        if (!Files.isRegularFile(configFile)) {
            Files.createDirectories(configFile.parent)
            Files.writeString(configFile, "$block\n")
            return ApplyResult(settingsWritten, configFile, configChanged = true, backup = null, note = "新建了 tmux 配置")
        }

        val original = ShellConfig.readTextPreservingNewlines(configFile)
        val updated = ShellConfig.replaceOrAppendBlock(original.text, block)
        if (updated == original.text) {
            return ApplyResult(settingsWritten, configFile, configChanged = false, backup = null, note = "已经是配好的")
        }

        val backup = ShellConfig.backup(configFile)
        ShellConfig.atomicWrite(configFile, updated, original.newline)
        return ApplyResult(settingsWritten, configFile, configChanged = true, backup = backup, note = "已把设置接进你的 tmux 配置")
    }

    /**
     * 把标记块从用户配置里摘掉（我们自己那个设置文件留着，用户可能想自己参考）。
     *
     * 与 [apply] 对称，用于"我不想要这套设置了"。
     */
    /**
     * **校验并补齐** ✓✓（2026-10-03 加 ✓ —— 由一次真实故障驱动 ✓）。
     *
     * ## 为什么要它 ✗
     *
     * 实测（2026-10-03 ✓）：用户机器上 `~/.config/tmux/tmux.conf` 里**有**产品插的块 ✓：
     * ```
     *   # >>> airctl managed >>>
     *   source-file ~/.aircontrol/tmux.conf
     *   # <<< airctl managed <<<
     * ```
     * 而 `~/.aircontrol/tmux.conf` **不存在** ✗ ⇒ ★ tmux 每次启动都报
     * `No such file or directory` ✗ —— 看起来像"tmux 的毛病"✗，其实是产品
     * **插了引用却没留下被引用的文件** ✓。
     *
     * ⚠️ 那次【为什么会不在】没查实 ✗（[apply] 的代码是对的 ✓，它会写 ✓）——
     * 所以这里不去猜原因 ✓，而是**每次要用 tmux 之前先校验一遍** ✓：
     * 缺了就补 ✓（[apply] 是幂等的 ✓，块已在时它一个字都不改 ✓）。
     *
     * ## ⚠️ `home` 必须由调用方显式给 ✗✓
     *
     * 这里**不**去读 `user.home` ✗ —— 那会让测试写到真实家目录 ✓✓。
     * 服务那边传 `InstanceHome.path()` ✓（真实场景下它就是 `~` ✓，所以自愈会生效 ✓）；
     * 测试传临时目录 ✓ ⇒ 碰不到用户的 `~` ✓。
     *
     * @return 本来就好 ⇒ `null` ✓；补过了 ⇒ 那次 [apply] 的结果 ✓。
     */
    fun ensureApplied(home: Path): ApplyResult? {
        val settings = settingsPath(home)
        val config = targetConfig(home)
        val settingsOk = Files.isRegularFile(settings)
        val blockOk = runCatching {
            Files.isRegularFile(config) &&
                ShellConfig.readTextPreservingNewlines(config).text.contains(SOURCE_LINE)
        }.getOrDefault(false)
        if (settingsOk && blockOk) return null          // 都好好的 ⇒ 什么都不做 ✓
        return apply(home)                              // 缺哪补哪 ✓（幂等 ✓）
    }

    fun remove(home: Path): Boolean {
        val configFile = targetConfig(home)
        if (!Files.isRegularFile(configFile)) return false
        val original = ShellConfig.readTextPreservingNewlines(configFile)
        val updated = ShellConfig.removeBlock(original.text)
        if (updated == original.text) return false
        ShellConfig.backup(configFile)
        ShellConfig.atomicWrite(configFile, updated, original.newline)
        return true
    }

    private fun atomicWrite(path: Path, body: String) {
        Files.createDirectories(path.parent)
        val tmp = Files.createTempFile(path.parent, ".airctl-tmux", ".tmp")
        Files.writeString(tmp, body)
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
    }
}
