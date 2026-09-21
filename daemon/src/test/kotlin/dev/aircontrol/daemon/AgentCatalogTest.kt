package dev.aircontrol.daemon

import dev.aircontrol.daemon.integration.AgentCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * **智能体目录**的验收（[AgentCatalog]）。
 *
 * ## 这个测试守的是一条纪律，不是一段逻辑
 *
 * 目录里每个 [dev.aircontrol.daemon.integration.AgentSpec.acpArgs] 都是一句断言：
 * 「我亲手和这个 CLI 握过手」。这句话**没法靠代码验真假** —— 能验的只有它的
 * **证据链**：填了 ACP 参数就必须填实测证据，而且是像样的证据。
 *
 * 为什么值得专门守：把猜的启动参数写进目录，现场表现是**点了没反应** ——
 * 用户看到的是一个**坏掉的功能**，而不是一个**不支持的功能**。
 * 这两者该给的反馈完全不同（`integration-strategy.md` §4「能力必须可见」）。
 */
class AgentCatalogTest {

    /**
     * **填了 ACP 参数就必须有实测证据。**
     *
     * 这是整个目录最重要的一条：没有它，"我实测过"这句话会随着时间
     * 退化成"我记得好像可以"。
     */
    @Test
    fun `没有实测证据就不许填 ACP 启动参数`() {
        val offenders = AgentCatalog.ALL.filter { it.hasAcp && it.evidence.isBlank() }
        assertTrue(
            offenders.isEmpty(),
            "这些条目填了 ACP 参数却没有实测证据：" +
                offenders.map { it.command } +
                " —— 要么补上实测，要么把 acpArgs 清空（走终端）",
        )
    }

    /** 每条都得有证据 —— 包括"为什么不支持"也是一条结论，写清楚比空着强。 */
    @Test
    fun `每个条目都要写明结论或理由`() {
        val offenders = AgentCatalog.ALL.filter { it.evidence.isBlank() }
        assertTrue(offenders.isEmpty(), "这些条目没写理由：${offenders.map { it.command }}")
    }

    /**
     * 证据里要**带上版本与日期**。
     *
     * CLI 天天变，一年前的结论不是今天的事实。写清版本+日期，下次才知道
     * 要不要重测（而不是把旧结论当永恒真理）。
     */
    @Test
    fun `证据要带上版本与实测日期`() {
        val offenders = AgentCatalog.ALL.filter { it.hasAcp && !it.evidence.contains(AgentCatalog.VERIFIED_ON) }
        assertTrue(
            offenders.isEmpty(),
            "这些条目的证据没写实测日期（${AgentCatalog.VERIFIED_ON}）：${offenders.map { it.command }}",
        )
    }

    /** 参数里不能留占位符/待办 —— 那种东西一上生产就是"点了没反应"。 */
    @Test
    fun `ACP 参数里不许有占位符`() {
        val bad = listOf("TODO", "FIXME", "XXX", "<", ">", "...", "待补")
        AgentCatalog.ALL.forEach { spec ->
            spec.acpArgs.orEmpty().forEach { arg ->
                assertTrue(
                    bad.none { arg.contains(it) },
                    "${spec.command} 的参数 '$arg' 看着像占位符",
                )
                assertTrue(arg.isNotBlank(), "${spec.command} 有空参数")
            }
        }
    }

    /** 启动命令 = 可执行文件 + 参数，顺序不能反（反了就是"参数当命令跑"）。 */
    @Test
    fun `启动命令是可执行文件在前`() {
        val cline = AgentCatalog.byCommand("cline")
        assertEquals(listOf("cline", "--acp"), cline?.acpCommand())
        val opencode = AgentCatalog.byCommand("opencode")
        assertEquals(listOf("opencode", "acp"), opencode?.acpCommand())
        assertNull(AgentCatalog.byCommand("claude")?.acpCommand(), "claude 没有已验证的 ACP 参数")
    }

    /**
     * **能力按 agent 报的来，不能"协议支持就都开"。**
     *
     * 实测 cline 报 `audio:false`、opencode 压根不报 audio。要是照
     * "协议支持 image/audio" 去写，界面就会给出两个点不动的按钮。
     * 所以这里断言**它们不是全都一样** —— 抄成一排 `true` 会被抓出来。
     */
    @Test
    fun `能力差异被如实记下来了`() {
        val verified = AgentCatalog.ALL.filter { it.hasAcp }
        assertEquals(
            false,
            AgentCatalog.byCommand("cline")?.promptAudio,
            "实测 cline 报 audio=false —— 不能当成支持",
        )
        assertEquals(
            false,
            AgentCatalog.byCommand("opencode")?.promptAudio,
            "实测 opencode 没报 audio —— 不能当成支持",
        )
        assertTrue(
            verified.any { it.promptAudio } && verified.any { !it.promptAudio },
            "全都一样就说明没在按 agent 报的记：" + verified.map { it.command to it.promptAudio },
        )
    }

    /** 已验证的 ACP agent 就是实测握手成功的那 4 个。**加一个是有意行为** —— 改它即改这次评审。 */
    @Test
    fun `已验证 ACP 的名单就是实测握手成功的那几个`() {
        assertEquals(
            listOf("cline", "gemini", "opencode", "qwen"),
            AgentCatalog.ALL.filter { it.hasAcp }.map { it.command }.sorted(),
            "名单变了就要同步更新 docs/structured-agent.md §10 的实测矩阵",
        )
    }

    /** 命令名不能重复 —— 重复了 `byCommand` 会静默取到前一个，排障很难看。 */
    @Test
    fun `命令名唯一`() {
        val dup = AgentCatalog.ALL.groupingBy { it.command }.eachCount().filter { it.value > 1 }
        assertTrue(dup.isEmpty(), "命令名重复：$dup")
    }

    /** 名字都得是给人看的（不能空、不能等于命令名）。 */
    @Test
    fun `每个条目都有给人看的名字`() {
        AgentCatalog.ALL.forEach { spec ->
            assertTrue(spec.label.isNotBlank(), "${spec.command} 没名字")
            assertTrue(spec.label != spec.command, "${spec.command} 的名字跟命令名一样，界面上看不出是什么")
        }
    }

    /**
     * 探测**只查可执行文件**，不启动它们、不改任何配置 ——
     * 「管道不碰用户环境」的延伸。这里用注入的判定函数验行为，
     * 于是测试也不依赖本机装了什么。
     */
    @Test
    fun `探测只报告装了哪些且保持目录顺序`() {
        val installed = setOf("gemini", "claude", "goose")
        val got = AgentCatalog.detect { it in installed }
        assertEquals(
            installed,
            got.map { it.command }.toSet(),
            "探测结果不对：${got.map { it.command }}",
        )
        assertEquals(
            AgentCatalog.ALL.filter { it.command in installed }.map { it.command },
            got.map { it.command },
            "顺序应当跟目录一致（界面上的顺序才稳定）",
        )
    }

    /** 一个都没装时返回空，而不是报错或给假条目。 */
    @Test
    fun `一个都没装时返回空`() {
        assertEquals(emptyList(), AgentCatalog.detect { false })
    }

    /** 没见过的 CLI → `null`，调用方据此回落终端。**不猜**它支不支持 ACP。 */
    @Test
    fun `没见过的 CLI 返回 null 而不是猜一个`() {
        assertNull(AgentCatalog.byCommand("something-nobody-has"))
        assertNull(AgentCatalog.byCommand(""))
    }
}
