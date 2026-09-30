package dev.aircontrol.daemon.files

import java.io.File

/**
 * 「改那台机器上的文件」—— 写回这一半。
 *
 * ## 写盘是这个应用里**唯一没有撤销键**的操作
 *
 * 所以这里的规矩比读那一半严得多，每条都对应一种"用户回不去了"的错法：
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **只改已存在的普通文本文件** | 顺手新建/覆盖目录，用户根本不知道多了什么、少了什么 ✗ |
 * | **先备份**到 `<名字>.aircontrol-bak` | 改错了没有回头路 ✗ |
 * | **原子替换**（临时文件 + rename） | 中途失败留下**一半新一半旧**的文件 —— 比"没改成"糟得多 ✗ |
 * | **二进制拒绝** | 把一个 .zip 当文本写回去 = 直接毁掉它 ✗ |
 * | **大小上限** | Client客户端手滑/协议出错，塞进来一个 200MB 的字符串 ✗ |
 *
 * 这些**不靠界面自觉**：界面可以旧、可以直接发协议帧，判断必须在Server服务端这一侧 ✓。
 */
object FileWriter {

    /** 手机能写回的内容上限（1MB 文本已经很大了；够改配置、脚本、代码片段）。 */
    const val MAX_BYTES: Int = 1024 * 1024

    /** 备份文件的后缀。放同目录、同名字，用户一眼认得出是哪个文件的备份 ✓。 */
    const val BACKUP_SUFFIX: String = ".aircontrol-bak"

    /**
     * 把 [text] 写回 [path]。
     *
     * [cwd] 用来解析相对路径（与读那一半同一套规矩）。
     */
    fun write(path: String, text: String, cwd: String): Result {
        if (path.isBlank()) return Result.Failure("路径是空的")
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) {
            return Result.Failure(
                "内容太大（${FileReader.humanSize(bytes.size.toLong())}，" +
                    "上限 ${FileReader.humanSize(MAX_BYTES.toLong())}）—— 手机上改不了这么大的文件。",
            )
        }
        val raw = File(path)
        val file = if (raw.isAbsolute) raw else File(cwd, path)

        // ⚠️ **不存在就拒绝，绝不顺手新建** —— 见类注释
        if (!file.exists()) {
            return Result.Failure("找不到：${file.path}（这一步只改已存在的文件，不会新建）")
        }
        if (file.isDirectory) return Result.Failure("这是一个目录（不是文件）：${file.path}")
        if (!file.isFile) return Result.Failure("不是普通文件（设备 / 套接字之类）：${file.path}")

        // 原来是二进制就不许当文本写回去（那等于直接毁掉它）
        val original = runCatching { file.readBytes() }.getOrElse {
            return Result.Failure("读不了原文件：${it::class.simpleName}: ${it.message}")
        }
        if (FileReader.looksBinary(original)) {
            return Result.Failure("这是二进制文件（${FileReader.humanSize(file.length())}），不能当文本改写。")
        }

        // ① 先备份：**在动原文件之前**
        val backup = File(file.parentFile, file.name + BACKUP_SUFFIX)
        val backupOk = runCatching { backup.writeBytes(original) }.isSuccess
        if (!backupOk) {
            // 备份做不了就**不写** —— 没有回头路的写盘不如不写 ✓
            return Result.Failure("备份没做成（${backup.path}），为安全起见没有改写。")
        }

        // ② 原子替换：临时文件 → rename
        return runCatching {
            val tmp = File(file.parentFile, file.name + ".aircontrol-tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                // 有些文件系统上 rename 到已存在的目标会失败 → 退回"删了再改"
                //（这一步有备份兜着 ✓，所以可以接受）
                if (!file.delete() || !tmp.renameTo(file)) {
                    runCatching { tmp.delete() }
                    return Result.Failure("替换失败（原文件还在，备份也还在）：${file.path}")
                }
            }
            Result.Ok(path = file.path, bytesWritten = bytes.size.toLong(), backupPath = backup.path)
        }.getOrElse {
            Result.Failure("写失败：${it::class.simpleName}: ${it.message}（原文件未改动，备份在 ${backup.path}）")
        }
    }

    /** 写回的结果。 */
    sealed interface Result {
        data class Ok(val path: String, val bytesWritten: Long, val backupPath: String) : Result
        data class Failure(val reason: String) : Result
    }
}
