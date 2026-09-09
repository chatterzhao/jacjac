# 外部参考项目精读结论

> 本地源码：`../references/`（见其 README.md 索引，已 gitignore 不入库）
> 本文是精读后的结论沉淀：AirControl 蓝图中哪些设计被参考实现验证、哪些踩坑要规避。

## 1. 项目全貌

| 仓库 | 定位 | 工程量 |
|---|---|---|
| `deepseek-harness-mobile`（DSH Mobile） | Kuikly/KMP 一码三端 App，按 DeepSeek Harness 官方 Host 协议远程控制电脑上的 Agent 运行时 | commonMain 约 1.3 万行 Kotlin；三端宿主各 3-4 千行 |
| `dsh-scan-remote` | DSH Host 扫码配对插件 + 无账号 WSS Relay（App 配套服务端） | TS 插件 + Relay 全源码，含 E2EE 与跨实现测试向量 |

DSH Mobile 自述定位与 AirControl 完全同构：**“目标不是把 Harness 翻译成 Kotlin，而是用 Kotlin/Kuikly 做宿主界面，连到电脑上的 Host”**——Agent 循环在电脑，手机负责连接、交互、渲染。

## 2. 直接吸收进 AirControl 文档的结论

以下结论已写入正式文档，此处只记出处：

| 结论 | 落点 | 参考源码 |
|---|---|---|
| 协议文档区分“协议有/已实现”，维护“明确不接”清单 | [protocol.md](protocol.md) 体例与第 6 节 | `docs/app-host-protocol.md` |
| 世代号重连状态机（请求 ID 编世代、generation-cancelled、1 秒重连、就绪顺序） | [protocol.md](protocol.md) 第 4 节 | `DshHostProtocol.kt` L390-671 |
| 恢复观察而非重新执行（adopt 现有会话流） | [protocol.md](protocol.md) 第 4.3 节 | `adoptLiveStream()` |
| 连接守门类：回调带世代+模式双校验 | [protocol.md](protocol.md) 第 4.1 节 | `DshConnectionCoordinator.kt`（30 行，可近乎原样借鉴） |
| 快照帧 vs 增量帧分流（覆盖 vs 补 seq） | [protocol.md](protocol.md) 第 2 节 | 帧处理器 `replaceQueue/replaceJobs/applySubscribed` |
| 宽类型容错：保留未知字段、解析失败降级、不断流 | [protocol.md](protocol.md) 第 1 节 | 帧处理 runCatching + 日志跳过 |
| 增量 Markdown 渲染（冻结封口块/只解析尾部/围栏 display-only 补闭合/16ms 合帧） | [protocol.md](protocol.md) 第 5 节 | `DshIncrementalMarkdown.kt`、`DshStreamingMarkdown.kt` |
| 通道按生命周期拆分（会话内事件 vs 全局事件） | [architecture.md](architecture.md) ADR-3 补充 | `events.mux` / `events.host` 双流 |
| 平台差异下沉 Module、共享层统一业务 | [architecture.md](architecture.md) 第 2 节 | `commonMain` 分层 + 三端 `Modules/` |

## 3. 扫码直连与安全设计（ADR-5 的修订依据）

`dsh-scan-remote` 的配对协议五步（详见其 README.zh-CN.md）：

1. Host 生成 32 字节主密钥，HKDF 派生 `claimToken`；
2. Host 向 Relay 只提交 `SHA-256(claimToken)`；
3. 二维码 fragment：`{PUBLIC_RELAY_URL}/app/#/pair?id={pairId}&key={masterKey}`；
4. App `POST /pair/claim-device`，Host `POST /pair/confirm`；
5. App 取 access-ticket 后建 WSS 隧道（ticket 只走 Authorization 头）。

关键设计决策：

- **密钥在 URL fragment**：`#` 后内容不随 HTTP 发出，Relay 拿不到；
- **两端出站会合**：Host 与 App 都主动连 Relay，`sealed-tunnel-v1` 密封转发，Relay 只见密文，Host 的 3080 永不开公网；
- **诚实标注密码学局限**：v1 是二维码 PSK、无前向保密，Noise IK 列入 v2——AirControl 的安全演进可直接复用此路线；
- **双地址分离**（重要踩坑）：`relay`（电脑出站连 Relay 的地址）与 `publicRelayUrl`（写进二维码、手机入站的地址）是两个独立配置，公网部署时才合一；
- **二维码是短期会话凭证**：码内地址生成时刻写死，换 Wi-Fi/热点必失效，须改配置+重启+重扫新码；
- **手机零秘密**：API Key 只配在电脑端 Host。

## 4. 三端现实成本（对 Kuikly 预期的校准）

参考实现证明了 Kuikly 路线可行，但不是“零三端成本”：

- 三端宿主各 3-4 千行 ObjC/Swift/ArkTS 桥接代码是绕不开的（WebSocket、扫码、SSH、存储）；
- iOS 有硬限制：SSH 依赖（NMSSH + OpenSSL）模拟器编不过，只支持真机切片；ATS 拦公网 HTTP；
- Android 后台进程会被系统/厂商回收，SSH/隧道需前台服务保活；
- 流式 Markdown 直接复用现成组件（`KuiklyMarkdown`、`KuiklyWebview`），基础能力先查组件市场，别自写；
- `KuiklyUI-AI` 提供 DSL 规则与 Skills，可喂给 Cursor/Claude Code——对 AirControl 的 AI 编码工作流直接可用。

## 5. 与 AirControl 蓝图的差异（保留判断）

| 项 | DSH Mobile | AirControl | 判断 |
|---|---|---|---|
| 终端交互 | HTTP RPC + 事件流，无终端仿真 | SSH + tmux + xterm.js 伪终端 | AirControl 更重；其 RPC 状态机可借，传输层不同 |
| 执行端侵入性 | 不侵入电脑（只连回环 3080） | Daemon 内嵌 SSHD + 管 tmux + 屏幕捕获 | AirControl 执行端职责大得多，Phase 0 先验证的正是这段 |
| 差异化 | 绑定单一 Agent 家族 | 换脑机制兼容任意 AI CLI + 终端级透明渲染 | AirControl 定位更深一层，无双产品冲突 |
| API Key 位置 | 电脑端，手机零秘密 | PIN + 指纹（未定密钥位置） | 建议 ADR-5 补充吸收“手机零秘密”原则 |
