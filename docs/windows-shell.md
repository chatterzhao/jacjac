# 在 Windows 上跑 `.sh`：**能跑，但要分清是哪一层在解释** ✓✓

> 上游：`docs/handover-windows.md`（两边协作）、`CONTRIBUTING.md §3.1`（分支与发布）
> 本文所有结论**都在那台真 Windows 上实测过** ✓（2026-09-27 ✓），不是"应该能跑" ✓。

## 0. 一句话

**`.sh` 能不能跑，取决于"谁去调它"** ✗✓ ——
**在 bash 里怎么都行** ✓；**从 `cmd` / ssh 默认 shell 调就会错** ✗。
**所以"不做错"的关键不是懂 bash，是知道命令先落到谁手里** ✓。

## 1. 先找到 bash（**不要假设它在哪** ✗）

```bash
# 从 Windows 侧找（ssh 默认 shell 是 cmd，所以 where 可用）
where bash
```

那台机器（`winos-c`）的实际结果 ✓：

```
D:\Scoop_Installed_App\Scoop_UserApps\shims\bash.exe      ← ★ 能用的就是这个（MINGW64）
C:\Users\…\AppData\Local\Microsoft\WindowsApps\bash.exe   ← WSL 入口，不是 git-bash
C:\Windows\System32\bash.exe                              ← 同上
```

⚠️ **`C:\Program Files\Git\bin\bash.exe` 在那台机器上【不存在】** ✗ ——
所以**任何写死这个路径的脚本/文档，在那台机器上都会失败** ✗。
**git 本身也在 Scoop 下** ✓（`which git` ⇒ `/mingw64/bin/git` ✓）。

## 2. 三种跑法，**都实测过** ✓

| 写法 | 在 bash 里 | 从 cmd / ssh 直调 | 备注 |
|---|---|---|---|
| `bash /路径/x.sh` | ✅ | ❌ | 路径可用 Unix 或 Windows 两种写法 ✓ |
| `./x.sh` | ✅ | ❌ | **`./` 是 cmd 不认的东西** ✗（报「`'.'` 不是内部或外部命令」）|
| `bash "D:\路径\x.sh"` | ✅ | ❌ | **MINGW 会自动转路径** ✓，实测能跑通 ✓ |

**实测** ✓：
```bash
bash /tmp/shtest/t.sh              ⇒ SCRIPT_RAN ok ✓
./t.sh                             ⇒ SCRIPT_RAN ok ✓
bash "D:\code\aircmd\scripts\check-docs-map.sh"  ⇒ ✅ 文档地图完整 ✓
```

**⇒ 结论 ✗**：**`.sh` 本身没问题** ✓，**问题永远是"cmd 先看到了它"** ✗。

## 3. 从 ssh / cmd 调脚本：**用 `bash -s` 从标准输入喂** ✓✓

**这是最不容易出错的一种** ✓ —— 它**完全绕开 cmd 的引号规则和路径规则** ✓：

```bash
BASH='D:\Scoop_Installed_App\Scoop_UserApps\shims\bash.exe'

printf 'cd /d/code/aircmd\nbash scripts/release.sh 0.1.82 --dry-run\n' \
  | ssh winos-c "$BASH -s"
```

**为什么不用 `ssh host "bash -lc '...'"`** ✗✓：**那串引号会先被 cmd 拆一遍** ✗ ——
实测报过 `unexpected EOF while looking for matching '"'` ✓、`'head' 不是内部或外部命令` ✓。

## 4. ⚠️ 四个真踩过的坑

### 4.1 **`JAVA_HOME` 要指 JDK 17** ✗✓（**这个最坑** ✓）

那台机器 `JAVA_HOME` 指向 Scoop 的 `openjdk/current`（**21**）✗，
而项目是 `jvmToolchain(17)`（`daemon/build.gradle.kts:34`）✓ ⇒
**`gradlew` 直接 BUILD FAILED** ✗，**而 `release.sh` 的表现是"十几分钟没动静"** ✗ ——
**看起来像卡住，其实是根本没走进去** ✓。

**它其实有 JDK 17** ✓ —— 在 **`D:\jdk17`**（17.0.2 ✓），只是不在 Gradle 自动探测的位置 ✗。

```bash
export JAVA_HOME=/d/jdk17
export PATH="/d/jdk17/bin:$PATH"
```

### 4.2 **路径：`/d/code/…` 和 `D:\code\…` 都对，但别混在一句话里** ✗

- 给 **bash** 用：`/d/code/aircmd` ✓（MINGW 的盘符写法 ✓），`D:\code\aircmd` ✓（会自动转 ✓）
- 给 **cmd** 用：只有 `D:\code\aircmd` ✓，`/d/...` ✗ **不被认识**

### 4.3 **行尾（CRLF）** ⚠️

**那台机器上实测是 LF** ✓（`file` 说 `ASCII text executable` ✓），所以**现在没事** ✓。
但**这是个随时会中的坑** ✗：**CRLF 会让 shebang 变成 `#!/usr/bin/env bash\r`** ✗
⇒ Linux/macOS 上报 `bad interpreter: No such file or directory` ✗。
**仓库里已用 `.gitattributes` / `core.autocrlf` 兜着** ✓ —— 改动前先看这两处 ✓。

### 4.4 **有些命令 Windows 上没有（或不是同一个东西）** ✗

| 命令 | 在 Windows 上 |
|---|---|
| `lsof` | **没有** ✗ |
| `ps -eo pid,etime,command` | **没有** ✗（用 `tasklist`）|
| `timeout 5 cmd` | **有，但是另一个东西** ✗（Windows 的 `timeout` 是"等几秒"，**不是"限时运行"** ✗）|
| `which` | 在 **bash 里**有 ✓（`/usr/bin/which`），在 cmd 里要用 `where` ✓ |

## 5. 一句话清单（**照做就不会错** ✓）

```
① 先 where bash 找到它 —— 别写死 C:\Program Files\Git\...
② 从 ssh/cmd 调：printf '...' | ssh host "$BASH -s"
③ 跑 Gradle 相关的：先 export JAVA_HOME=/d/jdk17
④ 别用 lsof / ps / timeout —— 换 tasklist 或干脆不查
⑤ 需要"后台跑很久"的：nohup ... > log 2>&1 & 然后【轮询日志文件】，
   别让 ssh 挂着等（会 Operation timed out 断掉，而构建其实还在跑）
```
