package dev.aircontrol.daemon

import java.io.File

/**
 * 本机 JVM 的 **java 可执行文件** ✓✓ —— Windows 上它叫 `java.exe` ✓。
 *
 * ## 为什么值得单独一个文件 ✗✓（2026-09-26 真机踩到 ✓）
 *
 * 项目里前后有 **7 处**手写 `File(java.home, "bin/java")` ✗（生产代码 1 处 + 测试夹具 6 处 ✓）。
 * 在 macOS / Linux 上它们都能用 ✓，而 **Windows 上那个文件根本不存在** ✗✓ —— 于是：
 *
 * * `ProcessBuilder("<java.home>/bin/java", …)` **照样能起来** ✓（Windows 的 `CreateProcess`
 *   在路径没有扩展名时会自己补 `.exe` ✓）→ **不报错** ✗✓，所以这个坑很容易一直藏着 ✓；
 * * 但只要有人对它做**存在性 / 可执行性**判断 —— 比如"这个 CLI 可不可用"的过滤 ✓ ——
 *   就会**静默地**得出结论"这台机器没有 java" ✗，而真相只是**少了三个字母** ✓。
 *
 * 真机上就是这样：`CodexWiringE2ETest` 里那个"假 codex 应当在列表里"的断言拿到的是 **空列表** ✓
 *（假 codex 的命令就是 `bin/java` ✓，于是它在"可用 CLI"的过滤里被整条丢掉 ✓）。
 *
 * → 所以：**要问路径，就问这里** ✓，别再手拼 ✓（手拼一处就会漏一处 ✓）。
 *
 * 纯函数 ✓：`osName` 是参数 ✓，所以"Windows 上必须是 `java.exe`"这条断言
 * 在任何机器上都跑得了 ✓。
 */
object JavaExecutable {

    /** 候选文件名 ✓（Windows 先试 `.exe` ✓；另外两个平台就是 `java` ✓）。 */
    fun names(osName: String = System.getProperty("os.name").orEmpty()): List<String> =
        if (osName.startsWith("Windows", ignoreCase = true)) listOf("java.exe", "java") else listOf("java")

    /** 候选路径 ✓（按顺序试；第一个能用的就是它 ✓）。 */
    fun candidates(
        javaHome: String = System.getProperty("java.home").orEmpty(),
        osName: String = System.getProperty("os.name").orEmpty(),
    ): List<File> = names(osName).map { File(File(javaHome, "bin"), it) }

    /**
     * 本机那个**真的存在**的 java 路径 ✓（绝对路径 ✓）。
     *
     * 都找不到时**退回第一个候选** ✓ —— 与改动前的行为一致 ✓（Windows 上 `CreateProcess`
     * 仍会补 `.exe` ✓，所以"能用"这件事不会因为这里变严而坏掉 ✓）。
     */
    fun path(
        javaHome: String = System.getProperty("java.home").orEmpty(),
        osName: String = System.getProperty("os.name").orEmpty(),
    ): String {
        val all = candidates(javaHome, osName)
        return (all.firstOrNull { it.canExecute() } ?: all.first()).absolutePath
    }
}
