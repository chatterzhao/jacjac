package dev.aircontrol.client.screen

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer

/**
 * 像素通道线格式的**独立实现**（Client客户端侧）。
 *
 * 与 daemon 的 `dev.aircontrol.daemon.screen.ScreenFrameHeader` 是同一份协议的两个实现——
 * 这是刻意的：跨实现能互通，才说明协议定得清楚（`daemon` 的 E2E 用例正是拿这份解析器
 * 去读 daemon 产出的帧）。
 *
 * 线上布局：`[4 字节大端头长度][头 JSON][各块载荷依次拼接]`
 */
@Serializable
data class ScreenFrameHeader(
    val seq: Int,
    val full: Boolean,
    val width: Int,
    val height: Int,
    val encoding: String,
    val tiles: List<ScreenTile>,
)

@Serializable
data class ScreenTile(val x: Int, val y: Int, val w: Int, val h: Int, val off: Int, val len: Int)

object ScreenProtocol {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 拆帧。任何异常都返回 null——按 protocol.md §1 的宽类型容错原则，
     * 坏帧降级跳过，绝不中断整条流。
     */
    fun unpack(bytes: ByteArray): Pair<ScreenFrameHeader, ByteArray>? {
        if (bytes.size < 4) return null
        val headLen = ByteBuffer.wrap(bytes, 0, 4).int
        if (headLen <= 0 || 4 + headLen > bytes.size) return null
        val header = runCatching {
            json.decodeFromString(ScreenFrameHeader.serializer(), String(bytes, 4, headLen))
        }.getOrNull() ?: return null
        return header to bytes.copyOfRange(4 + headLen, bytes.size)
    }

    /** 某一块在载荷里的字节切片；越界返回 null（坏帧不抛异常）。 */
    fun tileBytes(tile: ScreenTile, payload: ByteArray): ByteArray? {
        if (tile.off < 0 || tile.len <= 0 || tile.off + tile.len > payload.size) return null
        return payload.copyOfRange(tile.off, tile.off + tile.len)
    }
}
