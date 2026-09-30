package dev.aircontrol.daemon.terminal

import dev.aircontrol.daemon.InstanceHome

import dev.aircontrol.daemon.protocol.SessionInfo
import java.io.File

/**
 * 会话档案：记住「哪个会话跑的是什么应用、在哪个目录」。
 *
 * ## 为什么需要
 *
 * tmux 会话**重启机器后就没了**。但用户想的是「我上次那个活儿接着干」——
 * 光把 tmux 重建出来不够，还得：
 * 1. 起在**原来那个目录**（不在原目录，CLI 读不到工程，等于重开一个空壳）
 * 2. 起**原来那个 CLI**（上次用 Claude Code，这次不该给他开个 zsh）
 * 3. 带上该 CLI 自己的「接着上次」参数（见 [RESUME_ARGS]）
 *
 * ## 边界：只记启动参数，不碰对话
 *
 * 记的是 `command` / `cwd` / 时间戳——**都是我们启动它时本来就知道的东西**。
 * 不读 CLI 的会话存储、不解析对话内容。
 *
 * 顺带一个好处：**正因如此，我们不需要记 CLI 的 session id**。
 * Claude Code 的 `--continue` 按**目录**恢复最近一次对话，Codex 的
 * `resume --last` 同理——目录记对了就够了。
 * （要精确到「某一次」才需要 id，那得读它的私有存储格式，**那是另一端的东西，越界**。）
 *
 * ## 存储
 *
 * 纯文本 TSV 放在 `~/.aircontrol/sessions.tsv`。
 * 坏行跳过——一条脏数据不该毁掉整份档案。
 */
class SessionRegistry(private val file: File = defaultFile()) {

    /** 一条会话档案。[command] 为空表示我们不知道它跑的是什么（用户自己起的会话）。 */
    data class Record(
        val name: String,
        val command: String,
        val cwd: String,
        val createdAt: Long,
        val lastSeenAt: Long,
    )

    companion object {
        /**
         * 各 CLI 的**重开方式**——怎么让用户接着上次那段对话。
         *
         * ## 为什么不记 session id
         *
         * 记 id 要读 CLI 自己的会话存储格式（如 Claude Code 的
         * `~/.claude/projects/<目录>/<id>.jsonl`）——**那是另一端的东西，越界**。
         * 而且记了也只能"恢复某一次"，用户未必想接着那一次。
         *
         * ## 所以：把选择权交给 CLI 和用户
         *
         * 我们只负责**把 CLI 起来、并告诉它"我要接着上次"**，
         * 剩下的由 CLI 弹它自己的选择器、**用户自己挑**：
         *
         * | CLI | 方式 | 依据 |
         * |---|---|---|
         * | Claude Code | 启动后敲斜杠命令 `/resume` | `claude --help` 里写着 `/resume picker` |
         * | Codex | 直接起子命令 `codex resume` | `codex --help` 里写着 picker by default |
         *
         * 表里没有的 CLI **就不做恢复**、原样重开——**不认识的不猜**。
         */
        data class ReopenSpec(
            /** 追加到启动命令后面的参数（Codex 这种子命令式）。 */
            val args: List<String> = emptyList(),
            /** 启动之后要敲进去的斜杠命令（Claude Code 这种）。 */
            val slashCommand: String? = null,
        )

        val REOPEN_SPECS: Map<String, ReopenSpec> = mapOf(
            "claude" to ReopenSpec(slashCommand = "/resume"),
            "codex" to ReopenSpec(args = listOf("resume")),
        )

        /** 从一条命令里取出可执行文件名（`/usr/local/bin/claude -p x` → `claude`）。 */
        fun executableOf(command: String): String =
            command.trim().substringBefore(' ').substringAfterLast('/')

        fun defaultFile(): File =
            InstanceHome.file("sessions.tsv")
    }

    private val sep = '\t'

    /** 读全部档案，最近见过的在前。读不到返回空表，绝不抛。 */
    fun all(): List<Record> = runCatching {
        if (!file.isFile) return emptyList()
        file.readLines()
            .mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val p = line.split(sep)
                // ⚠️ **必须恰好 5 段**，不能只判"至少 3 段"。
                //
                // 字段里的 `\t`/`\n` 假造出来的行也会满足 `>= 3`，
                // 于是一条伪造记录就能混进档案，而 reopen 会**执行**档案里的命令。
                if (p.size != 5) return@mapNotNull null
                val created = p[3].toLongOrNull() ?: return@mapNotNull null
                val seen = p[4].toLongOrNull() ?: return@mapNotNull null
                Record(
                    name = p[0],
                    command = p[1],
                    cwd = p[2],
                    createdAt = created,
                    lastSeenAt = seen,
                )
            }
            .sortedByDescending { it.lastSeenAt }
    }.getOrDefault(emptyList())

    /**
     * 去掉会破坏行/列结构的字符。
     *
     * [command] 来自Client客户端（`open_agent`），[cwd]/[name] 也可能带外部文本；
     * 落盘时用 `\t`/`\n` 分隔，字段里混进同样的字符就会**凭空多出记录**，
     * 而档案里的命令后面会被 `reopen` 拿去执行 —— 所以这里必须清干净。
     */
    private fun sanitizeField(raw: String): String =
        raw.filterNot { it == '\t' || it == '\n' || it == '\r' || it.isISOControl() }.take(512)

    fun find(name: String): Record? = all().firstOrNull { it.name == name }

    /**
     * 记一条。同名已存在则保留原 [Record.createdAt]（会话是"同一个"），只更新其余字段。
     *
     * [command] 传空串表示"这次不知道"——**不要把已有的覆盖成空**：
     * 那会把唯一有用的信息弄丢（用户自己起的会话，我们只知道名字，不能把上次记的命令擦掉）。
     */
    fun remember(name: String, command: String?, cwd: String?, now: Long = System.currentTimeMillis()) {
        if (name.isBlank()) return
        val kept = find(name)
        val merged = Record(
            name = name,
            command = command?.takeIf { it.isNotBlank() } ?: kept?.command.orEmpty(),
            cwd = cwd?.takeIf { it.isNotBlank() } ?: kept?.cwd.orEmpty(),
            createdAt = kept?.createdAt?.takeIf { it > 0 } ?: now,
            lastSeenAt = now,
        )
        val next = (all().filterNot { it.name == name } + merged)
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(
                next.joinToString("\n") {
                    listOf(
                            sanitizeField(it.name),
                            sanitizeField(it.command),
                            sanitizeField(it.cwd),
                            it.createdAt.toString(),
                            it.lastSeenAt.toString(),
                        ).joinToString(sep.toString())
                },
            )
            // ⚠️ 这个文件里存着**完整命令行和工作目录**（常带路径、参数、有时还有凭据），
            // 而同一目录下 devices.tsv / perm-code.tsv / hook-token 都是 0600。
            // 不收敛权限的话，同机其他账号、备份和同步工具都能读到。
            runCatching {
                java.nio.file.Files.setPosixFilePermissions(
                    file.toPath(),
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
                )
            }
        }
    }

    /** 删掉一条（用户在 App 里"忘掉这个会话"）。 */
    fun forget(name: String) {
        val next = all().filterNot { it.name == name }
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(
                next.joinToString("\n") {
                    listOf(
                            sanitizeField(it.name),
                            sanitizeField(it.command),
                            sanitizeField(it.cwd),
                            it.createdAt.toString(),
                            it.lastSeenAt.toString(),
                        ).joinToString(sep.toString())
                },
            )
            runCatching {
                java.nio.file.Files.setPosixFilePermissions(
                    file.toPath(),
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
                )
            }
        }
    }
}

/**
 * 把「活着的 tmux 会话」与「档案」合并成给Client客户端的会话清单。
 *
 * **抽成纯函数是为了能直接测**：这段逻辑是「我上次那个活儿接着干」的核心
 * （活着的不动、消失的从档案补上、标成可重开），但它原来埋在
 * WebSocket 快照构建里，只能靠一条真实长连接去验——而长连接的生命周期
 * 会被测试框架搅进来，测得又慢又不稳。逻辑就该用逻辑测。
 *
 * @param live 当前真实存在的 tmux 会话
 * @param archive 档案（可能包含已经不在的）
 */
fun mergeSessionList(
    live: List<TmuxSession.SessionSummary>,
    archive: List<SessionRegistry.Record>,
): List<SessionInfo> {
    val liveNames = live.map { it.name }.toSet()

    val alive = live.mapIndexed { i, s ->
        val rec = archive.firstOrNull { it.name == s.name }
        SessionInfo(
            name = s.name,
            command = rec?.command.orEmpty(),
            active = s.active,
            windows = s.windows,
            running = true,
            reopenable = rec != null,
            index = i,
        )
    }

    // 已经不在的**照旧列出来**：用户想的是「我上次那个活儿」，
    // 不是「现在还剩几个 tmux」。点它能按档案重开。
    val gone = archive
        .filter { it.name !in liveNames }
        .map { rec ->
            SessionInfo(
                name = rec.name,
                command = rec.command,
                active = false,
                windows = 0,
                running = false,
                reopenable = true,
            )
        }

    return alive + gone
}


/** 会话要活够这么久（**秒**）才值得记进档案 —— 理由见 [worthRemembering]。 */
const val REMEMBER_AFTER_SECONDS = 30L

/**
 * 这个会话**够老**到值得记档吗？
 *
 * ## 为什么要有这道门槛（2026-09-28 ✓）
 *
 * daemon 会**旁观**所有 tmux 会话 ✓ 并把"它跑什么 ÷ 在哪个目录"记进档案 ✓ ——
 * 档案的用途是「**重启机器之后接着干**」✓。
 *
 * ⚠️ **而一个只活了几秒的会话不配进档案** ✗：实测【用户【打开抽屉【看到【满屏
 * `aircontrol-approval-<pid>-<nano>`】✓ —— **那是【测试【跑【出来的【临时会话 ✓**，
 * 而**某个【恰好【在【跑【的【 daemon ✗ 【把它们【记【下来【了 ✓** ⇒
 * **会话【早【就【没【了 ÷ 【而【档案【里【那【条【还【在 ✓ ⇒ 【列表里【就【成【了【"**已结束 ✗"✗ 的垃圾 ✓**。
 *
 * ⚠️ **"不知道创建时间"（`createdSec <= 0`）⇒ 不记** ✓ ——
 * 宁可少记一条（**用户【自己【开【的【会【在 `openWindow` ✗ 【那【条【路上【显式【记 ✓**），
 * 也不要往用户档案里塞垃圾 ✓。
 */
fun worthRemembering(createdSec: Long, nowSec: Long): Boolean =
    createdSec > 0 && nowSec - createdSec >= REMEMBER_AFTER_SECONDS
