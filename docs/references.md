# 外部参考项目精读结论

> 本地源码：`../references/`（见其 README.md 索引，已 gitignore 不入库）
> 本文是精读后的结论沉淀：AirControl 蓝图中哪些设计被参考实现验证、哪些踩坑要规避。

## 1. 项目全貌

| 仓库 | 定位 | 工程量 |
|---|---|---|
| `deepseek-harness-mobile`（DSH Mobile） | Kuikly/KMP 一码三个平台 App，按 DeepSeek Harness 官方 Host 协议远程控制电脑上的 Agent 运行时 | commonMain 约 1.3 万行 Kotlin；三个平台宿主各 3-4 千行 |
| `dsh-scan-remote` | DSH Host 扫码配对插件 + 无账号 WSS Relay（App 配套Server服务端） | TS 插件 + Relay 全源码，含 E2EE 与跨实现测试向量 |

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
| 平台差异下沉 Module、共享层统一业务 | [architecture.md](architecture.md) 第 2 节 | `commonMain` 分层 + 三个平台 `Modules/` |

## 3. 扫码直连与安全设计（ADR-5 的修订依据）

`dsh-scan-remote` 的配对协议五步（详见其 README.zh-CN.md）：

1. Host 生成 32 字节主密钥，HKDF 派生 `claimToken`；
2. Host 向 Relay 只提交 `SHA-256(claimToken)`；
3. 二维码 fragment：`{PUBLIC_RELAY_URL}/app/#/pair?id={pairId}&key={masterKey}`；
4. App `POST /pair/claim-device`，Host `POST /pair/confirm`；
5. App 取 access-ticket 后建 WSS 隧道（ticket 只走 Authorization 头）。

关键设计决策：

- **密钥在 URL fragment**：`#` 后内容不随 HTTP 发出，Relay 拿不到；
- **两边出站会合**：Host 与 App 都主动连 Relay，`sealed-tunnel-v1` 密封转发，Relay 只见密文，Host 的 3080 永不开公网；
- **诚实标注密码学局限**：v1 是二维码 PSK、无前向保密，Noise IK 列入 v2——AirControl 的安全演进可直接复用此路线；
- **双地址分离**（重要踩坑）：`relay`（电脑出站连 Relay 的地址）与 `publicRelayUrl`（写进二维码、手机入站的地址）是两个独立配置，公网部署时才合一；
- **二维码是短期会话凭证**：码内地址生成时刻写死，换 Wi-Fi/热点必失效，须改配置+重启+重扫新码；
- **手机零秘密**：API Key 只配在电脑端 Host。

## 4. 三个平台现实成本（对 Kuikly 预期的校准）

参考实现证明了 Kuikly 路线可行，但不是“零三个平台成本”：

- 三个平台宿主各 3-4 千行 ObjC/Swift/ArkTS 桥接代码是绕不开的（WebSocket、扫码、SSH、存储）；
- iOS 有硬限制：SSH 依赖（NMSSH + OpenSSL）模拟器编不过，只支持真机切片；ATS 拦公网 HTTP；
- Android 后台进程会被系统/厂商回收，SSH/隧道需前台服务保活；
- 流式 Markdown 直接复用现成组件（`KuiklyMarkdown`、`KuiklyWebview`），基础能力先查组件市场，别自写；
- `KuiklyUI-AI` 提供 DSL 规则与 Skills，可喂给 Cursor/Claude Code——对 AirControl 的 AI 编码工作流直接可用。

## 5. 与 AirControl 蓝图的差异（保留判断）

| 项 | DSH Mobile | AirControl | 判断 |
|---|---|---|---|
| 终端交互 | HTTP RPC + 事件流，无终端仿真 | SSH + tmux + xterm.js 伪终端 | AirControl 更重；其 RPC 状态机可借，传输层不同 |
| Server服务端侵入性 | 不侵入电脑（只连回环 3080） | Daemon 内嵌 SSHD + 管 tmux + 屏幕捕获 | AirControl Server服务端职责大得多，Phase 0 先验证的正是这段 |
| 差异化 | 绑定单一 Agent 家族 | 切换智能体机制兼容任意 AI CLI + 终端级透明渲染 | AirControl 定位更深一层，无双产品冲突 |
| API Key 位置 | 电脑端，手机零秘密 | PIN + 指纹（未定密钥位置） | 建议 ADR-5 补充吸收“手机零秘密”原则 |

## 6. 远程桌面参考项目精读（2026-09-18）`[补充]`

> 为什么读：ADR-4 要落地，而远程桌面的**实现**没有能直接用的开源代码（见下方许可证红线）。
> 源码放本地 `../references/rustdesk/`（gitignore，不入库），本文只沉淀结论。

### 6.1 许可证红线：**做得最好的，全都不能用**

| 项目 | 许可证 | 结论 |
|---|---|---|
| **RustDesk** | **AGPL-3.0** | ❌ **只能读架构，不可复制代码**（AGPL 对网络服务有传染性） |
| TigerVNC | GPL-2.0 | ❌ |
| Sunshine（Moonlight Server服务端） | GPL-3.0 | ❌ |
| Screego | GPL-3.0 | ❌ |
| x264 | GPL-2.0 | ❌ |
| FFmpeg | LGPL-2.1+（含 GPL 部件即转 GPL） | ⚠️ 要裁 |
| noVNC | MPL-2.0 | ⚠️ 文件级 copyleft |
| **Apache Guacamole** | **Apache-2.0** | ✅ |
| **neko** | **Apache-2.0** | ✅ |
| **scrcpy** | **Apache-2.0** | ✅ |
| **libwebp / libvpx / openh264** | **BSD** | ✅ |
| libjpeg-turbo | BSD-3 + IJG | ✅ |

**规律**：编解码器能白拿（全是 BSD）；远程桌面的实现必须自己写。
**好消息**：像素通道的 C0–C3 档（raw/jpeg/webp/copyrect）**一个原生编解码库都不需要**——JDK 的
`javax.imageio` 已含 JPEG/PNG，WebP 才需要引入。

> 这与 `terminal-pipe-design.md` 第 5 节做终端模拟器时是同一类功课：
> 先查许可证，再决定是引、是借思想、还是自己写。那次 Termux 两个模块恰好是 Apache-2.0 例外，这次没这么幸运。

### 6.2 RustDesk 的架构（可学的部分）

四层 + 一层 QoS，层次清晰，是学"怎么做远程桌面"的最佳标本：

| 层 | 位置 | 可学的设计 |
|---|---|---|
| 采集 | `libs/scrap/src/common/mod.rs` | `TraitCapturer::frame()` → `Frame::{PixelBuffer,Texture}`；平台各一份实现 |
| | `libs/scrap/src/common/quartz.rs`（macOS） | **push 回调 + 非阻塞 `try_lock` 拉取**——"没有新帧"返回 `WouldBlock` 而非报错 |
| | 同上 | `would_block_if_equal()`：**整帧比对去重**，不做脏矩形计算，压缩交给编码器 |
| 编码 | `libs/scrap/src/common/codec.rs` | `EncoderApi::encode_to_message()`；`CodecName`（VP8/VP9/AV1/H264/H265 × RAM/VRAM） |
| 输入 | `libs/enigo/src/lib.rs` | `MouseControllable` / `KeyboardControllable` 两个 trait |
| 管线 | `src/server/video_service.rs`（1527 行） | 采集→编码→分发、编码器热切换、订阅者管理 |
| **QoS** | `src/server/video_qos.rs`（1023 行） | ⭐ **最值钱的一块**：自适应码率/帧率。先降码率再降帧率（"bitrate-targeted encoders do not send fewer bytes at fewer frames"）；`TestDelay` 回包测延迟；probe 超 2 秒每轮砍半 fps；3 秒冷却 |
| 虚拟屏 | `libs/virtual_display/` | 无头机/云容器造一块虚拟显示器——可把「无桌面 → `CAP_SCREEN_UNSUPPORTED`」这条限制抬掉 |

#### 6.2.1 输入注入：直接读源码之后的对照（2026-09-22 本地浅克隆）

把 `rustdesk` 浅克隆进 `references/`（**只读**）之后，输入这条路读的是
`src/server/input_service.rs` 的 `MOUSE_TYPE_WHEEL | MOUSE_TYPE_TRACKPAD` 分支
与 `libs/enigo/src/macos/macos_impl.rs` 的 `mouse_scroll_impl`。三条对照：

| 他们的做法 | 我们的做法 | 为什么不同 |
|---|---|---|
| **不设事件位置**：`CGEventCreateScrollWheelEvent` 之后直接 `CGEventPost` → 滚在**当前光标处** | **显式 `CGEventSetLocation`** → 滚在**手指底下那个点** | 他们的Client客户端是"先把光标移过去、再操作"；我们是**点哪点哪**（绝对坐标）—— 不设位置就会滚错窗口。实测顺带印证了这条：当时最前的 App 是别的进程，滚动仍然落在手指底下那个窗口 ✓ |
| 按"格"循环发：`for _ in 0..length { 事件值 = ±1 }` | **一次把整段像素量发出去**（`kCGScrollEventUnitPixel` + delta） | 一次滑动几十上百像素时，循环发几十个事件既慢又没必要 |
| 两种事件类型：`WHEEL`（离散格）/ `TRACKPAD`（连续像素） | **只有一种**：归一化比例 → 本机像素 | 手机是连续触摸，没有"格"这个概念；真要"一格一格"再加 |

两处细节先记着（以后可能用得上）：macOS 上 **Shift+滚轮 = 横向滚动**（他们 `x = y; y = 0`）；
Windows 上 **delta 要乘 `WHEEL_DELTA`(120)**（SendInput 的单位）。
许可证红线不变：**RustDesk 是 AGPL-3.0 —— 只读架构、不抄代码**（[6.1](#61-许可证红线)）。

### 6.3 RFB（VNC）的协议模型：我们照抄思想

noVNC / TigerVNC 的 RFB 协议核心是「**Server服务端把变化的矩形编码成 JPEG/PNG 发过去**」（Tight 编码），
并且两边**互相声明支持的编码、取交集**。

**这与 ADR-8 的能力阶梯是同一个模式**：

```
ADR-8（智能体接入）  ACP → CLI 自带 → PTY
RFB / ADR-10（像素）Tight/JPEG → CopyRect → Raw
```

VNC 用了几十年，说明「脏矩形 + JPEG + 编码协商」不是玩具，是一条成熟主线。
**结论：像素通道的第一版走这条路，不碰视频编解码。**（细节见 [remote-desktop-design.md](remote-desktop-design.md)）
