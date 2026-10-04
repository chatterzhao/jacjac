package dev.aircontrol.daemon.protocol

// 从 AirMessage.kt 里【整块搬出来】的（2026-10-05）。
// 这是【拆文件】：声明本来就按主题连续排好，所以照着主题边界剪。
// 边界按【族名】找，不按行号 —— 行号会在上一刀之后漂移。

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable


/**
 * Client客户端→daemon：**把内容写回一个已有的文本文件**（手机上的"改一下"）。
 *
 * ## 为什么先不让人"新建文件"
 *
 * 写盘是**没有撤销键**的操作 ✗。第一版刻意保守：
 * **只改已经存在的普通文本文件** —— 新建、覆盖目录、写二进制一律拒绝。
 * "新建一个文件"将来可以加，但那要先有"在哪个目录、叫什么名字、要不要覆盖"的一套确认，
 * 不该顺手塞进这个入口。
 *
 * ## Server服务端必须做两件事（都在 daemon 侧，不靠界面自觉）
 *
 * 1. **先备份**：原文写到同目录的 `<名字>.aircontrol-bak` —— 用户改错了能自己找回来 ✓；
 * 2. **原子替换**：先写临时文件再 rename —— 中途崩了也不会留下**半个文件** ✗
 *   （那比"没改成"糟得多：文件还在，只是内容一半新一半旧）。
 */
@Serializable
@SerialName("file_write")
data class FileWrite(val path: String, val text: String) : AirMessage

/**
 * daemon→Client客户端：写回的结果。
 *
 * [backupPath] 是要**显示给用户看**的："改错了去哪找"是这一步唯一需要他知道的事。
 */
@Serializable
@SerialName("file_write_result")
data class FileWriteResult(
    val path: String,
    val bytesWritten: Long,
    /** 备份文件的路径（Server服务端一定会留一份 ✓）。 */
    val backupPath: String = "",
) : AirMessage

@Serializable
@SerialName("file_download")
data class FileDownload(
    val path: String,
    /**
     * 从**第几块**开始发（默认 0 = 从头 ✓）。
     *
     * 为什么要有它：大文件传到一半断了（网抖、切后台、进程被杀 ✓），
     * 原来只能**从头再来** ✗ —— 而Server服务端本来就是**按固定偏移读块**的 ✓
     *（`FileReader.readChunk(file, index)` ✓），所以"接着传"只差**告诉它从哪开始** ✓。
     *
     * 带默认值 ✓ → 老版本 Client客户端发的报文照样能解 ✓（协议两侧都不用改就能兼容 ✓）。
     */
    val fromChunk: Int = 0,
) : AirMessage

/**
 * daemon→Client客户端：文件的一块。
 *
 * 分块是必须的：一条 WS 帧塞几 MB 会造成**长帧阻塞**（同一连接上的心跳、审批、
 * 屏幕帧全排队等它）✗。所以按固定大小切片、顺序发，最后一块 [eof] 为 true。
 *
 * [totalBytes] 每块都带 —— 手机据此显示进度，而不是"转圈到天荒地老"。
 */
@Serializable
@SerialName("file_chunk")
data class FileChunk(
    val path: String,
    val index: Int,
    val totalBytes: Long,
    val dataBase64: String,
    val eof: Boolean = false,
) : AirMessage

@Serializable
@SerialName("file_read")
data class FileRead(val path: String) : AirMessage

/**
 * daemon→Client客户端：文件内容（**文本**）。
 *
 * [text] 为空是合法的（空文件）；**读不成不发这个**，发 `Error` ——
 * "空文件"和"读不到"混起来，用户会以为那文件是空的 ✗。
 */
@Serializable
@SerialName("file_content")
data class FileContent(
    val path: String,
    val text: String = "",
    /** 文件真实大小（字节）。截断时界面靠它告诉用户"还有多少没显示"。 */
    val sizeBytes: Long = 0,
    /** 非空 = 因为太大被截断了，这里写清楚截到多少。 */
    val truncatedNote: String? = null,
) : AirMessage

@Serializable
@SerialName("file_search")
data class FileSearch(val query: String) : AirMessage

/**
 * daemon→Client客户端：搜索结果。
 *
 * [paths] 与 [names] **一一对应**：`paths` 是能直接插进输入框的（**已拼好 root**，
 * 因为协议给的是相对 root 的路径），`names` 是列表上显示的短名。
 *
 * 搜不成（比如当前会话不支持）**不发这个**，而是发 `Error` ——
 * "没有结果"和"不支持"是两件事，混在一起用户会以为"这台机器上没有这个文件" ✗。
 */
@Serializable
@SerialName("file_search_result")
data class FileSearchResult(
    val query: String,
    val paths: List<String> = emptyList(),
    val names: List<String> = emptyList(),
) : AirMessage
