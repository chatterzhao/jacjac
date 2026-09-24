package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.AcpState
import dev.aircontrol.client.protocol.Error
import dev.aircontrol.client.protocol.AirMessage
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.integration.AgentProvider
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test

/**
 * **拿真的 CLI 走一遍**：把目录里所有"验证过支持 ACP"的命令挨个打开 → 等握手 → 撞到第一个能的就发一轮**带图**的 ✓✓。
 *
 * ## 它一次跑出来的结论（2026-09-24，这台 Mac ✓）
 *
 * ```
 * 支持 ACP 的：gemini, qwen, opencode, cline
 *   gemini   ❌ Code Assist login required.        ← 卡在登录（协议支持 ≠ 这台机器登录好了 ✓）
 *   qwen     ❌ Token refresh failed: 405 Not Allowed ← 登录过期 ✓
 *   opencode ✅ **握手成功（25 秒）**：image=true audio=false ✓
 *              ✅ **带图那一轮 19 条事件** ✓✓ ← 传图这条链在真 CLI 上跑通 ✓
 * ```
 *
 * ⚠️ 这三行"为什么不行"**以前是看不见的** ✗ —— agent 的话全在一条没人消费的 stderr 上 ✓
 *（已修 ✓，见 `AgentProcess.StderrTail` ✓）。修之前我在真机上对着"一声不吭"猜了三轮 ✗✓。
 *
 * ## 为什么要有它（而且不能是假 agent）
 *
 * 假 agent 能证明"接线对" ✓（见 `AcpWiringE2ETest` ✓），但**证明不了真 CLI 会握手** ✗。
 * 2026-09-24 在真机上就卡在这儿 ✓：点开 Gemini 之后执行端**一声不吭** ✗，
 * 我分不清"在慢慢启动"还是"已经死了" ✓ —— 后来才知道握手是 **60 秒**超时 ✓（我等得不够 ✓），
 * 而 agent 想说的话全在一条**没人消费的 stderr** 上 ✗（已修 ✓，见 `AgentProcess.StderrTail` ✓）。
 *
 * ## 它怎么做到"在哪儿跑都安全" ✓
 *
 * 这台机器没装 gemini、或者没登录 ✓ → **自己跳过并说清原因** ✓（不是静默通过 ✗）。
 * 所以它能在 CI 上跑 ✓（那边没有 CLI ✓），也能在你自己的机器上给出真答案 ✓✓。
 *
 * 手动跑：`./gradlew :daemon:test --tests '*AcpRealCliProbeTest*' --info -p .`（--info 才看得到 println ✓）
 */
class AcpRealCliProbeTest {

    private val sandbox: File = Files.createTempDirectory("gemini-probe").toFile().apply { deleteOnExit() }

    @Test
    fun `真 gemini：能不能握手，以及带图的一轮走不走得通`() {
        // 目录里**所有**验证过支持 ACP 的命令 ✓ —— 挨个试，看这台机器上哪个真能握手 ✓✓。
        // 为什么要挨个试：CLI"支持 ACP"和"这台机器上登录好了"是两件事 ✓ ——
        // gemini 就是例子 ✓：协议支持 ✓，但它卡在 "Code Assist login required" ✗（见下 ✓）。
        val candidates = AgentProvider().available { cmd ->
            runCatching {
                val pr = ProcessBuilder("which", cmd).redirectErrorStream(true).start()
                pr.waitFor() == 0
            }.getOrDefault(false)
        }.filter { it.hasAcp }.map { it.command }
        if (candidates.isEmpty()) {
            println("[probe] 这台机器上没有任何已验证支持 ACP 的 CLI —— 跳过 ✓（CI 上就是这样 ✓）")
            return
        }
        println("[probe] 这台机器上支持 ACP 的：$candidates ✓")
        println("[probe] 每个候选最多等 70 秒（握手自身的超时是 60 秒 ✓）")

        val engine = DaemonServer(
            port = 0,
            pin = PinCode(fixed = "probe-pin"),
            gate = TestGate().gate,
            tmux = TmuxSession("ac-probe-${System.nanoTime()}"),
            registry = SessionRegistry(File(sandbox, "sessions.tsv")),
            // ⚠️ **默认目录**（= 真的 AgentCatalog ✓）—— 不是假 agent ✓，这条探针要的就是真货 ✓
            agentProvider = AgentProvider(),
            devices = DeviceTokens(File(sandbox, "devices.tsv")),
            perm = PermCode(sandbox.toPath()),
        ).start(wait = false)

        try {
            runBlocking {
                val port = engine.resolvedConnectors().first().port
                val session = AirSession("127.0.0.1", port, "probe-pin", deviceId = "probe-device")
                val seen = CopyOnWriteArrayList<AirMessage>()
                withContext(Dispatchers.Default) {
                    val collector = launch { session.messages.collect { seen.add(it) } }
                    try {
                        delay(200)
                        session.connect()
                        // 真目录里应当认得 gemini ✓（认不得说明 PATH/检测有问题 ✓ —— 那本身也是答案 ✓）
                        // 认不认得 gemini：直接看 openAgent 的结果 ✓（下面那句会告诉我们 ✓）
                        // ⚠️ 要传**目录里登记的那个命令名**（裸 `gemini` ✓），不能传绝对路径 ✗ ——
                        // 执行端是**按命令名**在 AgentCatalog 里查的 ✓（byCommand ✓）：
                        // 传绝对路径查不到 ✓ → 它退化成"终端" ✓（第一次跑探针就踩了这个 ✗，
                        // 日志里那句"（终端）"就是证据 ✓）。
                        val which = runCatching {
                            val pr = ProcessBuilder("which", "gemini").redirectErrorStream(true).start()
                            pr.waitFor()
                            pr.inputStream.bufferedReader().readText().trim()
                        }.getOrNull().orEmpty()
                        println("[probe] 这个 JVM 的 PATH 里 which gemini = '${which.ifBlank { "（空 —— 那 spawn 会失败 ✓）" }}'")
                        // 挨个试 ✓：撞到第一个能握手的就停 ✓（我要的是"有一个能用" ✓）
                        var winner: String? = null
                        for (cmd in candidates) {
                            println("\n[probe] ===== 试 $cmd =====")
                            val before = seen.size
                            session.openAgent(cmd)
                            var waited = 0
                            var state: AcpState? = null
                            var failure: Error? = null
                            while (waited < 70_000) {
                                delay(5_000); waited += 5_000
                                val fresh = seen.drop(before)
                                state = fresh.filterIsInstance<AcpState>().lastOrNull { it.sessionId != null }
                                failure = fresh.filterIsInstance<Error>().lastOrNull()
                                if (state != null || failure != null) break
                            }
                            when {
                                state != null -> {
                                    println("[probe] ✅ **$cmd 握手成功**（${waited / 1000} 秒）：session=${state.sessionId} image=${state.promptImage} audio=${state.promptAudio}")
                                    winner = cmd
                                    // 带图的一轮 ✓（1×1 PNG ✓ —— 要的是"带图这条路" ✓）
                                    val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
                                    val before2 = seen.size
                                    session.acpPrompt("这是一张 1×1 的测试图", listOf(dev.aircontrol.client.protocol.AcpImage(png, "image/png")))
                                    var w2 = 0
                                    while (w2 < 60_000) {
                                        delay(5_000); w2 += 5_000
                                        val fresh = seen.drop(before2)
                                        val err2 = fresh.filterIsInstance<Error>().lastOrNull()
                                        val ev = fresh.filterIsInstance<dev.aircontrol.client.protocol.AcpEvent>()
                                        if (err2 != null) { println("[probe] ⚠️ 带图那轮被明确拒绝：${err2.code} — ${err2.message}"); break }
                                        if (ev.isNotEmpty()) { println("[probe] ✅ 带图那轮有回音：${ev.size} 条事件（最后是 ${ev.last()::class.simpleName}）"); break }
                                    }
                                    if (w2 >= 60_000) println("[probe] ⚠️ 带图那轮 60 秒没有回音")
                                    break
                                }
                                failure != null -> println("[probe] ❌ $cmd 失败：${failure.code} — ${failure.message}")
                                else -> println("[probe] ❌ $cmd：等了 70 秒没有任何结果（它的 stderr 见上面 [agent …] 那几行 ✓）")
                            }
                        }
                        println("\n[probe] 结论：${winner?.let { "能用的是 $it ✓" } ?: "这台机器上没有一个 ACP CLI 能握手 ✗（原因都在上面的 [agent …] 行里 ✓）"}")
                    } finally {
                        collector.cancelAndJoin()
                    }
                }
            }
        } finally {
            runCatching { engine.stop(2_000, 5_000) }
        }
    }
}
