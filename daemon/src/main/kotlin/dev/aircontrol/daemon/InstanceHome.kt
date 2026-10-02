package dev.aircontrol.daemon

import java.io.File
import java.nio.file.Path

/**
 * 这个 daemon **实例**的状态目录。
 *
 * ## 为什么需要它
 *
 * 以前所有状态都写死在 `~/.aircontrol`：`devices.tsv`（设备令牌）、
 * `perm-code.tsv`（永久配对码）、`sessions.tsv`（会话档案）、`hook-token`。
 * 后果是**同一台机器上跑不了两个实例** —— 第二个会把第一个的设备令牌和永久码
 * 一起覆盖掉。而"开发时跑的版本"与"发布版（你真机在用的那个）"必须能并存：
 * 否则我每改一次代码，你手机上那个就连不上了。
 *
 * ## 怎么用
 *
 * 命令行 `--home <目录>` 指定；不指定就是 `~/.aircontrol`（**发布版的行为一点没变**，
 * 所以升级只是换二进制，永久码与已配对的设备都还在原地）。
 *
 * ```
 * 发布版：--ws-port 8080 --session aircontrol      → ~/.aircontrol
 * 开发版：--ws-port 8081 --session aircontrol-dev  → ~/.aircontrol-dev
 * ```
 *
 * ## 不要拿它当"用户家目录"
 *
 * 这个目录放的是**实例自己的状态**。AI CLI 的配置（`~/.config/opencode` 之类）是
 * **用户家目录**下的东西，两个实例本就该共用同一个 —— 别拿它去改那些路径。
 */
object InstanceHome {

    @Volatile
    private var dir: Path = defaultInstanceHome()

    /** 设成别的目录。**必须在构造任何会落盘的东西之前调用**（见 main 里的位置）。 */
    fun set(path: Path) {
        dir = path
    }

    fun path(): Path = dir

    /** 状态目录下的一个文件（不保证存在）。 */
    fun file(name: String): File = dir.resolve(name).toFile()
}

/**
 * 默认状态目录，按优先级：
 *
 * 1. **系统属性 `aircontrol.home`** ✓
 * 2. **环境变量 `AIRCONTROL_HOME`** ✓
 * 3. `~/.aircontrol` ✓（**发布版一直就是这个，一点没变** ✓）
 *
 * ## 为什么要能"从外面指" ✗✓（2026-10-02 加，是踩出来的 ✓）
 *
 * 原来只有 3、以及命令行 `--home`（走 [InstanceHome.set] ✓）✗ —— 于是
 * **谁忘了调 `set()`，谁就写进用户真实的 `~/.aircontrol`** ✗✓。
 *
 * 2026-10-02 在 Windows 上逮到实证 ✓：两个跑了**一个多小时**的测试 worker 占着 8080 ✗，
 * 而用户 `~/.aircontrol` 里的 `service.pid` / `admin.pid` / `connect.txt`
 * **被写成了那两个测试进程的 pid** ✗✓（只有 `AcpWiringE2ETest` 记得 `set(临时目录)` ✓，
 * 其余起 `DaemonServer` 的用例都没设 ✓ ⇒ 全落在真目录上 ✓）。
 *
 * ⇒ 光靠"**记得调 set()**"是堵不住的 ✗（和 `daemon/build.gradle.kts` 里
 * "逐个加清理必然漏" 是同一个道理 ✓）⇒ 给它一个**从外面统一兜住**的口子 ✓：
 * `daemon/build.gradle.kts` 的 `tasks.test` 里设上这个系统属性 ✓ ⇒
 * **测试 JVM 默认就落在临时目录** ✓，忘了隔离也碰不到用户的真状态 ✓✓。
 *
 * ⚠️ 生产上没人设这两个 ⇒ 行为**与从前完全一致** ✓；命令行 `--home` 仍然最优先 ✓
 *（它走 `set()` ✓，在 [path] 取之前覆盖掉 ✓）。
 */
fun defaultInstanceHome(): Path {
    for (raw in listOf(System.getProperty("aircontrol.home"), System.getenv("AIRCONTROL_HOME"))) {
        if (!raw.isNullOrBlank()) return Path.of(raw)
    }
    return Path.of(System.getProperty("user.home"), ".aircontrol")
}
