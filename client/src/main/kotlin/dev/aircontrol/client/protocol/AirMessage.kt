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

/** 客户端→daemon 首条消息；pin 不符即断开。 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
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
