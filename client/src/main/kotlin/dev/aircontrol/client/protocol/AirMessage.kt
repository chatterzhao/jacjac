// Phase 0 复制自 daemon，Phase 1 抽公共模块
package dev.aircontrol.client.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Phase 0 线协议（daemon 的镜像副本）。
 * 判别字段：type（classDiscriminator）。
 */
@Serializable
sealed interface AirMessage

/**
 * 线协议版本。**只在出现破坏性改动时 +1。**
 *
 * ⚠️ 协议有**三份副本**（daemon / client / app），必须同步改。
 * 这一份最容易漏——漏了的表现是「所有用例突然全挂，报客户端版本过旧」，
 * 因为执行端会把这个不带 protocol 的 hello 按 0 处理然后拒掉。
 */
const val CLIENT_PROTOCOL_VERSION: Int = 1

/** 客户端应用版本；测试客户端跟主版本走即可。 */
const val CLIENT_VERSION: String = "0.1.45"

/**
 * 客户端→daemon 首条消息；pin 不符即断开。
 *
 * 必须带上协议版本：执行端据此判断能不能跟这个客户端讲得通。
 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
    val protocol: Int = CLIENT_PROTOCOL_VERSION,
    val version: String = CLIENT_VERSION,
    /** 本机这个 App 安装的稳定标识；服务端用它把设备令牌绑到具体一台手机。 */
    val deviceId: String = "",
    /** 设备令牌：首次配对后服务端发下来的长随机串，重连带它就不用再输连接码。 */
    val token: String = "",
) : AirMessage

/** 服务端→客户端：配对成功，这是你的设备令牌（存下来，重连用）。 */
@Serializable
@SerialName("paired")
data class Paired(
    val deviceId: String,
    val token: String,
) : AirMessage

/** 客户端→daemon：撤销本机授权（手工断开时发）。下次连要用新的连接码。 */
@Serializable
@SerialName("revoke_device")
data class RevokeDevice(
    val deviceId: String,
) : AirMessage

/** 客户端→daemon：向 tmux 会话输入一行。 */
@Serializable
@SerialName("prompt")
data class Prompt(
    val text: String,
) : AirMessage

/** daemon→客户端：终端全量画面（含 ANSI 转义），内容变化才推送。 */
@Serializable
@SerialName("output")
data class Output(
    val data: String,
) : AirMessage

/** 客户端→daemon：请求一张屏幕截图，daemon 以 Screenshot 帧回应。 */
@Serializable
@SerialName("screenshot_req")
data object ScreenshotReq : AirMessage

/** daemon→客户端：屏幕截图 PNG 的 Base64。 */
@Serializable
@SerialName("screenshot")
data class Screenshot(
    val dataBase64: String,
) : AirMessage

/** daemon→客户端：协议级错误。 */
@Serializable
@SerialName("error")
data class Error(
    val code: String,
    val message: String,
) : AirMessage

/** daemon→客户端：本机大脑的接入能力（认证通过后立即推送）。UI 据此适配。 */
@Serializable
@SerialName("capabilities")
data class Capabilities(
    val integration: String,
    val verified: Boolean,
    val approvals: String,
    val cost: String,
    /** 本机名——多机器时用来区分是哪一台。 */
    val host: String = "",
    /**
     * 执行端**有没有图形界面**。
     *
     * 服务器（Linux 无桌面）上是 false —— 那种机器上截图/屏幕画面**拿不到**，
     * 手机端要据此显示"当前执行端没有桌面"，而不是给一块空白或一直转圈。
     *
     * 没有这个字段的话，手机只能靠"请求超时"去猜 —— 而用户看到的是
     * **一个坏掉的功能**，不是**一个不存在的功能**，这两者该给的反馈完全不同。
     */
    val desktop: Boolean = true,
    /**
     * 执行端有没有 tmux —— 也就是**有没有会话管理**。
     *
     * 没有时：连接、命令、审批都能用，但**终端是空白的**（没有会话可显示），
     * 「新建/切换会话」「打开一个大脑」会报 E004。
     *
     * 手机端据此显示一句说明，而不是给一块空白 ——
     * 用户看到空白会以为"还没加载出来"然后一直等 ✗
     */
    val tmux: Boolean = true,


    /** 执行端应用版本 / 它讲的协议版本 / 它要求的最低客户端协议版本。 */
    val version: String = "",
    val protocol: Int = 0,
    val minClient: Int = 0,
) : AirMessage

/** daemon→客户端：等待人工决定的批准请求，daemon 侧阻塞中。[detail] 不截断。 */
@Serializable
@SerialName("approval_request")
data class ApprovalRequest(
    val id: String,
    val tool: String,
    val detail: String,
    val deadlineMs: Long,
) : AirMessage

/** 客户端→daemon：对某个批准请求的决定。 */
@Serializable
@SerialName("approval_decision")
data class ApprovalDecision(
    val id: String,
    val allow: Boolean,
) : AirMessage

/** daemon→客户端：大脑（AI CLI）的运行状态变化；running 由 true 变 false 即「跑完/退出」。 */
@Serializable
@SerialName("brain_state")
data class BrainState(
    val running: Boolean,
    val command: String,
    val atMs: Long,
) : AirMessage

/** 双向心跳。 */
@Serializable
@SerialName("ping")
data class Ping(
    val ts: Long,
) : AirMessage

@Serializable
@SerialName("pong")
data class Pong(
    val ts: Long,
) : AirMessage
