package dev.aircontrol.daemon

import dev.aircontrol.daemon.brain.acp.AcpApproval
import dev.aircontrol.daemon.brain.acp.AcpOption
import dev.aircontrol.daemon.brain.acp.AcpSession
import dev.aircontrol.daemon.brain.acp.AcpUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **ACP 会话驱动**的验收（[AcpSession]）。
 *
 * ## 这组测试钉的是什么
 *
 * 「我们这端是管道」这句话在 ACP 上的落点就是这一个类。它的每一个错都不是崩溃、
 * 而是**沉默的行为不对**：批准了没生效、事件收不全、agent 找不到文件。
 * 所以断言全部打在**对端真的收到了什么**上 —— 假 agent 把收到的答复原样落盘，
 * 我们读那个文件。只验"我们这边函数返回了 true"是没有意义的。
 *
 * | 断言的对象 | 为什么它最容易错 |
 * |---|---|
 * | 审批答复**真的回到对端** | 只验本地返回值 = 只验了一半 |
 * | 选项是 **agent 给的**，不能硬编码 `allow_once` | 硬编码 = "点了批准但没反应" |
 * | 没人决定 → `cancelled`，**不替 CLI 裁决** | 替他决定就是越过了管道边界 |
 * | 畸形报文**打不垮** transcript | 抛一次就静默停更，最难查 |
 * | `fs=false` 的能力面 | 接受反向能力 = 新增信任面 |
 * | cwd 同时给进程和 `session/new` | 只报不设 → agent 在**错的目录**里干活 |
 */
class AcpSessionTest {

    private val cwd = Files.createTempDirectory("acp-cwd").toFile()

    /** 假 agent 跑在**同一个 classpath** 的另一个 JVM 上 —— 不依赖任何外部解释器。 */
    private fun fakeAcpCommand(): List<String> = listOf(
        File(System.getProperty("java.home"), "bin/java").absolutePath,
        "-cp", System.getProperty("java.class.path"),
        "dev.aircontrol.daemon.FakeAcpAgent",
    )

    /** 一个"落盘文件"，跑完删掉。 */
    private fun <T> tempFile(block: (File) -> T): T {
        val f = Files.createTempFile("acp-out", ".txt").toFile().apply { delete() }
        try {
            return block(f)
        } finally {
            f.delete()
        }
    }

    /**
     * 等条件成立；**超时就是失败**（[AssertionError]），不是静默放过。
     *
     * 为什么需要它：通知是**异步投递**给消费方的，`session/prompt` 返回时
     * 最后一条可能还在路上。用固定 `sleep` 糊过去会让测试变慢又变飘；
     * 等一个明确的同步点（`updateCount`）才是准的。
     */
    private suspend fun awaitTrue(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            kotlinx.coroutines.delay(20)
        }
        throw AssertionError("等不到：$what（等了 ${timeoutMs}ms）")
    }

    private fun <T> withSession(
        env: Map<String, String> = emptyMap(),
        onApproval: suspend (AcpApproval) -> Boolean? = { true },
        updates: MutableList<AcpUpdate>? = null,
        block: suspend (AcpSession) -> T,
    ): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = AcpSession.open(
            command = fakeAcpCommand(),
            cwd = cwd.absolutePath,
            scope = scope,
            onApproval = onApproval,
            onUpdate = { updates?.add(it) },
            env = env,
        )
        try {
            block(session)
        } finally {
            runCatching { session.close() }
            scope.cancel()
        }
    }

    // ── ① 完整一轮 ──────────────────────────────────────────────────────────

    /**
     * 握手 → 开会话 → 跑一轮 → 事件带出来 → 审批走完 → `stopReason`。
     *
     * 这一条是"这条路能不能用"的总账。任何一环断了都会在这里露出来。
     */
    @Test
    fun `一轮对话能跑完并且 transcript 事件带得出来`() = tempFile { permissionFile ->
        val updates = CopyOnWriteArrayList<AcpUpdate>()
        withSession(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to permissionFile.absolutePath),
            updates = updates,
        ) { session ->
            // 能力协商：**必须按 agent 报的来**。假 agent 故意报 image=true / audio=false，
            // 于是"照协议支持来"（两个都 true）会在这里露馅。
            val agent = session.agent
            assertEquals(1, agent.protocolVersion, "应当协商到 ACP v1")
            assertEquals(listOf("oauth"), agent.authMethods, "认证方式要读出来 —— 界面要据此提示")
            assertEquals(false, agent.loadSession)
            assertTrue(agent.promptImage, "agent 报了 image=true")
            assertEquals(false, agent.promptAudio, "agent 报了 audio=false —— 不能当成支持")
            assertTrue(agent.promptEmbeddedContext)

            assertEquals(FakeAcpAgent.SESSION_ID, session.sessionId)

            val stop = session.prompt("你好")
            assertEquals("end_turn", stop, "这一轮该正常结束")
            awaitTrue("5 条 transcript 事件到齐") { session.updateCount == 5 }
        }

        // 事件**内容**也要对：界面上要分类型渲染，不能混成一段
        val kinds = updates.map { it.kind }
        assertEquals(3, kinds.count { it == "agent_message_chunk" }, "正文块数不对：$kinds")
        assertEquals(1, kinds.count { it == "agent_thought_chunk" }, "思考块要单独出来：$kinds")
        assertEquals(1, kinds.count { it == "tool_call" }, "工具调用要能显示：$kinds")
        assertEquals("块 0", updates.first { it.kind == "agent_message_chunk" }.text)
        assertEquals(
            "rm -rf /tmp/whatever",
            updates.first { it.kind == "tool_call" }.text,
            "工具调用要带上能给人看的标题",
        )
    }

    // ── ② 审批真的走通 ──────────────────────────────────────────────────────

    /**
     * **整件事的重点。**
     *
     * 审批是**它反过来问我们**。验两件事：① 请求本身收到了、且带够信息给人看；
     * ② **我们的答复真的回到了对端** —— 靠假 agent 落盘作证。
     */
    @Test
    fun `审批请求能收到而且答复真的回到了对端`() = tempFile { permissionFile ->
        val seen = CopyOnWriteArrayList<AcpApproval>()
        val answer = withSession(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to permissionFile.absolutePath),
            onApproval = { a ->
                seen.add(a)
                true
            },
        ) { session ->
            assertEquals("end_turn", session.prompt("删掉它"))
            permissionFile.takeIf { it.exists() }?.readText()
        }

        val approval = seen.firstOrNull()
        assertNotNull(approval, "应当收到一条审批请求")
        // 给人看的信息必须**完整**：盲批等于安全漏洞
        assertTrue(
            approval.tool.contains("删除临时目录") || approval.detail.contains("删除临时目录"),
            "审批卡上要有可读的标题：tool=${approval.tool} detail=${approval.detail}",
        )
        assertTrue(
            approval.detail.contains("rm -rf /tmp/whatever"),
            "审批卡上要有**完整命令**（不截断）：${approval.detail}",
        )
        assertEquals(
            listOf("allow_once", "reject_once"),
            approval.options.map { it.kind },
            "选项要原样带给界面：" + approval.options,
        )

        assertNotNull(answer, "对端没收到我们的答复（文件都没建）")
        assertTrue(answer.contains("\"outcome\":\"selected\""), "答复形状不对：$answer")
        assertTrue(answer.contains("opt-0-allow_once"), "答复的 optionId 不对：$answer")
    }

    /**
     * **agent 只给 `allow_always` / `reject_always` 时，不能硬编码 `allow_once`。**
     *
     * 选项是 **agent 给的**。硬编码一个它没提供的 optionId，对端会当非法响应 ——
     * 现场表现就是"点了批准，什么都没发生"，而错误信息在别人的 CLI 里。
     */
    @Test
    fun `agent 只给 always 选项时挑的是它真的提供的那个`() = tempFile { f ->
        val answer = withSession(
            env = mapOf(
                "FAKE_ACP_PERMISSION_FILE" to f.absolutePath,
                "FAKE_ACP_OPTION_KINDS" to "allow_always,reject_always",
            ),
            onApproval = { true },
        ) { session ->
            session.prompt("随便")
            f.takeIf { it.exists() }?.readText()
        }
        assertNotNull(answer)
        assertTrue(
            answer.contains("opt-0-allow_always"),
            "应当挑它给的 allow_always，而不是它没有的 allow_once：$answer",
        )
    }

    /** 拒绝也要落到**它给的**那个拒绝选项上，而且不能"拒了却批了"。 */
    @Test
    fun `拒绝走的是 reject 选项`() = tempFile { f ->
        val answer = withSession(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            onApproval = { false },
        ) { session ->
            session.prompt("别删")
            f.takeIf { it.exists() }?.readText()
        }
        assertNotNull(answer)
        assertTrue(answer.contains("opt-1-reject_once"), "拒绝该选 reject_once：$answer")
        assertTrue(!answer.contains("allow"), "拒绝里不能出现 allow：$answer")
    }

    /**
     * **没人决定 → `cancelled`，把决定权交回 CLI。**
     *
     * 这正是"我们只做管道"的边界：手机不在线、或超时，我们**不替水源做决定**。
     * `cancelled` 在 ACP 里就是"用户没给决定"的合法表达。
     */
    @Test
    fun `没人决定时回 cancelled 而不是替 CLI 裁决`() = tempFile { f ->
        val answer = withSession(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            onApproval = { null },
        ) { session ->
            session.prompt("没人管")
            f.takeIf { it.exists() }?.readText()
        }
        assertNotNull(answer, "对端必须收到答复 —— 不回它就一直等，界面就挂住了")
        assertTrue(answer.contains("\"outcome\":\"cancelled\""), "应当是 cancelled：$answer")
        assertTrue(!answer.contains("allow"), "没人决定时绝不能替它批：$answer")
    }

    // ── ③ 脏数据打不垮管道 ──────────────────────────────────────────────────

    /**
     * **一条畸形报文不能打死 transcript。**
     *
     * 解析抛异常是在**收通知的协程**里 —— 抛一次那个协程就没了，
     * 之后所有事件静默丢失，而界面上只表现为"agent 不说话了"。
     * 对面是别人写的 CLI，脏数据是现实。
     */
    @Test
    fun `畸形 session-update 不会打死事件流`() = tempFile { f ->
        val updates = CopyOnWriteArrayList<AcpUpdate>()
        withSession(
            env = mapOf(
                "FAKE_ACP_PERMISSION_FILE" to f.absolutePath,
                "FAKE_ACP_BAD_UPDATE" to "1",
            ),
            updates = updates,
        ) { session ->
            assertEquals("end_turn", session.prompt("脏数据"))
            // 畸形那条也被兜住、记成 unknown（不是崩掉），后面 5 条照常到。
            // ⚠️ 这里**只能等到 6** —— 只等到 5 就说明畸形那条之后的事件丢了。
            awaitTrue("畸形那条 + 后续 5 条 = 6 条，一条都不能少") {
                session.updateCount == 6
            }
        }
        assertEquals(
            5,
            updates.count { it.kind != "unknown" },
            "畸形那条之后的事件必须照常送达：${updates.map { it.kind }}",
        )
        assertEquals(
            1,
            updates.count { it.kind == "unknown" },
            "畸形那条要被兜成 unknown 而不是丢掉：${updates.map { it.kind }}",
        )
    }

    /** 畸形报文单独测一遍纯函数 —— 保证它是**兜住**而不是"碰巧没抛"。 */
    @Test
    fun `parseUpdate 对非对象参数不抛`() {
        val u = AcpSession.parseUpdate(JsonPrimitive("这不是个对象"))
        assertEquals("unknown", u.kind)
        assertTrue(u.text == null)
        val u2 = AcpSession.parseUpdate(buildJsonObject { put("update", JsonPrimitive(1)) })
        assertEquals("unknown", u2.kind)
    }

    // ── ④ 我们声明出去的能力面 ──────────────────────────────────────────────

    /**
     * **`clientCapabilities.fs` 必须存在，但值给 `false`。**
     *
     * ACP 默认假设客户端（编辑器）提供工作环境：`fs/read_text_file`、
     * `fs/write_text_file` 都是 **agent 反过来要求我们**读宿主文件。
     * 接受它等于新增一个信任面。而我们不是编辑器 —— agent 自己有磁盘工具。
     *
     * 这条断言直接读**假 agent 收到的 initialize 参数**，验的是"我们真的声明了最小面"，
     * 而不是"我们代码里写着 false"。
     */
    @Test
    fun `握手声明的是最小能力面`() = tempFile { initFile ->
        withSession(env = mapOf("FAKE_ACP_INIT_FILE" to initFile.absolutePath)) { session ->
            assertNotNull(session.sessionId)
        }
        assertTrue(initFile.exists(), "假 agent 没记到 initialize 参数")
        val sent = initFile.readText()
        assertTrue(sent.contains("\"protocolVersion\":1"), "要报协议版本 1：$sent")
        assertTrue(
            sent.contains("\"readTextFile\":false") && sent.contains("\"writeTextFile\":false"),
            "fs 键必须存在且为 false —— 不接受反向读宿主文件：$sent",
        )
    }

    // ── ④.5 agent 真的在被指定的目录里干活 ─────────────────────────────────

    /**
     * **cwd 要同时给两处**：进程的启动目录 + `session/new` 里报的 cwd。
     *
     * 只报不设是个很隐蔽的错：协议上一切正常、agent 也照常回答，
     * 但它读写的文件落在 **daemon 自己的**目录里 —— 用户看到的是
     * "它说改了，可我在项目里找不到"。这种错在真机上极难定位。
     *
     * 这里读的是子进程**自己的** `user.dir`，不是我们以为自己传了什么。
     */
    @Test
    fun `agent 进程真的在被指定的工作目录里跑`() = tempFile { cwdFile ->
        withSession(env = mapOf("FAKE_ACP_CWD_FILE" to cwdFile.absolutePath)) { session ->
            assertNotNull(session.sessionId)
        }
        assertTrue(cwdFile.exists(), "假 agent 没报告自己的工作目录")
        assertEquals(
            cwd.canonicalPath,
            cwdFile.readText().trim(),
            "agent 的进程工作目录不对 —— 它会在**错的目录**里读写文件",
        )
    }

    // ── ⑤ 没有审批的那条路 ──────────────────────────────────────────────────

    /** agent 这一轮不问审批时，也得正常跑完 —— 不是每一轮都有审批。 */
    @Test
    fun `没有审批请求的一轮也能正常跑完`() = tempFile { f ->
        val updates = CopyOnWriteArrayList<AcpUpdate>()
        withSession(
            env = mapOf(
                "FAKE_ACP_PERMISSION_FILE" to f.absolutePath,
                "FAKE_ACP_ASK" to "0",
            ),
            updates = updates,
        ) { session ->
            assertEquals("end_turn", session.prompt("只聊天"))
            awaitTrue("5 条 transcript 事件到齐") { session.updateCount == 5 }
        }
        assertTrue(!f.exists(), "这一轮不该有审批：${f.takeIf { it.exists() }?.readText()}")
    }

    // ── ⑥ 纯函数（不依赖子进程，跑得快）────────────────────────────────────

    /** 挑选项的兜底：agent 用了**私有 kind** 时，退回它给的第一个合法选项。 */
    @Test
    fun `私有 kind 的选项退回第一个而不是编一个不存在的 id`() {
        val options = listOf(
            AcpOption("x1", "自定义允许", "custom_allow"),
            AcpOption("x2", "自定义拒绝", "custom_reject"),
        )
        assertEquals("x1", AcpSession.pickOptionId(options, allow = true))
        assertEquals("x1", AcpSession.pickOptionId(options, allow = false))
        assertEquals(null, AcpSession.pickOptionId(emptyList(), allow = true), "一个都没有就返回 null")
    }

    /** 一个选项都没有时 → `cancelled`（不是编一个 id 出去）。 */
    @Test
    fun `没有选项时回 cancelled`() {
        val denied = AcpSession.permissionOutcome(emptyList(), allow = true).toString()
        assertTrue(denied.contains("cancelled"), "没有可选的就只能 cancelled：$denied")
        val nobody = AcpSession.permissionOutcome(
            listOf(AcpOption("o1", "允许", "allow_once")),
            allow = null,
        ).toString()
        assertTrue(nobody.contains("cancelled"), "没人决定就是 cancelled：$nobody")
    }
}
