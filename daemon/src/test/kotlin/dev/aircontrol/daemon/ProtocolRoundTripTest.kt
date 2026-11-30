package dev.aircontrol.daemon

import dev.aircontrol.client.session.decodeMessageOrNull as clientDecode
import dev.aircontrol.client.session.encodeMessage as clientEncode
import dev.aircontrol.daemon.protocol.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **线协议逐类型往返**：daemon 编码 → client 解码，以及反向。
 *
 * ## 为什么必须要这一条
 *
 * `ProtocolMirrorTest` 比的是三份副本的**声明**（字段名集合、SerialName 集合）——
 * 它能发现"某一份少了个字段"，但**发现不了"声明一致却编解码对不上"**：
 * 默认值、可空性、多态判别符、嵌套多态列表，这些在声明层面看不出来。
 *
 * 而漏掉的表现是**沉默**的：`decodeMessageOrNull` 解不出来就返回 `null`，
 * 上层按"未知 type / 坏帧"跳过 —— 没有异常、没有日志，现场只表现为
 * "某个东西不亮"。实测就踩到过：`acp_event` 到了手机却什么也不显示，
 * 查了很久才想到是这一层。
 *
 * 所以这里对**每一个**消息类型都真编一遍、真解一遍。
 */
class ProtocolRoundTripTest {

    /**
     * 每个类型的一个代表实例。
     *
     * 新增消息时**必须**在这里加一行 —— 靠 [所有类型都被覆盖到] 强制：
     * 漏了就会有类型从来没被往返验证过，而那种漏法正是沉默的。
     */
    private fun daemonSamples(): List<AirMessage> = listOf(
        // ⚠️ **加了新消息就要在这儿补一行** ✗✓ —— 这条测试会盯着"有没有漏" ✓
        //（2026-09-30：加了 `awaiting_approval` 却没补样本，它就红了 ✓✓）。
        AwaitingApproval(hint = "请在 Server服务端电脑上点一下「同意连接」", deadlineMs = 1_700_000_000_000L),
        Hello(pin = "123456", clientName = "t", protocol = 1, version = "0.1.0", deviceId = "d1", token = "tok"),
        Paired(deviceId = "d1", token = "tok"),
        RevokeDevice(deviceId = "d1"),
        Prompt(text = "ls"),
        Output(data = "output"),
        Screenshot(dataBase64 = "AAAA"),
        ScreenshotReq,
        Error(code = "E_X", message = "boom"),
        Error(code = "E_TASK_FAILED", message = "任务失败", taskId = "t1"),
        Capabilities(integration = "acp", verified = true, approvals = "structured", cost = "reported"),
        // alwaysOnly 是安全相关的字段：它要是丢了，界面就不会提示"这是永久授权"
        ApprovalRequest(id = "a1", tool = "Bash", detail = "rm -rf /", deadlineMs = 1000L, alwaysOnly = true),
        ApprovalRequest(id = "a2", tool = "Bash", detail = "rm -rf /tmp/x", deadlineMs = 1000L, taskId = "t1"),
        ApprovalDecision(id = "a1", allow = false),
        Sessions(emptyList()),
        SwitchSession(index = 0, name = "s"),
        NewSession(name = "n"),
        ReopenSession(name = "n"),
        ForgetSession(name = "n"),
        Agents(
            available = listOf(AgentOption("opencode", "OpenCode", acp = true, promptImage = true, promptAudio = false)),
            current = "opencode",
        ),
        OpenAgent(command = "opencode", forceTerminal = true),
        // `@` 补全这一对：**paths 与 names 必须一一对应**（少一个，界面上的候选就会串位）
        FileSearch(query = "Codex"),
        FileSearchResult(query = "Codex", paths = listOf("/a/CodexSession.kt"), names = listOf("CodexSession.kt")),
        // 「看文件」这一对：**truncatedNote 是安全相关的**（丢了界面就不说"被截断"了，
        // 用户会照着半截日志下结论 ✗）
        // 写回：**backupPath 是安全相关的**（丢了界面就不告诉用户"改错了去哪找" ✗）
        FileWrite(path = "src/Main.kt", text = "fun main() {}"),
        FileWriteResult(path = "src/Main.kt", bytesWritten = 14, backupPath = "/a/src/Main.kt.aircontrol-bak"),
        FileDownload(path = "build/reports/x.zip", fromChunk = 3),
        // eof 是安全相关的：丢了手机就**永远等不到"完成"**，界面一直转圈 ✗
        FileChunk(path = "a.bin", index = 0, totalBytes = 3, dataBase64 = "AAEC", eof = true),
        // 上传那三个（手机 → 这台机器）—— 与下载对称，但方向相反 ✓
        // 列目录那两条 ✓
        FileList(path = "build"),
        FileListResult(path = "build", entries = listOf(FileEntry(name = "a.txt", dir = false, sizeBytes = 7), FileEntry(name = "sub", dir = true)), truncated = true),
        FileUploadBegin(path = "up.bin", totalBytes = 3),
        FileUploadChunk(path = "up.bin", index = 0, dataBase64 = "AAEC", eof = true),
        FileUploadResult(path = "up.bin", ok = true, bytesWritten = 3),
        FileRead(path = "src/Main.kt"),
        FileContent(path = "src/Main.kt", text = "fun main() {}", sizeBytes = 14, truncatedNote = "只显示了前 1 KB（全文 2 MB）"),
        AgentState(running = true, command = "opencode", atMs = 1L),
        Ping(ts = 1L),
        // screenFps / screenQuality / screenSendMs 都带上：它们是**用户看得见的那行字** ✓
        Pong(ts = 1L, upBytes = 2, downBytes = 3, screenBytes = 4, screenFps = 3, screenQuality = "low", screenSendMs = 42),
        ListTerminals,
        Terminals(emptyList()),
        // AHP 任务层（2026-10-29 加 ✓）—— 加新消息就要补样本，这条守卫会当场点名 ✓
        HostRuntimesRefresh,
        HostRuntimes(
            listOf(RuntimeDto("opencode", "OpenCode", "acp", "ok", null, "0.4.2")),
        ),
        HostTasks(
            listOf(TaskDto("t1", "修键盘", "mac-air", "opencode", "v4-flash", "waiting_approval", 1, false, listOf("term:w2"), "r7")),
        ),
        TaskNew("修键盘", "mac-air", "opencode", "v4-flash"),
        TaskAttach("t1"),
        TaskPrompt("t1", "修键盘"),
        TaskCancel("t1"),
        TaskApprove("t1", "r1", true, "allow_once"),
        ListAiProfiles,
        // ⚠️ **加了新消息就要在这里补一行** ✗✓（2026-09-27 ✓）——
        // 守卫【当场】报了"这些消息类型没有往返样本：[acp_sync]" ✓，
        // 连怎么补都说了 ✓。这正是它该干的事 ✓。
        AcpSync,
        AiProfiles(emptyList()),

        // ── 结构化（ACP）：这一组是新加的，也是最需要被钉住的 ──────────────
        AcpPrompt(text = "你好"),
        AcpCancel,
        AcpAuth(methodId = "opencode-login"),
        AcpState(
            agent = "opencode",
            label = "OpenCode",
            sessionId = "ses_1",
            agentSummary = "ACP v1",
            promptImage = true,
            promptAudio = false,
            usedTokens = 42L,
            contextSize = 200_000L,
            costAmount = 0.0,
            costCurrency = "USD",
            commands = listOf(AcpCommandInfo("review", "审查改动")),
            busy = true,
            authMethods = listOf(AcpAuthMethodInfo("m1", "登录", terminal = true)),
            taskId = "t1",
        ),
        // 工具卡片：toolCallId + status 是"就地更新同一张卡片"的依据，丢了就会刷出两张
        AcpEvent(kind = "tool_call", text = "rm -rf /tmp/x", toolCallId = "tc-1", status = "in_progress", atMs = 7L, taskId = "t1"),
        AcpHistory(agent = "opencode", events = listOf(AcpEvent("agent_message_chunk", "hi", null, null, 1L, "t1")), taskId = "t1"),
        AcpTurnDone(stopReason = "end_turn", taskId = "t1"),
    )

    private fun roundTripToClient(msg: AirMessage): Any? =
        clientDecode(encodeMessage(msg))

    private fun roundTripToDaemon(msg: dev.aircontrol.app.protocol.AirMessage): Any? =
        decodeMessageOrNull(clientEncode(msg))

    /**
     * **daemon → client**：每一条都要能解出来，而且是**同一个类型**。
     *
     * 只断言"解出来不为 null"是不够的：解成别的类型同样是错的。
     */
    @Test
    fun `daemon 编的每一条 client 都解得出来而且是同一个类型`() {
        val problems = mutableListOf<String>()
        daemonSamples().forEach { msg ->
            val wire = encodeMessage(msg)
            val back = clientDecode(wire)
            when {
                back == null -> problems += "${msg::class.simpleName}：client 解不出来。报文=${wire.take(200)}"
                back::class.simpleName != msg::class.simpleName ->
                    problems += "${msg::class.simpleName} 解成了 ${back::class.simpleName}"
            }
        }
        assertTrue(problems.isEmpty(), "往返失败：\n" + problems.joinToString("\n"))
    }

    /** **client → daemon**：反向也要通（手机发的东西，Server服务端得认）。 */
    @Test
    fun `client 编的每一条 daemon 都解得出来而且是同一个类型`() {
        val problems = mutableListOf<String>()
        daemonSamples().forEach { msg ->
            // 借 client 的类型做一次"手机发的"报文：用 client 的解码器把 daemon 的报文
            // 转成 client 类型，再用 client 的编码器发出去 —— 正是真实流向。
            val onClient = clientDecode(encodeMessage(msg)) ?: return@forEach
            val wire = clientEncode(onClient)
            val back = decodeMessageOrNull(wire)
            when {
                back == null -> problems += "${msg::class.simpleName}：daemon 解不出来。报文=${wire.take(200)}"
                back::class.simpleName != msg::class.simpleName ->
                    problems += "${msg::class.simpleName} 解成了 ${back::class.simpleName}"
            }
        }
        assertTrue(problems.isEmpty(), "往返失败：\n" + problems.joinToString("\n"))
    }

    /**
     * **字段真的活着穿过去了** —— 只验类型是不够的。
     *
     * 挑的是"丢了会静默出错"的那几个：审批的永久性提示、工具卡片的身份与状态、
     * 上下文占用的数字、agent 自报的能力。它们丢了不会崩，只会让某个东西不亮。
     */
    @Test
    fun `关键字段穿过线之后还在`() {
        val approval = clientDecode(encodeMessage(
            ApprovalRequest("a1", "Bash", "rm -rf /", 1000L, alwaysOnly = true),
        )) as? dev.aircontrol.app.protocol.ApprovalRequest
        assertNotNull(approval, "审批卡解不出来")
        assertEquals(true, approval.alwaysOnly, "alwaysOnly 丢了 → 界面不会提示这是永久授权")

        val st = clientDecode(encodeMessage(
            AcpState(
                agent = "opencode", label = "OpenCode", usedTokens = 42L, contextSize = 200_000L,
                costAmount = 0.0, costCurrency = "USD", busy = true,
                authMethods = listOf(AcpAuthMethodInfo("m1", "登录", terminal = true)),
            ),
        )) as? dev.aircontrol.app.protocol.AcpState
        assertNotNull(st, "AcpState 解不出来")
        assertEquals(42L, st.usedTokens, "上下文用量丢了 → 成本条不会亮")
        assertEquals(200_000L, st.contextSize)
        assertEquals(0.0, st.costAmount, "真实的 0 成本不能变成 null")
        assertEquals(true, st.busy, "busy 丢了 → 输入框不会切成「停下」")
        assertEquals(true, st.authMethods.first().terminal, "terminal 型登录方式丢了 → 会引导用户走错路")
        // 计划是会话级状态，也是一次全量快照 —— 丢了界面就永远看不到"正在做第几步"
        val planState = clientDecode(encodeMessage(
            AcpState(
                agent = "opencode", label = "OpenCode",
                plan = listOf(
                    dev.aircontrol.daemon.protocol.AcpPlanEntryInfo("读 README", "high", "completed"),
                    dev.aircontrol.daemon.protocol.AcpPlanEntryInfo("改代码", "medium", "in_progress"),
                ),
            ),
        )) as? dev.aircontrol.app.protocol.AcpState
        assertNotNull(planState, "带计划的 AcpState 解不出来")
        assertEquals(2, planState.plan.size, "计划的步骤数丢了")
        assertEquals("in_progress", planState.plan[1].status, "每一步的状态丢了 → 看不出正在做哪步")
        assertEquals("high", planState.plan[0].priority, "优先级丢了")
        assertEquals("读 README", planState.plan[0].content, "步骤正文丢了")

        val ev = clientDecode(encodeMessage(
            AcpEvent("tool_call", "rm -rf /tmp/x", toolCallId = "tc-1", status = "in_progress", atMs = 7L),
        )) as? dev.aircontrol.app.protocol.AcpEvent
        assertNotNull(ev, "AcpEvent 解不出来")
        assertEquals("tc-1", ev.toolCallId, "toolCallId 丢了 → 同一张卡片会刷成两张")
        assertEquals("in_progress", ev.status, "status 丢了 → 卡片看不出跑没跑完")
        assertEquals("rm -rf /tmp/x", ev.text)

        val option = clientDecode(encodeMessage(
            Agents(listOf(AgentOption("opencode", "OpenCode", acp = true, promptImage = true, promptAudio = false)), "x"),
        )) as? dev.aircontrol.app.protocol.Agents
        assertNotNull(option, "Agents 解不出来")
        assertEquals(true, option.available.first().acp, "acp 丢了 → 手机不知道能不能开转录视图")
        assertEquals(false, option.available.first().promptAudio, "能力不能变成 true")
    }

    /**
     * **每一个消息类型都必须有样本。**
     *
     * 没有它的话，往协议里加一条新消息、忘了在 [daemonSamples] 里加一行，
     * 那条消息就**从来没被往返验证过** —— 而漏掉的表现是沉默的。
     */
    @Test
    fun `所有类型都被覆盖到`() {
        val declared = Regex("""@SerialName\("([^"]+)"\)""")
            .findAll(
                java.io.File("src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt").readText(),
            )
            .map { it.groupValues[1] }
            .toSet()
        val covered = daemonSamples().mapNotNull { msg ->
            msg::class.annotations.filterIsInstance<kotlinx.serialization.SerialName>()
                .firstOrNull()?.value
        }.toSet()

        val missing = (declared - covered).sorted()
        assertTrue(
            missing.isEmpty(),
            "这些消息类型没有往返样本（在 daemonSamples 里补一行）：$missing",
        )
    }

    /** 坏帧仍然要被**宽容**地丢掉，而不是抛异常 —— 这是既有契约，别被这次改动破坏。 */
    @Test
    fun `坏帧仍然返回 null 而不是抛异常`() {
        assertEquals(null, clientDecode("not json"))
        assertEquals(null, clientDecode("""{"type":"future_frame","payload":"x"}"""))
        assertEquals(null, decodeMessageOrNull("{}"))
    }
}
