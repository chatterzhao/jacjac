package dev.aircontrol.daemon.desktop

import java.io.File

/**
 * **"这个终端会话是哪台设备建的"** —— 服务写、桌面窗口读 ✓（2026-10-03 加 ✓）。
 *
 * ## 为什么要有它 ✗（用户早就定了的那条 ✓）
 *
 * 用户原话：
 * > **一个连接设备，可以创建无数终端会话** ✓
 *
 * 而现状（界面自己写着 ✗）：`SessionPanel` 列的是
 * 「终端是【**整台服务器**】的，**还没按设备分** ✗」——
 * 服务端只有一个 `TmuxSession` ✓（`Main.kt:344` ✓），
 * 谁建的会话**压根没记** ✗ ⇒ 那页只能把所有会话平铺 ✓。
 *
 * ## ⚠️ 为什么非走文件不可 ✗✓（别绕过这条 ✗）
 *
 * 和 [ConnectedDevices] 是**同一条理由** ✓，而且更硬 ✗：
 * ```
 *   服务端（daemon）进程  ⇒ 它知道 deviceId ✓（连接参数里有 ✓）
 *   桌面窗口（admin）     ⇒ 【另一个 JVM】✗（DesktopAdmin 是 fork 出去的 ✓）
 * ```
 * ⇒ 内存里存个 `Map<会话名, deviceId>` ✗ ⇒ **桌面窗口永远看不到** ✗✓
 *   ⇒ 会做出一个"服务端对了、界面永远照旧"的东西 ✓（正本仓那条"守卫说绿 ≠ 问题没了"✓）。
 * ⇒ 所以**放文件** ✓ —— 本仓本来就用文件当信令 ✓（`approve` / `clients.count` / `sessions.tsv` ✓）。
 *
 * ## 格式（一行一个 ✓ 简单到能一眼看懂 ✓）
 *
 * ```
 * <会话名>\t<设备id>
 * ```
 * ⚠️ 会话名和设备 id 都**可能含空格** ✓ ⇒ **别用空格当分隔符** ✗（用 `\t` ✓）。
 * ⚠️ 会话没了 ⇒ 那行就是垃圾 ✓ ⇒ 读的一方自己按"当前会话表"过滤 ✓
 *   （**这里不做 GC** ✗ —— 谁都不知道对方什么时候会读 ✓）。
 */
internal object SessionOwners {

    /** 文件名 ✓（`InstanceHome` 下 ✓）。 */
    const val FILE_NAME: String = "session-owners.tsv"

    fun file(home: java.nio.file.Path): File = home.resolve(FILE_NAME).toFile()

    /**
     * 记一句「这个会话是谁建的」✓。
     *
     * ⚠️ **同一会话重复记 ⇒ 覆盖** ✓（不是追加 ✓ —— 否则文件会长出一堆重复行 ✓）。
     * 这是**尽力而为**的 ✓：写不进去（磁盘满 / 权限 ✓）也不该让建会话失败 ✗
     * ⇒ 调用方用 `runCatching` 包着 ✓。
     */
    fun remember(home: java.nio.file.Path, session: String, deviceId: String) {
        if (session.isBlank()) return
        val owner = deviceId.ifBlank { UNKNOWN }
        val map = read(home).toMutableMap()
        map[session] = owner
        write(home, map)
    }

    /** 忘掉一个会话 ✓（会话被结束、或被 tmux 自己没了 ✓）。 */
    fun forget(home: java.nio.file.Path, session: String) {
        val map = read(home).toMutableMap()
        if (map.remove(session) != null) write(home, map)
    }

    /**
     * 读全表 ✓：`会话名 -> 设备id` ✓。
     *
     * ⚠️ 读不出来就是**空表** ✓（**不是"抛异常"** ✗ —— 那一页大不了退化成"没记过" ✓，
     *   而不是整页打不开 ✓）。
     */
    fun read(home: java.nio.file.Path): Map<String, String> = runCatching {
        val f = file(home)
        if (!f.isFile) return emptyMap()
        f.readLines(Charsets.UTF_8)
            .mapNotNull { line ->
                // ⚠️ 只切【第一个】\t ✓ —— 会话名里也可能有 \t 吗 ✗（tmux 不许 ✓），
                //   但**设备 id 里**万一有 ⇒ 剩下的整段都算它的 ✓（`.split(limit = 2)` 的语义 ✓）
                val i = line.indexOf('\t')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
            .toMap()
    }.getOrDefault(emptyMap())

    private fun write(home: java.nio.file.Path, map: Map<String, String>) {
        val f = file(home)
        f.parentFile?.mkdirs()
        // ⚠️ 原子换 ✗✓：先写 `.tmp` 再 rename ✓ —— 免得读的一方读到**写了一半**的 ✓
        val tmp = File(f.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(map.entries.joinToString("") { (k, v) -> "$k\t$v\n" }, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            // rename 失败（跨设备 / 权限 ✓）⇒ 退化成直写 ✓ —— 能用总比没有强 ✓
            f.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** 设备 id 空着时记什么 ✓（老版本 Client客户端 没有 deviceId ✓ —— 见 `Main.kt:1548` 那条注释 ✓）。 */
    const val UNKNOWN: String = "未知设备"
}
