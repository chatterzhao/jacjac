# AGENTS.md —— 给 AI / 新同事的第一页

**先读这三条，再动手。**

## 1. 分支（**硬规矩，细节在 [CONTRIBUTING.md §3.1](CONTRIBUTING.md)**）

```
main                  只放已发布的里程碑；只有 release/* 和 hotfix/* 合进来
develop               日常集成分支；各条线（feat/* fix/* line/* hotfix/*）往这里合
line/macos-linux      这台 Mac 的【打包/验证线】—— 长期存在，**只收合入** ✗
line/windows          那台 Windows 的【打包/验证线】—— 同上，**只收合入** ✗
feat/* fix/* diag/*   短期分支，**从 develop 拉**，用完即删
```

⚠️ **`line/*` 不接受直接提交** ✗✓（2026-10-03 用户定的，钩子 `pre-commit` 会拦 ✓；
**合并提交照样放行** ✓）。一条活的标准走法 ✓：

```
feat/xx 或 fix/xx（从 develop 拉）→（合进）→ line/xx（在那台机器上打包/跑）
                                  →（通过后）→ develop → 别的线再从 develop 拉
```

**日常五步**：① **从 `develop` 拉一条 `feat/*` / `fix/*` 干活**（别在 `line/*` 上直接开发 ✗）
→ ② 小步提交（正文说「为什么」）→
③ **push 前先 `git merge develop` 把冲突在自己这边解完** →
④ 做完**合进自己那条 `line/*`**，在那台机器上验；`git merge --ff-only` **合进 `develop`**
（**不是 main** —— main 只在发版时动；**谁合见 [CONTRIBUTING.md §3.1](CONTRIBUTING.md) ④**）→
⑤ **先推 GitHub，后推 Gitee** —— ⚠️ **走 `bash scripts/push.sh`** ✓
（它**先跑满闸、过了才推** ✓；⚠️ **直接 `git push` 只过"快档"** ✗ ——
`pre-push` 在这台机器上**跑不动满闸**：闸全绿而 push 退 141 ✗，见 `scripts/prepush-fast.sh` 开头那五个实验 ✓）。

**发版（里程碑）**：`develop` 攒够 → 切 `release/<x.y>` → 冻结期只修 → rc 装机验 →
合回 `main` 和 `develop` → 在 `main` 打 tag。细节在 [CONTRIBUTING.md §3.1](CONTRIBUTING.md)。

- ⚠️ **「main ⊆ develop ⊆ 平台线」是守卫**：`scripts/check-branch-flow.sh`
  （已接进 `check-all.sh`）。**它红了就去 `git merge <它说落后的那个上游>`**，别绕
  （平台线落后 ⇒ `git merge develop`；`develop` 落后 ⇒ `git merge main`）。
- ⚠️ **push 被 `.git/hooks/pre-push` 挡下时，不要用 `--no-verify`** ——
  它跑的就是 `scripts/check-all.sh`，**红了就是真有东西没弄好**。

## 1.5 代码规范（**开工前先读这两页**）

- [docs/coding-standards.md](docs/coding-standards.md) —— **数字 + 检查命令**
  最长方法 ≤ **60**、成员 ≤ 30、嵌套 ≤ 4、参数 ≤ 5、文件 ≤ **1500**、一个文件的顶层函数 ≤ 11、行宽 ≤ 120。
  ⚠️ 这些不是拍的 —— 是 detekt / PMD / Checkstyle 的**官方默认值**（出处在该文 §1）。
- [docs/code-taste.md](docs/code-taste.md) —— **为什么是这些数**，以及本仓为此吃过的每一次亏。

⇒ **文件 500 行不是行业默认值**（业界是 1500~2000；detekt 干脆没有这条规则）。
⇒ 判「文件胖不胖」**先看最长方法**，再看成员数，最后才看行数 —— 顺序反了会去做没收益的搬运。

## 2. 验证（**结论必须来自实测**）

```bash
bash scripts/check-all.sh          # 独占跑（别和 gradle 并行）；❌ 必须 0
```

- **文档里的验证状态分三档：已实测 / 待复核 / 当前不可用** —— 不许含糊，**没验到就写没验到**。
- 行为改动**必须有测试**；环境相关的用例（要真屏幕/模拟器）**用 skip 而不是 fail**，
  但**别用 skip 掩盖「根本没跑」**。
- **守卫说绿 ≠ 问题没了**：单元测试钉的是你改的那个函数，
  **元凶可能在它的调用方** ⇒ 每修一处都回到端到端那条判据再看一眼。

## 3. 打包发布

**只从 `main` 打** —— 四个平台的包**必须来自同一份 main**。
**各平台各打各的**（`release.sh` 按 `OS` 分流，Windows 上只打 windows-x64）。

**发完自动清理旧版本**：只保留**最近 3 个** Release（**GitHub ＋ Gitee**）——
**免费版空间有限**，这是**用户定的硬规矩**（2026-09-28）。它由
`scripts/prune-releases.sh` 做（`publish-public.sh` 成功后**自动跑** ✓，也可以手工：
`scripts/prune-releases.sh 3 --dry-run`）。⚠️ **只删 Release ÷ 不删 tag**（tag 不占空间，源码历史留着）。
（那天清理时 GitHub 上已经堆了 **82 个** —— 靠人记着删一定会忘，所以它必须自动。）

发版前**必须**改版本号 + 写 CHANGELOG。**别手改** ✗ —— 用现成的脚本 ✓：

```bash
bash scripts/bump-version.sh <版本号>   # 一次改全（改完跑 check-version-parity.sh 复核 ✓）
```

⚠️ **本文件原来在这里列了三处路径，其中 `client/src/main/.../AirMessage.kt` 已经不存在了** ✗✓
（2026-09-30 核对 ✓）。**版本号现在只有两处** ✓：

```
app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt:  CLIENT_VERSION
daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt:         DAEMON_VERSION
dist/public-repo/CHANGELOG.md              ← App「检查更新」唯一能看到的内容
```

⇒ **判据交给守卫** ✓（`scripts/check-version-parity.sh` ✓，已接进 `check-all.sh` ✓）——
**别再往文档里抄路径** ✗：抄一次就会过期一次 ✓（这份就是活证据 ✓）。

## 4. 几件容易踩的（**都真踩过**）

- **别拿 `main` 当「新加文件的对照」**：对方新加的测试类在 `main` 上**压根不存在**，
  「main 上没失败」只是因为它没跑。对照要用**对方那条分支**。
- **`Files.writeString` 不给可执行位**：拿它造「假可执行文件」的测试
  **只在 Unix 上红**（`Files.isExecutable` 恒假），**Windows 上看不出来**（已踩三次）。
- **工具装在用户目录时（`~/.opencode/bin` / `~/.local/bin`）**，
  被 launchd/nohup 拉起的Server服务端**读不到 `~/.zshrc` 里的 PATH** ⇒
  「装了却说没有」。（tmux 与 opencode 都撞过这一类。）
- **别用正则跨行匹配 Kotlin**：它的 `=` 和值**可能分两行**。
- **插代码前先 `repr()` 看原文**：按「层次推断」缩进，**十次错八次**。
- ⚠️ **改 UI 的判据是【截图】✗，不是"编译过"** ✓✓（2026-10-03 连着栽两次 ✓）：
  编译只证明**它能跑** ✓，证明不了**它长什么样** ✓。那两次我都是"编译过 ⇒ 以为修好了"✓，
  而真机上**弹出来一片空白**（没有文字、没有按钮 ✓）—— **是用户两次让我截图才逼出根因** ✓✓：
  `clicked.await()` 跑在 **EDT（界面线程）**上 ⇒ **界面停止呼吸 ⇒ 画不出来** ✓。
  ⇒ 改任何"用户看得见的东西"：**起服务 → 造/触发那个场景 → 截图 → 看清了再下结论** ✓。
- ⚠️ **撤自己的改动，用 `git revert` ✗，别手写裁剪** ✓✓（2026-10-03 踩到 ✓）：
  我手动把一段代码"切"回旧版 ✓，结果把文件切出语法错 ✓（是 `:daemon:compileKotlin` 拦下的 ✓）。
  `git revert <sha>` **让 Git 自己算差分** ✓ —— 而且冲突它会明说 ✓，不会悄悄伤到别处 ✓。
- ⚠️ **改上千行的大文件（如 `AdminWindow.kt` ≈1700 行）要用【最小手术】** ✗✓（2026-10-03 连着栽两次 ✓）：
  两次"整块重写"都把**后面的声明吞进了局部作用域** ✓（一次 `run {` 没闭合 ⇒ 一串
  `Unresolved reference`；一次裁剪越界 ⇒ 语法错 ✓）。
  ⇒ 拆成**能一条条对上的小动作** ✓（删这一行／换这一段／插这一块 ✓），
  **每步之后都能编译** ✓；**绝不整块重写** ✗。
- **别把子命令的错误重定向到 `/dev/null`**：你会看不到它为什么失败。
- ⚠️ **改 `app/` 那套构建，必须带 `ANDROID_HOME`** ✗✓（2026-10-03 实测踩到 ✓，连栽两轮 ✓）：
  少了它，gradle 报的是 **`SDK location not found … ANDROID_HOME`** ✓ ——
  **看着像代码错，其实是环境** ✗✓（我为此白追了一个"幻影 bug"两轮 ✓）。
  `scripts/check-all.sh` **自己会 export** ✓（它横幅里就写着 `ANDROID_HOME=…` ✓）
  ⇒ **手工编译时照抄它那条** ✓。
- ⚠️ **"邻近模块的绿"≠"你要改的模块编译过"** ✗✓（2026-10-03 踩到 ✓）：
  `app/shared` 属 **`:shared`** ✓，而**根工程只有 `:daemon` / `:client` / `:term`** ✗
  ⇒ `./gradlew :client:test` 过了**一点也不代表** `:shared` 编得过 ✓；
  在**根目录**点 `:shared:…` 更会得到 `Cannot locate tasks … not found in root project` ✗。
  ⇒ **`app/` 那套要进目录跑** ✓ —— 仓里早就写着：`scripts/adb-install.sh:28`
  「`(cd app && ./gradlew …)`」✓。
  ⚠️ **教训**：判据要落在**你真正改的那个模块**上 ✓ —— 这条让我连着三轮误判 ✗✓。
- ⚠️ **用 Python 改仓库里的文件时，必须保住行尾** ✗✓（2026-10-03 实测踩到 ✓）：
  这些文件是 **CRLF** ✓，而 `Path.read_text()` **会把行尾规范化成 LF** ✗、
  `Path.write_text()` 再原样写回 **LF** ✗ ⇒ **整份文件被翻** ✓ ——
  **2 行的改动变成 4000 行** ✓（实测两笔：`publish-public.sh` **2021/2007 行** ✗、
  `pack-daemon.sh` **733/723 行** ✗）。
  正解 ✓：`open(p, "r", encoding="utf-8", newline="")` ＋ 同参数写回 ✓
  —— **读进来什么样，写回去什么样** ✓。改完**先看 `git diff --stat`** ✓：
  行数对不上就是翻车了 ✓，**别等到 review 时才发现整份文件都是红的** ✗。
- **`sips -c <高> <宽> --cropOffset <y> <x>` 要求 `y + 高 < 图片高`** ✗✓（2026-09-28 实测 ✓）：
  **相等时它会静默失败** —— 输出**原图** ✓、**退出码还是 0** ✗ ⇒ 你会以为裁好了 ✓。
  （我（AI）在模拟器自查里**至少栽了 4 次** ✗；解药就是上面那条 —— **别吞它的输出** ✓。）

## 4.5 术语（**用户 2026-09-30 纠正过，别再漂回去** ✗✓）

**只有两个名字** ✓：

```
Server服务端    那台电脑上跑的那个（daemon / 桌面窗口 / 服务）✓
Client客户端    手机上那个 App ✓
```

**没有这些说法了** ✗：**执行端** ✗、**手机端** ✗、**移动端** ✗、**控制端** ✗、**被控端** ✗、
以及**裸的「服务端」「客户端」** ✗（要么带前缀，要么别用 ✓）。

⚠️ **它不是"新词换旧词"那么简单** ✗✓ —— **叫法会自己漂回来** ✓：
2026-09-30 清过一次（**执行端 291 处、手机端 19、移动端 2、控制端 17、被控端 1** ✓），
而**我自己在同一天的汇报里又写回「执行端」** ✗✓ ⇒ 所以这条写在这儿 ✓。

⚠️ **替换时的两个坑** ✓（下次要扫就照着来 ✓）：
1. **`Server服务端` 里本身就含「服务端」** ✗ ⇒ **不能全局替换**（会得到 `ServerServer服务端` ✓）——
   要用带负向后顾的规则：`(?<!Server)服务端` / `(?<!Client)客户端` ✓；
2. **顺序要紧**：**先长后短、先专有后通用** ✓（先换「执行端」这类专有词，再换裸的 ✓）。

## 5. 文档地图

新增 `docs/*.md` **必须登记进 [docs/README.md](docs/README.md)**（`check-docs-map.sh` 会查）。
