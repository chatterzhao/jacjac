package dev.aircontrol.daemon.agent.acp

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * 结构化会话的**落盘记忆** ✓ —— 让"Server服务端自己重启后还能接着聊"成立。
 *
 * ## 为什么需要它
 *
 * `sessionId` 原来只在内存里 ✓（`AcpSession` 的一个字段 ✓）。
 * **Server服务端一重启，它就没了** ✗ ⇒ 只能开新会话 ⇒ **用户的转录和上下文全丢** ✗。
 *
 * 而它**本来是可以留住的** ✓：前置验证过（`docs/testing.md` §113 ✓）——
 * `opencode acp` 的 `sessionId` **跨进程有效** ✓（落在它自己的存储里 ✓），
 * 拿它调 `session/load` 就能接上 ✓。
 *
 * ## 存在哪、存什么
 *
 * * 位置：`<home>/acp-session.json` ✓（**Server服务端自己的目录** ✓，不碰用户的家目录 ✓）
 * * 内容：`{command, sessionId, cwd}` ✓ —— 只这三样 ✓
 *   * `command`：**换了个 CLI 就不该拿旧 id 去恢复** ✗（那是另一个 agent 的会话 ✓）
 *   * `cwd`：同一个项目才谈得上"接着聊" ✓（换目录等于换上下文 ✓）
 *
 * ## 写的时候要**原子**
 *
 * 先写 `.tmp` 再 `move`（`ATOMIC_MOVE` ✓）—— Server服务端可能在任意时刻被杀 ✓，
 * **半个 json 比没有 json 更糟** ✗（读的时候解析失败 ⇒ 会走到"恢复不了"那条路 ✓，
 * 而那**恰好是安全的兜底** ✓，但没必要让它发生 ✓）。
 *
 * ## 它**不**负责什么
 *
 * **不判断该不该恢复** ✗ —— 那是调用方的事 ✓（要问 agent 报的 `loadSession` 能力 ✓）。
 * 这里只管"记住"和"忘掉" ✓。
 */
class AcpSessionStore(private val home: Path) {

    /** 一条记忆。 */
    data class Entry(val command: String, val sessionId: String, val cwd: String)

    private val file: Path get() = home.resolve(FILE_NAME)

    /**
     * 记住一条 ✓。**失败不抛** ✗ —— 记不住最多是"下次恢复不了" ✓，
     * 而**不该因此让"开个会话"这件事失败** ✗✓。
     */
    fun remember(entry: Entry) {
        runCatching {
            Files.createDirectories(home)
            val tmp = home.resolve("$FILE_NAME.tmp")
            Files.writeString(tmp, encode(entry))
            runCatching {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }.onFailure {
                // 有些文件系统不支持 ATOMIC_MOVE ⇒ 退回普通 move ✓
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        }.onFailure {
            println("[acp] 会话记忆没写下去（不影响使用 ✓）：${it.message?.take(100)}")
        }
    }

    /** 读出来（没有 / 坏了 ⇒ `null` ✓，**不抛** ✗）。 */
    fun load(): Entry? = runCatching {
        if (!Files.isRegularFile(file)) return null
        decode(Files.readString(file))
    }.getOrNull()

    /** 忘了它（会话作废 / 用户换 CLI 时用 ✓）。 */
    fun forget() {
        runCatching { Files.deleteIfExists(file) }
    }

    private fun encode(e: Entry): String =
        // 手写而不是上 JSON 库：**这三样里不该有引号和换行** ✓（command 是命令 ✓、
        // cwd 是路径 ✓、sessionId 是 agent 给的 id ✓）——
        // 而万一真有，**转义掉**比"解析出半个对象"强 ✓。
        """{"command":${q(e.command)},"sessionId":${q(e.sessionId)},"cwd":${q(e.cwd)}}"""

    private fun q(s: String): String =
        '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"'

    private fun decode(text: String): Entry? {
        fun field(name: String): String? {
            val key = "\"$name\":\""
            val i = text.indexOf(key)
            if (i < 0) return null
            val sb = StringBuilder()
            var j = i + key.length
            while (j < text.length) {
                val c = text[j]
                if (c == '\\' && j + 1 < text.length) {
                    when (val n = text[j + 1]) {
                        'n' -> sb.append('\n'); '"' -> sb.append('"')
                        '\\' -> sb.append('\\'); else -> sb.append(n)
                    }
                    j += 2
                    continue
                }
                if (c == '"') return sb.toString()
                sb.append(c)
                j++
            }
            return null
        }
        val command = field("command") ?: return null
        val sessionId = field("sessionId") ?: return null
        val cwd = field("cwd") ?: return null
        return Entry(command, sessionId, cwd)
    }

    companion object {
        const val FILE_NAME = "acp-session.json"
    }
}
