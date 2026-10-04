package dev.aircontrol.daemon.protocol

// 从 AirMessage.kt 里【整块搬出来】的（2026-10-05）。
// 这是【拆文件】：声明本来就按主题连续排好，所以照着主题边界剪。
// 边界按【族名】找，不按行号 —— 行号会在上一刀之后漂移。

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable


/**
 * daemon→Client客户端：会话清单（**快照帧**）。
 *
 * 按 protocol.md 第 2 节，快照帧整体覆盖本地状态、**不进事件日志**——
 * 所以它每次都是全量，Client客户端重连后拿到最新的即可，不靠回放。
 *
 * 对用户的说法是「会话」（= 一个在跑的智能体），不是 tmux 窗口。
 */
@Serializable
@SerialName("sessions")
data class Sessions(
    val items: List<SessionInfo>,
) : AirMessage

/** 一个会话（一个智能体）。 */
@Serializable
data class SessionInfo(
    /** 会话名（tmux 会话名）。切会话用它，不用 index。 */
    val name: String,
    /** 这个会话里跑的命令；不知道就空串。 */
    val command: String = "",
    /** 是不是当前挂接的那个。 */
    val active: Boolean = false,
    /** 窗口数——会话内部还有几个智能体。 */
    val windows: Int = 1,
    /**
     * 这个会话**现在是否还活着**。
     *
     * false 的是**历史条目**：档案里有记录、但 tmux 里已经没了
     * （重启过机器，或者被 kill 了）。点它可以按档案重开（见 ReopenSession）。
     */
    val running: Boolean = true,
    /**
     * 能不能按档案重开。
     *
     * 只有 archive 里记过「跑什么、在哪个目录」的会话才能重开；
     * 用户自己 `tmux new -s x` 起的、我们没见过的，只能显示不能恢复。
     */
    val reopenable: Boolean = false,
    /** 兼容字段：老版本Client客户端按 index 切。新Client客户端用 name。 */
    val index: Int = -1,
)

/** Client客户端→daemon：切换到某个会话（一机多智能体的切换）。 */
@Serializable
@SerialName("switch_session")
data class SwitchSession(
    /** 老版本 Client客户端按序号切；新Client客户端按名字切。两个都给也能用，name 优先。 */
    val index: Int = -1,
    val name: String = "",
) : AirMessage

/** Client客户端→daemon：**新建**一个会话。[name] 留空则由 tmux 自己编号。 */
@Serializable
@SerialName("new_session")
data class NewSession(
    val name: String = "",
) : AirMessage

/**
 * Client客户端→daemon：按**档案**重开一个已经不在的会话。
 *
 * 与 [NewSession] 的区别：这个会带着档案里记的「跑什么命令、在哪个目录」，
 * 并给 CLI 加上它自己的「接着上次」参数（见 SessionRegistry.RESUME_ARGS）。
 * 所以它恢复的不只是一个空 tmux，而是**上次那件事的现场**。
 */
@Serializable
@SerialName("reopen_session")
data class ReopenSession(
    val name: String,
) : AirMessage

/** Client客户端→daemon：忘掉一条会话档案。 */
@Serializable
@SerialName("forget_session")
data class ForgetSession(
    val name: String,
) : AirMessage
