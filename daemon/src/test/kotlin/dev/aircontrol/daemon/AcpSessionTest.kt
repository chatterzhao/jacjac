package dev.aircontrol.daemon


import dev.aircontrol.daemon.JavaExecutable
import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.acp.AcpOption
import dev.aircontrol.daemon.agent.acp.AcpPromptImage
import dev.aircontrol.daemon.agent.acp.AcpSession
import dev.aircontrol.daemon.agent.acp.AcpUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * 所以断言全部打在**Client客户端真的收到了什么**上 —— 假 agent 把收到的答复原样落盘，
 * 我们读那个文件。只验"我们这边函数返回了 true"是没有意义的。
 *
 * | 断言的对象 | 为什么它最容易错 |
 * |---|---|
 * | 审批答复**真的回到Client客户端** | 只验本地返回值 = 只验了一半 |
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
        JavaExecutable.path(),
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
        onApproval: suspend (AcpApproval) -> String? =
            { a -> a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id },
        updates: MutableList<AcpUpdate>? = null,
        block: suspend (AcpSession) -> T,
    ): T = runBlocking {
        val scope = testScope()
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
            assertEquals(
                listOf("fake-login", "fake-terminal-login"),
                agent.authMethods,
                "认证方式要读出来 —— 界面要据此提示",
            )
            // `type` 是判别式：缺省的按官方规定当 `agent` 处理，
            // 只有显式的 "terminal" 才要求我们另起交互式进程
            assertEquals(false, agent.methods[0].isTerminal, "缺 type 的按 agent 处理")
            assertEquals(true, agent.methods[1].isTerminal, "显式 terminal 的要认出来")
            assertEquals(false, agent.loadSession)
            assertTrue(agent.promptImage, "agent 报了 image=true")
            assertEquals(false, agent.promptAudio, "agent 报了 audio=false —— 不能当成支持")
            assertTrue(agent.promptEmbeddedContext)

            assertEquals(FakeAcpAgent.SESSION_ID, session.sessionId)

            val turn = session.prompt("你好")
            assertEquals("end_turn", turn.stopReason, "这一轮该正常结束")
            awaitTrue("${FakeAcpAgent.UPDATES_PER_TURN} 条 transcript 事件到齐") {
                session.updateCount == FakeAcpAgent.UPDATES_PER_TURN
            }
            // 用量：`usage_update` 是**会话语义的状态**，要能一直读到（做成本条），
            // 而不是滚过去就没了
            val usage = session.lastUsage
            assertNotNull(usage, "应当记下 agent 报的用量")
            assertEquals(17223L, usage.used)
            assertEquals(200000L, usage.size)
            assertEquals(0.0125, usage.costAmount, "成本要照实读出来")
            assertEquals("USD", usage.costCurrency)
            // 成本拿不到时是 null 而不是 0 —— 显示 0 等于撒谎
            assertEquals(
                null,
                dev.aircontrol.daemon.agent.acp.AcpUsage.parse(JsonPrimitive("垃圾")),
                "读不出来就该是 null",
            )

            // 斜杠命令表也要留下（Client客户端做命令面板）
            assertEquals(listOf("review"), session.commands.map { it.name })
        }

        // 事件**内容**也要对：界面上要分类型渲染，不能混成一段
        val kinds = updates.map { it.kind }
        assertEquals(3, kinds.count { it == "agent_message_chunk" }, "正文块数不对：$kinds")
        assertEquals(1, kinds.count { it == "agent_thought_chunk" }, "思考块要单独出来：$kinds")
        assertEquals(1, kinds.count { it == "tool_call" }, "工具调用要能显示：$kinds")
        assertEquals(1, kinds.count { it == "usage_update" }, "用量要能显示：$kinds")
        assertEquals(1, kinds.count { it == "available_commands_update" }, "命令表要能拿到：$kinds")
        // 官方 v1 的 11 个变体都要能认出来，**一个都不能落进 unknown**
        assertTrue(
            kinds.none { it == "unknown" },
            "有变体没被认出来（对着 schema 补全）：$kinds",
        )
        assertTrue(
            kinds.all { it in AcpSession.SESSION_UPDATE_KINDS },
            "出现了不在官方变体名单里的 kind：$kinds",
        )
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
     * ② **我们的答复真的回到了Client客户端** —— 靠假 agent 落盘作证。
     */
    /**
     * ★ **「传图」那条的判据** ✓✓：图要真的到 agent 手里 ✓ ——
     * 而且判据是**它自己记的账** ✓（`FAKE_ACP_PROMPT_FILE` ✓），
     * 不是我们这边"发出去了" ✗（这个项目在"看起来成功了"上吃过太多次亏 ✓）。
     *
     * 这条链在 2026-09-24 摸清时是：协议有了 `AcpPrompt.images` ✓、Server服务端按能力位把关并映射成
     * `AcpPromptImage` ✓、app 侧界面也有「图片」入口 ✓ —— **但整条链没有测试** ✗。
     * 这一条补的就是它最要紧的那一半 ✓。
     */
    @Test
    fun `带图的提示真的到了 agent 手里（它自己记账）`() = tempFile { promptFile ->
        withSession(env = mapOf("FAKE_ACP_PROMPT_FILE" to promptFile.absolutePath)) { session ->
            // 一小段 PNG 开头（长度用来断言 ✓，内容不重要 ✓）
            val b64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
            session.prompt("看看这张", listOf(AcpPromptImage(dataBase64 = b64, mimeType = "image/png")))
            val record = promptFile.readText().trim()
            assertTrue(
                record.contains("image:image/png:${b64.length}"),
                "agent 应当自己记下**收到一张 png、长度就是这个**：$record",
            )
            assertTrue(
                record.contains("text:${"看看这张".length}"),
                "正文也要一起到（图和字是同一条消息 ✓）：$record",
            )
        }
    }

    @Test
    fun `审批请求能收到而且答复真的回到了Client客户端`() = tempFile { permissionFile ->
        val seen = CopyOnWriteArrayList<AcpApproval>()
        val answer = withSession(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to permissionFile.absolutePath),
            onApproval = { a ->
                seen.add(a)
                a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id
            },
        ) { session ->
            assertEquals("end_turn", session.prompt("删掉它").stopReason)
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

        assertNotNull(answer, "Client客户端没收到我们的答复（文件都没建）")
        assertTrue(answer.contains("\"outcome\":\"selected\""), "答复形状不对：$answer")
        assertTrue(answer.contains("opt-0-allow_once"), "答复的 optionId 不对：$answer")
    }

    /**
     * **agent 只给 `allow_always` / `reject_always` 时，不能硬编码 `allow_once`。**
     *
     * 选项是 **agent 给的**。硬编码一个它没提供的 optionId，Client客户端会当非法响应 ——
     * 现场表现就是"点了批准，什么都没发生"，而错误信息在别人的 CLI 里。
     */
    @Test
    fun `agent 只给 always 选项时挑的是它真的提供的那个`() = tempFile { f ->
        val answer = withSession(
            env = mapOf(
                "FAKE_ACP_PERMISSION_FILE" to f.absolutePath,
                "FAKE_ACP_OPTION_KINDS" to "allow_always,reject_always",
            ),
            onApproval = { a -> a.options.firstOrNull { it.kind == "allow_always" }?.id ?: a.options.firstOrNull()?.id },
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
            onApproval = { a -> a.options.firstOrNull { it.kind == "reject_once" }?.id ?: a.options.lastOrNull()?.id },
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
        assertNotNull(answer, "Client客户端必须收到答复 —— 不回它就一直等，界面就挂住了")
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
            assertEquals("end_turn", session.prompt("脏数据").stopReason)
            // 畸形那条也被兜住、记成 unknown（不是崩掉），后面 5 条照常到。
            // ⚠️ 这里**只能等到 6** —— 只等到 5 就说明畸形那条之后的事件丢了。
            awaitTrue("畸形那条 + 后续 7 条，一条都不能少") {
                session.updateCount == FakeAcpAgent.UPDATES_PER_TURN + 1
            }
        }
        assertEquals(
            FakeAcpAgent.UPDATES_PER_TURN,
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
     * ACP 默认假设Client客户端（编辑器）提供工作环境：`fs/read_text_file`、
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
            assertEquals("end_turn", session.prompt("只聊天").stopReason)
            awaitTrue("事件到齐") { session.updateCount == FakeAcpAgent.UPDATES_PER_TURN }
        }
        assertTrue(!f.exists(), "这一轮不该有审批：${f.takeIf { it.exists() }?.readText()}")
    }

    // ── ⑤.5 未登录：实测里最常见的拦路虎 ───────────────────────────────────

    /**
     * **agent 说"先登录"时要给出一条可走的路，而不是把 `-32000` 甩出去。**
     *
     * 实测：gemini 未登录时 `session/new` 直接回
     * `{"code":-32000,"message":"Authentication required"}`。
     * 这个码是官方 `ErrorCode` 里定义的那个（不是猜的），所以按 code 判定是对的。
     *
     * 关键是**带上它自己报的登录方式** —— 界面才能显示"用哪种方式登录"，
     * 而且能区分要不要另开一个终端窗口（`terminal` 型）。
     */
    @Test
    fun `未登录时抛出带登录方式的异常而不是裸的错误码`() = tempFile { f ->
        val scope = testScope()
        try {
            val e = runBlocking {
                runCatching {
                    AcpSession.open(
                        command = fakeAcpCommand(),
                        cwd = cwd.absolutePath,
                        scope = scope,
                        onApproval = { a -> a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id },
                        env = mapOf("FAKE_ACP_AUTH_REQUIRED" to "1"),
                    )
                }.exceptionOrNull()
            }
            assertTrue(
                e is dev.aircontrol.daemon.agent.acp.AcpAuthRequiredException,
                "应当是 AcpAuthRequiredException（界面要靠它说人话），实际 $e",
            )
            val methods = (e as dev.aircontrol.daemon.agent.acp.AcpAuthRequiredException).methods
            assertEquals(
                listOf("fake-login", "fake-terminal-login"),
                methods.map { it.id },
                "要把 agent 报的登录方式带出来",
            )
            assertEquals(
                listOf(false, true),
                methods.map { it.isTerminal },
                "terminal 型的要标出来（那种得另开终端窗口，不能走 authenticate）",
            )
        } finally {
            scope.cancel()
        }
    }

    /**
     * **`terminal` 型的登录方式禁止走 `authenticate`。**
     *
     * 官方原文：terminal 型「the client MUST NOT pass this method to `authenticate`」——
     * Client客户端要另起一个交互式进程。传过去Client客户端会拒，而现场表现是"点了登录没反应"。
     * 所以在我们这端就拦掉，错得越早越清楚。
     */
    @Test
    fun `terminal 型的登录方式被拦在 authenticate 之外`() = tempFile { f ->
        withSession(env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath)) { session ->
            val e = runCatching { session.authenticate("fake-terminal-login") }.exceptionOrNull()
            assertTrue(e is IllegalArgumentException, "应当直接拦掉，实际 $e")
            assertTrue(
                e!!.message!!.contains("terminal"),
                "拦下来时要说清楚原因：${e.message}",
            )
        }
    }

    // ── ⑤.6 对**真 agent** 跑一轮（默认不跑）───────────────────────────────

    /**
     * 拿**真的** opencode 跑完整一轮：握手 → 开会话 → 提问 → 收事件。
     *
     * ## ⚠️ 默认不跑，要显式开：`AIRCONTROL_LIVE_AGENT=1`
     *
     * 它起的是别人写的 CLI，要不要登录、版本会不会变、跑多久，都不由我们控制 ——
     * 放进默认套件就是加一个抖动源。而"实现能不能吃下真 agent"这个结论
     * **不能靠一条会飘的测试来保证**，所以拆开：
     * · 假 agent 覆盖全部边界（永远跑）；
     * · 真 agent 作为**验收证据**（显式开）。
     *
     * 选中 opencode 是因为实测它是本机唯一**不需要额外配置就能跑完一轮**的
     * （gemini / qwen 要登录，cline 也要）。
     */
    @Test
    fun `对真的 opencode 能跑完一轮`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_AGENT") != "1") {
            println(
                "[skip] 真 agent 默认不跑（要登录、启动耗时不受控）。" +
                    "要看证据：AIRCONTROL_LIVE_AGENT=1 ./gradlew :daemon:test --tests '*AcpSessionTest'",
            )
            return@runBlocking
        }
        val opencode = which("opencode")
        if (opencode == null) {
            println("[skip] 本机没装 opencode —— 没验到真 agent")
            return@runBlocking
        }

        val scope = testScope()
        val seen = CopyOnWriteArrayList<AcpUpdate>()
        try {
            val session = AcpSession.open(
                command = listOf(opencode, "acp"),
                cwd = cwd.absolutePath,
                scope = scope,
                onApproval = { a -> a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id },
                onUpdate = { seen.add(it) },
            )
            try {
                assertEquals(1, session.agent.protocolVersion, "应当协商到 v1")
                val turn = session.prompt("只回答两个字：收到", timeoutMs = 120_000)
                // ⚠️ 实测：`usage_update` 是在**收尾时异步**推来的，`prompt()` 返回那一刻
                // 常常还没到。所以这里必须等 —— 而且这条断言本身就是设计约束：
                // **成本/上下文条要事件驱动地更新**，不能在 prompt() 返回时读一次就完事，
                // 否则那个表永远不会亮（而那看起来就像"agent 不支持成本"）。
                val gotUsage = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                    while (session.lastUsage == null) kotlinx.coroutines.delay(50)
                    true
                }
                assertTrue(
                    gotUsage == true,
                    "等不到 usage_update —— 成本/上下文条会永远是空的",
                )
                assertEquals(
                    200_000L,
                    session.lastUsage!!.size,
                    "上下文窗口应该报出来",
                )
                println(
                    "[live] stopReason=${turn.stopReason} 事件=${seen.size} " +
                        "种类=${seen.groupingBy { it.kind }.eachCount()} " +
                        "用量=${session.lastUsage} 命令=${session.commands.map { it.name }}",
                )
                assertEquals("end_turn", turn.stopReason)
                assertTrue(seen.any { it.kind == "agent_message_chunk" }, "应当有正文块")
                // 一轮跑完必须有可见的事件，否则"看起来在跑其实没输出"
                assertTrue(session.updateCount > 0, "一条事件都没有 = 界面会是空白")
            } finally {
                runCatching { session.close() }
            }
        } finally {
            scope.cancel()
        }
    }

    /** 本机有没有这个可执行文件。没有就**打印跳过**，不假装通过。 */
    private fun which(name: String): String? = runCatching {
        val p = ProcessBuilder("which", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out.takeIf { it.isNotBlank() && p.exitValue() == 0 }
    }.getOrNull()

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
        val denied = AcpSession.permissionOutcome(emptyList(), selectedOptionId = "x").toString()
        assertTrue(denied.contains("cancelled"), "没有可选的就只能 cancelled：$denied")
        val nobody = AcpSession.permissionOutcome(
            listOf(AcpOption("o1", "允许", "allow_once")),
            selectedOptionId = null,
        ).toString()
        assertTrue(nobody.contains("cancelled"), "没人决定就是 cancelled：$nobody")
    }
}
