# macOS 权限：行业怎么做（RustDesk 源码级对照）

> 2026-09-26 ✓。起因：用户问「**权限这么难做吗？看看 rustdesk 怎么做的**」✓、
> 「**权限应该是按应用级别的，不是进程级别的吧** —— 这个应用授权了就有权限了」✓。
> 结论：**用户说得对** ✓ —— 而且难的不是权限本身 ✓，是**我们一直在用"裸 java"跑** ✗（见 §4 ✓）。

## 1. 一句话：TCC 是**应用级**的 ✓（按 bundle id / 代码签名 ✓）

RustDesk 源码里那句注释就是判据 ✓（`src/platform/macos.rs` ✓）：
```
// remove just one app from all the permissions: tccutil reset All com.carriez.rustdesk
```
→ `tccutil` 是按 **bundle id** 整包重置 ✓ —— 所以**一个应用授权了，它的进程就都有权限** ✓✓
（用户的原话 ✓）。**前提是它得是个"应用"** ✓ —— 有 bundle id 的 `.app` ✓，
而不是一个**裸可执行文件** ✗（裸 `java` 没有稳定身份 ✗，系统只能按"**谁启动的**"归因 ✓ → 于是出现
"设置里 AirControl 那条关着、进程却能用" ✗ 这种看着自相矛盾的现象 ✓）。

## 2. RustDesk 查三条权限的方式 ✓（比我们多一条 ✓）

| 权限 | 它用的 API | 备注 |
|---|---|---|
| 辅助功能 | `AXIsProcessTrustedWithOptions({kAXTrustedCheckOptionPrompt: prompt})` ✓ | **带 prompt 就会弹系统框** ✓（不用自己开设置页 ✓） |
| 输入监控 | `InputMonitoringAuthStatus(prompt)` ✓ | **我们没这条** ✗（我们只注入、不监听输入 ✓，暂时不需要 ✓） |
| 录屏与系统录音 | `IsCanScreenRecording(prompt)` ✓（它自己的 C shim ✓，新 API ✓）；老系统走**兜底**：枚举屏幕上的窗口 ✓，**能看见别人的窗口就说明有权限** ✓ | 我们的做法更强 ✓：**真截一张、看是不是真画面** ✓（本项目已有 ✓） |

拿不到权限又该提示时 ✓：它**真的去起一次采集** ✓（`Capturer::new(d)` ✓）—— 让系统自己弹框 ✓，
而不是"打开设置页让你自己找" ✗。

## 3. 它怎么装后台服务 ✓（和我们的差别最大的一条 ✗）

```
/Library/LaunchDaemons/com.carriez.{name}_service.plist     ← root ✓（SYSTEM 服务 ✓）
/Library/LaunchAgents/com.carriez.{name}_server.plist       ← 每个登录用户一份 ✓
```
* 安装走 `osascript … with administrator privileges` ✓（系统自己弹密码框 ✓）
* 服务是**正经的 launchd 任务** ✓ —— 由**系统**拉起 ✓，不依赖任何终端 ✓✓
  （这一点正是我们踩坑的地方 ✗：我们的执行端是从 ssh / 终端 / `launchctl asuser` 拉起来的 ✓，
  进程身份飘忽 ✓）

## 4. 我们的差距（如实记 ✓）

| 项 | RustDesk ✓ | 我们 |
|---|---|---|
| 应用身份 | 真 `.app` + bundle id ✓，服务由 launchd 拉起 ✓ | **有** `.app` ✓（`build/release/AirControl.app` ✓，bundle id `dev.aircontrol.daemon` ✓）**但开发/测试一直用裸 java 跑** ✗ |
| 服务安装 | LaunchDaemon + LaunchAgent ✓ | 从终端/计划任务起 ✗ |
| 权限条数 | 三条 ✓ | 两条 ✓（够用 ✓） |
| 查录屏 | API + 兜底枚举 ✓ | API + **真截一张** ✓（更强 ✓） |

⚠️ **2026-09-26 实测（重要 ✓）**：**从 `.app` 里起执行端，注入仍然失败** ✗✓ ——
（`build/release/AirControl.app/Contents/MacOS/AirControl --ws-port 18082` ✓，屏幕自检 ✓、
注入自检「投不进去 ✗」✓）。**所以注入失败不是权限问题、也不是启动身份问题** ✓✗ ——
**根因在我们自己的调用链上** ✓✓（和 Windows 那次同一个形状：调用成功、系统毫无动静 ✓）。
→ 下一步：给 macOS 也做一个 `--inject-probe` 自二分 ✓（逐段打印事件创建返回值 / 事件里的坐标 /
post 之后的光标 ✓）。**RustDesk 的提示** ✓：它**移动光标用 `CGWarpMouseCursorPosition`** ✓，
不是 `CGEventPost` ✓ —— 我们那条"挪 5 像素"的自检走的正是 `CGEventPost` ✓，值得单独验一次 ✓。

## 5. 更新与单实例：行业惯例（用户描述的那套 ✓，RustDesk 就是这么做的 ✓）

用户说的三条 ✓，在 RustDesk 的更新脚本里逐条对得上 ✓：

| 惯例 | RustDesk 的做法 ✓ |
|---|---|
| **自动找到之前的安装位置** | 固定 `/Applications/{AppName}.app` ✓，换包前先备份成 `.bak` ✓ |
| **更新前检查是否在运行、提示关闭** | 先抓在跑的 **daemon / agent / GUI** 进程 ✓，**验证它们真的停了** 再换包 ✓（"no process keeps the old bundle mapped across the swap" ✓）；换包前还**拒绝**：有人正在连（`has_no_active_conns_ipc` ✓）、登录用户集合变了（✗ 直接退出 ✓） |
| **失败要能退回去** | `trap rollback_transaction EXIT` ✓：停服务 → 恢复 `.bak` → 恢复 plist → 重新 `launchctl load` → **逐个验证** ✓；只有 daemon 和 agent **都确认在跑**才删备份 ✓ |
| **已经启动了就直接打开原来那个** | 更新完 `launchctl asuser "$gui_uid" open -a "{app_bundle}"` ✓ —— macOS 的 `open -a` 对**已在运行**的 app 就是"**激活它**" ✓ |
| **包路径不一样要拒绝** | 它判断"哪些进程属于我"时**同时看可执行路径** ✓（`grep -F "/Applications/{AppName}.app/"` ✓）+ 排除 `--server/--service/--update` ✓ → **路径不同即视为另一个身份** ✓ |

## 6. 结论（给用户的一页话）

1. **权限不难** ✓ —— 难的是"**以一个稳定的应用身份运行**" ✓✓。
   正式装 `.app`（或按 RustDesk 那样装 LaunchDaemon ✓），权限就是**应用级**的 ✓，
   授权一次到处生效 ✓ —— 正如用户所说 ✓。
2. **开发模式要有自知之明** ✓：裸 java 跑的时候，界面/日志必须**说清**
   "我现在不是从 .app 起的，权限会算在别的 App 头上" ✓ —— 而不是让用户去设置里对不上 ✗。
3. **注入失败这条与权限无关** ✓（已用 `.app` 实测排除 ✓）—— 是我们调用链的 bug ✓，
   下一步用自二分定位 ✓。

---

## 7. ⭐ 「什么时候要重新授权」（2026-09-29 补 ✓）

TCC 记的是「**bundle id ＋ 代码签名的 designated requirement（DR）**」✓ —— **不按 pid** ✓。
所以"要不要重授"完全取决于**签名身份稳不稳**：

| 你的动作 | ad-hoc（我们现在的默认 ✗） | 自签名证书 ✓ | Developer ID ✓ |
|---|---|---|---|
| 重启进程 / 重启电脑（同一份二进制） | ✅ 不用 | ✅ 不用 | ✅ 不用 |
| **重新构建 / 升级** | ❌ **要重授**（cdhash 变了 ⇒ 系统认成新程序） | ✅ 不用 | ✅ 不用 |
| 换证书 / 换 Team 重签 | ❌ 要 | ❌ 要（证书变了） | ❌ 要 |
| 卸载重装**同一份** | ⚠️ 看是否同一份构建 | ✅ 不用 | ✅ 不用 |
| 手动把设置里那条删掉/关掉再开 | 要（重加一次） | 同左 | 同左 |

⚠️ **还有一种"看着有、其实不生效"** ✗✓：`CGPreflightScreenCaptureAccess()` 回 **true** ✓，
而真去采一帧**永远不来**（`rc=5` ✓）—— 实测就是"系统设置里开关亮着、画面却是黑的" ✓。
根因就是上面那条：**授权记在旧身份上，当前这个进程匹配不上** ✓（换过构建/启动方式之后常见 ✓）。
**处置**：退出执行端再启动一次 ✓；还不行就把「屏幕录制/录屏与系统录音」里那条**删掉再加一次** ✓，
给完权限**必须重启执行端** ✓（macOS 规矩：已经在跑的进程拿不到新给的权限 ✓）。

### 自签名为什么就够 ✓（不用买 99 美元也能"升级不重授"）

DR 的形状随签名方式变 ✓：

```
ad-hoc       → identifier + **cdhash**              ✗ 每次重建都变 ⇒ 重授
自签名证书   → identifier + **certificate leaf H** ✓ 只要证书不变 ⇒ 不用重授
Developer ID → 同上 ✓ ＋ 还能过 Gatekeeper/公证 ✓（要钱 ✓）
```

建一张（一次性，放登录钥匙串 ✓，导出备份给发布机 ✓）：

```bash
# 钥匙串访问 → 证书助理 → 创建证书…（类型：代码签名；名字：AirControl Local）
# 之后打包时优先用它：
AIRCONTROL_CODESIGN_IDENTITY="AirControl Local" scripts/release.sh <版本> …
```

`scripts/pack-daemon-jpackage.sh` 已经接好 ✓：**能拿到这张证书就用它 ✓，没有才退回 ad-hoc** ✓
（默认行为不变 ✓，只是给"想让用户一次授权、以后升级不再打扰"的人一条路 ✓）。

⚠️ 仍然要说清的边界 ✗：自签名**不会**让 Gatekeeper 的"未验证开发者"提示消失 ✓
（那只有 Developer ID ＋ 公证才行 ✓）；而且证书若换掉，还是要重授一次 ✓。
