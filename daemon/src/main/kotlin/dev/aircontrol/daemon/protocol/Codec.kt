package dev.aircontrol.daemon.protocol

import kotlinx.serialization.json.Json

/** Phase 0 线协议 JSON 配置，与 client 保持一致。 */
val airMessageJson: Json = Json {
    // sealed 多态：由 @Serializable 的判别符自动注册，无需手写 polymorphic 块
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * 容错解码：未知 type / 坏 JSON / 缺字段一律返回 null。
 * 依据 protocol.md 第 1 节——解析失败降级（记日志、跳过该帧），绝不让整条事件流中断。
 */
fun decodeMessageOrNull(text: String, json: Json = airMessageJson): AirMessage? =
    runCatching { json.decodeFromString(AirMessage.serializer(), text) }.getOrNull()

/** 按 sealed 根类型编码，自动带 type 判别字段。 */
fun encodeMessage(message: AirMessage, json: Json = airMessageJson): String =
    json.encodeToString(AirMessage.serializer(), message)
