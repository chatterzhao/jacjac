# 交接说明：`line/windows` 那 119 个提交是怎么合进来的

> **写这份的原因** ✓：用户 2026-10-03 说「**创建个 goal 做好这个事情**」✓ ——
> 那件事做完了 ✓，但**里面有四五个"只有真跑才现形"的坑** ✗✓，
> 值得写下来 ✓，免得下一台机器、下一个人再踩一遍 ✓。

---

## 一、第一时间要做的三件事

```bash
# ① 先归一行尾 —— 不归，合并会在【每一行】上冲突
git diff --shortstat develop origin/line/windows
#   改前：32 files changed, 11564 insertions(+), 9300 deletions(-)   ← 掺了大量 CRLF 噪音
#   改后：40 files changed,  2654 insertions(+),  337 deletions(-)   ← 真活露出来了

# ② 别把 7.9MB 的二进制合进来
git ls-tree -r <那条线> --name-only | grep vendor/psmux
#   实测：psmux-v3.3.8-windows-x64.zip 被误提交过
#   ⚠️ 一旦被跟踪，.gitignore 就【永久失效】⇒ 它会跟着每一次 clone
#   ⇒ 修法：git rm --cached（只出索引，文件留在磁盘）
#   ⚠️ 而且要在【源头那条线】上修 ✗✓ —— 只在合并提交里删，下次合并又会带回来

# ③ 合完先看"有没有丢东西"
git diff --name-status develop HEAD | grep -E "^D"   # 应当为空
```

**为什么先做 ①** ✓：那次 diff 里 `Main.kt` **一个源文件就 +10 562 行** ✗ ——
一个源文件不可能那么大 ✓ ⇒ 那是**整份被翻成 CRLF** ✓。
不先归零，**你连"改了什么"都看不出来** ✗✓。

---

## 二、`devices.tsv` 这个名字**撞车了** ✗✓（最隐蔽的一个）

```kotlin
DeviceTokens.defaultFile()   = InstanceHome.file("devices.tsv")   // 设备【令牌表】
ConnectedDevices.LIVE_FILE   = "devices.tsv"                      // ← 重名了 ✗
```
**后果**：`ConnectedDevices.writeLive()` 每次都 **TRUNCATE** ✓ ⇒ **把令牌表擦成 0 字节** ✗✓
⇒ **配过的设备再也连不上** ✓（真机表现）：
```
认证失败（码不对）：deviceId=OayDD3QKJzv-lTqCpRqrYw 带令牌=true 来源=localhost
                                    ↑ 这句是 app 在说"我发了令牌" ✓ —— 是服务端把它擦没了 ✗
```
**修法**：`LIVE_FILE` 改叫 **`connected.tsv`** ✓。

**⚠️ 为什么测试测不到** ✗✓：
```
单测：      用临时目录 ⇒ 撞不到令牌表 ✓
端到端：    走 TestGate 自动批准 ⇒ 不走令牌那条路 ✓
⇒ 只有【真设备带着令牌回来连】才撞得到 ✓✓
```

**判据**（这条最值钱 ✓）：**重启服务端 ＋ 不碰 app ⇒ 它该自动连上** ✓✓
```
★ connected.tsv: OayDD3QKJzv-lTqCpRqrYw|TOKEN|1791061168|   ← 时间戳比上次新 ✓
★ 日志里【没有】"认证失败"、【没有】"想接过来"               ← 静默连上 ✓
```

---

## 三、真机端到端怎么验（Android 那条路 ✓）

**iOS 那台机器走不通** ✗：`Xcode.app/Contents/Developer/Applications/` **是空的** ✓
⇒ 没有 `Simulator.app` ⇒ `simctl launch` 被 `SBMainWorkspace` 拒 ✓。
**但 Client客户端是同一套 Kuikly 代码** ✓ ⇒ **换 Android 验，验的是同一段服务端代码** ✓✓。

```bash
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
"$ANDROID_HOME/emulator/emulator" -avd aircontrol -no-snapshot-save &   # AVD 就叫 aircontrol
adb -s emulator-5554 install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

### ★ 驱动那个界面（**这一条最省时间** ✓✓）

```
Kuikly 是【自绘】的 ⇒ 按钮【不在】uiautomator 里 ✗
但【原生输入框】在 ✓ —— uiautomator dump 能给出它们的【真坐标】✓
⇒ 按钮坐标只能看截图估 ✗（我估错过 84px ✗）
⇒ 而【主屏】dump 返回【空】✗ —— 只有表单页有字 ✓
```

**可靠的流程** ✓✓（我最后用的就是这个 ✓）：
```
① 种 prefs（直接写 SharedPreferences，不用扫码 ✗）
   /data/data/dev.aircontrol.app/shared_prefs/aircontrol_connections.xml
   （需要 adb root ✓；格式见下）
② 起 app ⇒ 点「填新码」(660,343) ✓
③ ★【等 dump 里出现表单字段「18380」】⇒ 确认表单开了 ✓ ⇒ 再点「连接并保存」(548,1645) ✓
④ 服务端会弹「同意连接」⇒ echo y > <home>/approve ✓
```

**⚠️ 别跳过第 ③ 步的确认** ✗✓ —— 我前两轮就是点完才看 ✓，
点空了还以为是坐标错 ✗，白白花掉两轮 ✓。

**prefs 格式** ✓（`&#9;` 是制表符 ✓）：
```xml
<map>
    <string name="device_id">OayDD3QKJzv-lTqCpRqrYw</string>
    <string name="history">10.0.2.2&#9;18380&#9;8821&#9;1791061109000&#9;</string>
</map>
```
⚠️ **有 `token:` 条目时会自动重连** ✓ ⇒ 想让它"重新配对"，就把 `token:` 那条删掉 ✓。

---

## 四、泄露守卫曾经是【一直撒谎】的 ✗✓

```
判据筛的 `-Dapple.awt.UI` —— 那是【代码里 System.setProperty 设的】✓，
【根本不在命令行上】✗ ⇒ 一道真进程都匹配不到 ✓
唯一命中的是【工具自己那次调用】✗ ⇒ 变量未绑定 ⇒ 报错 ⇒
却照样打印「✅ 没有跑飞的」✗✓ ⇒ 门禁全绿，而用户点名两次的泄露从没被拦过 ✓✓
```
**修法**（改了**五次**才成 ✓）：**别跟 shell 解析较劲** ✗✓ ——
把 `printf | grep | while read | case | echo` 那一串**交给 awk** ✓✓：
```bash
CAND="$(printf '%s\n' "$PS_ALL" | awk '
    $0 ~ /dev\.aircontrol\.daemon\.MainKt/ &&
    $0 !~ /kill-stray-daemons/ && $0 !~ /grep/ && $0 !~ /awk/ {
        cmd = $4; for (i = 5; i <= NF; i++) cmd = cmd " " $i
        printf "%s|%s|%s|%s|%s\n", $1, $2, $3, "Server服务端进程", cmd
    }')"
```
**⇒ 没有 `while`／`read`／`case` ⇒ 那四个坑一个都不存在** ✓✓

**判据**（已接进满闸 ✓）：`scripts/test-kill-stray-daemons.sh` ✓
```
✓ a)  没有泄漏说干净 ✓   a2) 而且它自己不许报错 ✓
✓ b)  种了泄漏报「发现 N 个」✓✓
✓ c)  ★ 种着泄漏时【守卫会红】✓✓（这条才是"拦截好"）
✓ d)  清了之后守卫会绿 ✓（不然它变成"永远红"⇒ 大家学会忽略它 ✗）
```

---

## 五、两条与平台无关的教训

**① `$VAR` 紧跟中文会出事** ✗✓（本仓记过，我又踩了一次）：
```bash
note "…（EXIT=$rc）…"     # ✗ bash 把变量名读成 `rc：` ⇒ unbound variable
note "…（EXIT=${rc}）…"   # ✓ 加花括号
```

**② `--home` 与 `InstanceHome` 的关系** ✓（我猜错过一次 ✗）：
```kotlin
// Main.kt:4142 —— --home 【是】会设 InstanceHome 的 ✓
args.getOption("--home")?.takeIf { it.isNotBlank() }?.let { InstanceHome.set(...) }
```
⇒ 所以"令牌写到默认目录去了"这个怀疑是**错的** ✗；
真相是**文件被我自己覆盖了** ✓ —— **更贴近事实的那个解释，往往更朴素** ✓。

---

## 六、还剩三件（都不是工夫问题 ✓）

| 剩的 | 卡在哪 | 需要谁 |
|---|---|---|
| **iOS 全流程** | `Xcode.app/Contents/Developer/Applications/` 是空的 ✗ ⇒ 没有 `Simulator.app` | **补一个完整的 Xcode** |
| **「每台设备下面的终端」** | 架构：一个 `DaemonServer` 只有**一个** `TmuxSession` ✓ ⇒ 现在是"一台服务器一个共享挂接" | **定怎么改**（每设备一会话？／记谁挂在哪个会话上？） |
| **物理真机** | 要签名 ＋ 描述文件 | 插线签名 |

---

## 七、关键词（下次 grep 用）

`line/windows` ／ CRLF ／ `.gitattributes` ／ `git rm --cached` ／ `devices.tsv` 撞车 ／
`connected.tsv` ／ `DeviceTokens` ／ `markAuthed` ／ `uiautomator dump` ／ 自绘界面驱动 ／
`SBMainWorkspace` ／ Simulator.app ／ `kill-stray-daemons` ／ 假绿 ／
`-Dapple.awt.UI` 不在命令行上 ／ awk 替掉 while-read-case ／ `$VAR` 紧跟中文
