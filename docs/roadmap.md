# AirControl 路线图

> 上游文档：[README.md](README.md)、[architecture.md](architecture.md)、[protocol.md](protocol.md)
> 状态标记：`[原稿]` / `[补充]` 同 overview.md
>
> ⚠️ **本文阶段划分正在评审修订中**，结论与修订后的阶段见
> [roadmap-review.md](roadmap-review.md)（2026-09-09）。下方表格保留原稿以便对照。

## 1. 里程碑与红线 `[原稿]`

放弃幻想，按阶段严格执行，**AI 编码严禁跨阶段过度设计**。

| Phase | 周期 | 目标 | 关键交付 | 明确不做 |
|---|---|---|---|---|
| 0 PoC | 48 小时 | 跑通“手机发消息 → 执行端执行 → 手机渲染”大动脉 | 硬编码 Tailscale IP 打通；Kuikly WebView + xterm.js 终端验证；Kotlin Robot 截图 → Base64 → 手机 Image 显示；另拿一台 Linux/Docker 验证纯终端连通 | 复杂 UI、工程化封装、Gradle 多模块、自动发现 |
| 1 核心大动脉 | 2-3 周 | 自然语言 → Claude Code 执行 → 伪终端彩色渲染闭环 | Mina SSHD 接入；流量统计拦截器；PIN + 指纹缩略图配对；@ 文件模糊搜索（find/fd） | — |
| 2 设备管控 | 2-3 周 | 容错与重连 | Action Sheet 折叠面板；AI 报错指示 + 一键切 CLI；重连状态机落地（[protocol.md](protocol.md) 第 4 节） | — |
| 3 终极体验 | 3-4 周 | 流媒体与文件 | GPU 加速 WebP 单帧流；UAC/屏幕录制权限引导；远程文件管理与在线编辑器 | — |
| 4 分发生态 | 按需 | 分发与同步 | 一键安装脚本 + 扫码直连；鸿蒙适配；jpackage 打包；Syncthing 同步引导 | — |

**PoC 验收口径** `[补充]`：一张截图 + 一条命令回显，在双端真实链路上稳定复现，即胜利。

## 2. Phase 0 首日“三件套” `[原稿]`

在让 AI 写第一行业务代码前，必须确立以下基础定义（全文见 [protocol.md](protocol.md) 与 [architecture.md](architecture.md)）：

1. 通信协议 IDL（`AirControlMessage`，Kotlin data class）；
2. 错误码字典（分段扩容版）；
3. 执行端 Daemon 启动配置模板：

```bash
java -jar aircontrol-daemon.jar \
  --ws-port 8080 \
  --ssh-port 2222 \
  --workspace "~/Projects" \
  --pin "1234"
```

## 3. Phase 2 验收细化 `[补充]`

Phase 2 原稿只有一句“断线重连机制”。参考实现对标后细化为可验收清单：

- [ ] 世代号请求取消：断线后旧请求以 E006 结束，不污染新连接状态；
- [ ] 就绪顺序：双通道 → 握手 → 基线快照 → READY 放行，期间请求/帧缓冲；
- [ ] 恢复观察：大脑仍在跑时，重连后挂接现有会话流，不重发 Prompt；
- [ ] 快照覆盖：队列/任务类状态重连后以最新快照整体覆盖；
- [ ] 前台保活：Android 前台服务保住 SSH/隧道，系统回收后自动重连并恢复历史；
- [ ] 多设备/多会话模型定稿（G4 收口）。

## 4. Non-Goals `[原稿]`

1. 不自建 Agent / 不造水源——只做管道。
2. 多端工作区同步不阻塞 MVP：远期优先“引导模式”，内嵌 Syncthing 核心库属更远期。
3. PoC 阶段不做任何工程化：不写 Gradle 多模块、不搞异构 UI、硬编码 IP。
4. 不做后台限流：流量只透明展示，控制权在用户。
5. 不为移动端私增上游协议之外的 RPC；各 CLI 适配锁定已验证版本 tag。
