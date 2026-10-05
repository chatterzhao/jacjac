# 编码规范 —— 可执行的那一份

> **这份只写「是什么数」和「怎么查」。**
> 「为什么是这个数」在 [`code-taste.md`](code-taste.md) —— 这里不重复，免得两处漂移。
>
> 一条原则：**规范 = 一条能被命令回答的问题。** 写不进命令的，不是规范，是愿望。

---

## 1. 先看行业真实数字（三个主流 linter 的官方默认值，附出处）

先说结论：**「文件 500 行」不是行业默认值 —— 业界对文件的默认线比这宽松得多，
而对【方法】的默认线比多数人以为的严得多。**

### detekt（Kotlin 界最主流的静态检查）· [官方默认配置原文][detekt]

| 规则 | 默认阈值 |
|---|---|
| `LongMethod.allowedLines` | **60** |
| `LargeClass.allowedLines` | **600** |
| `TooManyFunctions.allowedFunctionsPerFile` | **11** |
| `TooManyFunctions.allowedFunctionsPerClass` | **11** |
| `NestedBlockDepth.allowedDepth` | **4** |
| `LongParameterList` 函数 / 构造 | **5 / 6** |
| `CyclomaticComplexMethod.allowedComplexity` | **14** |
| `CognitiveComplexMethod.allowedComplexity` | **15**（默认关）|
| `ComplexCondition.allowedConditions` | **3** |
| `ComplexInterface.allowedDefinitions` | **10**（默认关）|
| `MaxLineLength.maxLineLength` | **120** |
| `ReturnCount.max` / `ThrowsCount.max` | **2 / 2** |
| ★ **文件行数** | ★ **没有这条规则** ✗ |

**最后一行最重要**：主流 Kotlin linter **根本不检查文件有多少行**。
它查的是：**方法多长（60）**、**类多长（600）**、**一个文件里几个函数（11）**。

### PMD（Java 主流）· [Code Size Rules 原文][pmd]

| 规则 | 默认阈值 |
|---|---|
| `ExcessiveMethodLength` | **100** |
| `NcssMethodCount`（不计注释） | **100** |
| `ExcessiveClassLength` | **1000** |
| `NcssTypeCount`（不计注释） | **1500** |
| `CyclomaticComplexity` | **10** |
| `NPathComplexity` | **200** |
| `ExcessiveParameterList` | **10** |
| `TooManyMethods` | **10** |
| `TooManyFields` | **15** |
| `ExcessivePublicCount` | **45** |

### Checkstyle（Java 主流）· [Size Violations 原文][checkstyle]

| 属性 | 默认阈值 |
|---|---|
| `maxmethodlen` | **150** |
| `maxconstructorlen` | **150** |
| `maxfilelen` | **2000** |
| `maxparameters` | **7** |
| `maxlinelen` | **80** |

### 这三张表说明什么

```
方法：  60（detekt） ／ 100（PMD） ／ 150（Checkstyle）
类：   600（detekt） ／ 1000（PMD）
文件： 无规则（detekt）／ 1500 NCSS（PMD）／ 2000（Checkstyle）
```

⇒ **① 文件这一层的默认线是 1500~2000，或者干脆不查。**
⇒ **② 真正被三家同时盯着的是【方法】，而它们的线是 60 / 100 / 150。**
⇒ **③ 本仓写的「超过 500 行就是不好的设计」是一个很好用的【启发式】，但它不是行业默认值**
   —— 拿它当硬线会让团队去做没收益的搬运（本仓实测：`ConsolePage.kt` 1990 行里
   只有 493 行是代码，其余是注释；按行数切它等于挪一堆 2 行的 `observable`）。

---

## 2. 本项目的取值

选值原则：**取主流 linter 里【最严的那个】或本仓实测证明有必要的**，并且**每一条都要能查**。

| # | 规范 | 取值 | 依据 | 怎么查 |
|---|---|---|---|---|
| 1 | 最长方法 | **≤ 60** | 取 detekt 默认 | `python3 scripts/survey-kotlin.py <文件> --min-lines 60` |
| 2 | 一个类型的成员数 | **≤ 30** | 比 detekt 的 `TooManyFunctions`（11）宽松，因为 Kotlin 的 `object` 会合法地聚一批小函数 | 同上 |
| 3 | 嵌套深度 | **≤ 4** | 取 detekt 默认 | 同上（看声明区间） |
| 4 | 参数个数 | **≤ 5** | 取 detekt 默认 | 同上 |
| 5 | 一个文件的行数 | **≤ 1500** | 取 PMD 的 `NcssTypeCount` 一档；**不是 500** | `bash scripts/report-file-sizes.sh 1500` |
| 6 | 一个文件里的顶层函数 | **≤ 11** | 取 detekt 默认 | `python3 scripts/survey-kotlin.py <文件>`（数声明个数） |
| 7 | 圈复杂度 | **≤ 14** | 取 detekt 默认（本仓还没接工具，先当人工判据） | 暂无 |
| 8 | 行宽 | **≤ 120** | 取 detekt 默认 | `awk 'length>120' <文件>` |

**为什么文件那条从 500 改成 1500**：
`plan-refactor` 那一程实测过 —— 500 这条线会让「**有 1500 行注释的文件**」和
「**有一个 1500 行方法的文件**」得到同样的判决，而这两件事的修理方式完全相反。
**判「文件胖不胖」要先看第 1 条（最长方法）和第 2 条（成员数）**；
两条都好、只有行数大 ⇒ 去看注释占比，注释多就**别动**。

---

## 3. 高内聚 / 低耦合：也要是能量的

「高内聚低耦合」是口号，下面是它的可观测量。**逐条都能从代码里数出来。**

### 3.1 内聚（cohesion）—— 「这些东西是不是一件事」

| 量 | 怎么看 | 坏的形状 |
|---|---|---|
| **LCOM**（方法间共享字段的缺失度） | 一个类里，两组方法各自只碰自己那半字段 | 类其实是两个类粘在一起 |
| **一个文件的主题** | 用**一个名词**说出这个文件装什么 | 说不出来 ⇒ 它是杂物抽屉 |
| **改动的理由数** | 问「有几种互相独立的改动会碰这个文件」 | > 1 ⇒ 该按改动理由拆 |

★ 本仓最实用的一条判据（§1 第 6 轮总结的）：**"你搬走的那一块，能不能用一个名词说出来？"**
能（"触摸状态机"、"路由表"）⇒ 那次搬家有意义；不能（"从第 442 行到第 460 行"）⇒ 那只是挪文本。

### 3.2 耦合（coupling）—— 「它要认识多少别人」

| 量 | 定义 | 参考线 |
|---|---|---|
| **Ce**（efferent，出边） | 它引用了多少个别的类型 | 越少越好 |
| **Ca**（afferent，入边） | 多少个别的类型引用它 | 越多说明它越"基础" |
| **不稳定性 I** | `I = Ce / (Ca + Ce)`，0 = 最稳定，1 = 最不稳定 | **稳定的东西不该依赖不稳定的东西** |
| **CBO**（Coupling Between Objects） | PMD 有这条规则，默认阈值 **20** | > 20 就该看 |
| **Demeter**（别跟陌生人说话） | `a.b().c().d()` 这种链 | 链长 ⇒ 你对中间那层的内部结构上了瘾 |
| **Connascence**（共变） | 两处必须"一起改"才不出错 —— 按强度排序：名字 < 类型 < 语义 < 位置 < 算法 | 越靠后越坏；**位置共变**（靠参数顺序）尤其坏 |

### 3.3 依赖方向的两条硬规矩

1. **不许有环** —— A 依赖 B、B 又依赖 A ⇒ 它们其实是一个东西，或者边界画错了。
2. **依赖要指向"更稳定"的那边** —— 业务规则不该依赖 UI/框架；反过来的话，
   换框架就得改业务。这也是本仓 `commonMain` 该装什么的判据（见第 4 节）。

### 3.4 三条容易被当成口号的，落地成什么

| 口号 | 落地成的一条可查规则 |
|---|---|
| **单一职责（SRP）** | 「几种互相独立的改动会碰它？」答 > 1 ⇒ 拆 |
| **接口隔离（ISP）** | 一个接口的**实现者**里，有没有人实现了却从不使用其中某个方法 ⇒ 那个方法不该在这个接口 |
| **依赖倒置（DIP）** | 业务层里**有没有** `import` 框架/平台类型 ⇒ 有就是违反了 |

---

## 4. Kuikly / KMP 专属规范

这一节的判据来自 Kuikly **官方**口径（`~/.dsh/skills/kuikly-*` 那 13 篇 ＋ 官方 docs）。

### 4.1 一句话判据

> **不含平台类型（UIKit / Android View / NSUserDefaults…）的代码，就不该待在平台侧** ⇒ 放 `commonMain`。
> 平台侧最终只留：**把像素画出来** ＋ **把手指/键盘事件收上来**。

### 4.2 选机制（官方四种）

| 要干的事 | 官方机制 |
|---|---|
| 调用**平台 API**（通知、相机、相册、钥匙串…） | **Module**：Kuikly 侧继承 `Module` 定义 API，Native 侧实现，**靠 `moduleName` 关联** |
| 复用**原生 UI 组件** | **扩展 View**：`viewName` ＋ `Attr`/`Event`；属性走 `setProp`、方法走 `call` |
| 键值存储 | 内置 `SharedPreferencesModule` |
| 网络 / JSON | Ktor ＋ kotlinx.serialization |
| **纯编解码** | ★ **`commonMain`** —— **绝不两端各写一份** |

### 4.3 官方硬约束

1. **单线程**：逻辑完全在 Kuikly 线程
2. **不直接依赖平台能力** ⇒ 需要时走 Module
3. **不能依赖协程或带 `{platform}Main` 的 KMP 组件**（标准模式）
4. ★ **所有 Kuikly UI 操作（View/Attr/Event/observable/Module 方法/`setTimeout`）只能在 Kuikly 线程调用**

### 4.4 ★ 本仓已经踩过的那个坑（写进规范，别再犯）

**`object XxxBridge { var launcher: (() -> Unit)? }` ＋ 宿主手动注册 ✗**
—— 它**没有 `moduleName` 那种契约** ⇒ **宿主漏注册就静默失效**。
实测：**iOS 侧从未注册** `ScanBridge` / `NotifyBridge` / `ImageBridge`
⇒ iOS 上扫码、选图、通知权限**全是空操作**，而且**没有任何报错**。

⇒ **规范：跨端能力一律走 Module（`moduleName` 全端一致），不许用"宿主手动注册的回调 object"。**
理由：注册是契约的一部分，漏了应该在编译期就发现，而不是运行期静默。

---

## 4.5 ★★ 动手之前：先跑区间校验器（**强制步骤**，2026-10-05 立）

> 这一条是**用一次 419 个编译错误换来的**，而且换得很难看：
> 那个工具我【自己四天前就做好了】，动手时却**绕过了它**。

### 规矩

**任何"切一段代码搬走"的动作，在写第一行脚本之前，先跑：**

```bash
python3 scripts/check-move-ranges.py <源文件> --group "<目标文件>=<名字1>,<名字2>"
```

它验四条纯结构的断言：

```
① 区间里【恰好一个】同级的声明开头（不是 0 个、也不是 2 个）
② 区间末行必须让【括号深度回到该声明之前的值】
③ 区间起点要么是声明行，要么是紧贴它的注释
④ 组内首尾相接（两个声明之间不许夹别的东西）
```

**四条全过才准动手。** 不过就说明"你以为的那个区间"不是你以为的东西。

### 为什么它是强制而不是建议

实测的坏法只有两种，而它两种都拦得住：

| 坏法 | 症状 | 它怎么拦 |
|---|---|---|
| 把一个"区间"当成"两次声明之间的所有东西" | 不相干的东西被卷进去（`Tuning.kt` 里跑进一个 `defaultHome()`） | ④ |
| 区间的**结束条件**匹配到了别处 | ★ 实测：想切 17 行，实际切了 **288 行** ⇒ **419 个编译错误** | ①② |

### 而更该记的是那条元教训

> **造了闸而不用，等于没造。**

这一程我在"区间边界算错"上栽过**七次**，然后把教训做成了这个工具 ——
结果**下一次动手时我又绕过了它**，直接写了个新脚本、用了个自己拼的结束条件。

⇒ 所以这条规矩不写成"记得用工具"，而写成**一条要跑的命** ——
因为"记得"这个机制，已经被证明在我身上不管用。

### 配套：这两条一起用

```
① 先验区间   python3 scripts/check-move-ranges.py …
② 再验结果   编译 → 跑该模块的测试（比"失败集合"变没变）→ 该模块的专项判据
```

## 4.6 ★ 判据自己挂了怎么办（2026-10-05 立，实测撞上一次）

判据不是永远可靠的。实测撞到过三种：

| 情形 | 症状 | 怎么办 |
|---|---|---|
| **判据卡死** | 跑 25 分钟无进展、0 个结果文件、进程还活着（基线只要 6.5 分钟） | **停掉它 → 回退改动 → 不提交** |
| **判据报红但不确定是不是真的** | 只有一行不同，而同码两次一致 | 按 `compare-admin-dumps.py` 头部那条复核；**复核完仍不确定就写进提交信息**，别默认它对 |
| **判据的输入是坏的** | 空 dump 被当成"没变化" | 判据必须自己拦（见 `test-compare-admin-dumps.sh` 那三个方向） |

### 那条最重要的规矩

> **判据没跑完 ⇒ 改动【未经验证】⇒ 不提交。**

实测过一次：改动**编译 0 错、区间也被校验器验过全绿**，但 `:daemon:test` 卡死了
⇒ 我把它回退了、分支也删了。**那是这一程第一次"改对了但没敢交"** ——
而它是对的：前面正是因为"编译过就往下走"才推坏过东西（`createWindowShell` 那次
`this.home = home` 自赋值，编译完全合法、窗口却打不开）。

⇒ **"编译过"永远只是必要条件**；判据跑不完时，唯一诚实的动作是**回到没改的状态**。

## 5. 怎么破例

**规范是默认值，不是法律。** 任何一条要破，按这个格式**在代码里**写下来：

```kotlin
// ⚠️ 破例：<哪一条> —— <为什么>
//   实测/依据：<证据>
//   代价：<破了之后谁买单>
```

本仓已有的正例（照这个写）：软键盘那段 `KEY_HEIGHT = 50f` 的注释 ——
它解释了为什么**不能**照字面缩回去（44dp < Android 的 48dp 最小可点尺寸 ⇒ 手指按不准）。

> **有理由的例外是好品味；没理由的达标是坏品味。**
> 反过来也成立：**为了让数字好看而删注释、挪注释，是把可读性换成 `wc -l`。**

---

## 6. 规范自己怎么维护

1. **每条规范必须有一条命令**能回答它（第 2 节那张表的最后一列）。
   写不出命令 ⇒ 那条规范还不成熟，先别写进来。
2. **数字要写成命令，不要写成事实。**
   写死一个数只会给"写下那天"的答案；写成命令每次都给今天的答案。
   （本仓为此吃过一次亏：目标正文里那句「ConsolePage = 9150 行 / 超 500 的有 16 个」，
   实测当天是「1989 / 9 个」。）
3. **改了阈值 ⇒ 同时改这里和 `code-taste.md` 的理由**，别只改一处。
4. 本文件修改后要跑：`bash scripts/check-docs-map.sh` ＋ `bash scripts/check-doc-sections.sh docs/coding-standards.md`。

---

## 出处

- [detekt 官方默认配置][detekt]（Kotlin）
- [PMD Code Size Rules][pmd]（Java）
- [Checkstyle Size Violations][checkstyle]（Java；我读到的是 2.4 那一版镜像，数值与现行默认一致）
- Kuikly 官方 skill 与官方 docs（`Introduction/paradigm.md`、`DevGuide/expand-native-api.md`、
  `DevGuide/expand-native-ui.md`、`DevGuide/thread-and-coroutines.md`）
- 本仓实测：`docs/code-taste.md`、`docs/refactor-main-plan.md`

[detekt]: https://raw.githubusercontent.com/detekt/detekt/main/detekt-core/src/main/resources/default-detekt-config.yml
[pmd]: https://pmd.sourceforge.io/pmd-4.3/rules/codesize.html
[checkstyle]: http://dev.cs.ovgu.de/java/checkstyle-2.4/config_sizes.html
