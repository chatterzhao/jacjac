# `scripts/refactor/` —— 拆大文件用的三个工具 ✓

> ★ 它们不是"一次性的脚本"✗ —— 是 `docs/code-taste.md` §10 那套做法的**可执行部分** ✓。
> ★ 来源 ✓：拆 `ConsolePage.kt`（9213 → 1974）与 `Main.kt`（5495 → 4800）时【边撞边补】出来的 ✓。

## 怎么配合用 ✓

```
① scripts/refactor/move_ext.py      把【一个方法】从类里搬到顶层（★ 补上接收者 ⇒ 扩展函数 ✓）
② scripts/refactor/open_members.py  编译报"不可见／找不到"时 ⇒ ★ 按名字放开可见性 ＋ 补嵌套 import ✓
③ scripts/refactor/prune_imports.py 剪掉新文件里没用的 import ✓（★ 只在【全部搬完之后】跑 ✗）
```

## ★★ 三条【血的教训】都写在脚本里了（★ 别绕过 ✓）

```
★ ① `prune_imports` 【必须在"内容全就位之后"】跑 ✗✓ ——
     追加模式下【先剪再追加】⇒ 会剪掉后追加那段要用的 import ✓（第 122 轮踩过 ✓）。
★ ② `open_members` 要找【两个范围】✗✓：类内 ✓ ＋ 文件级 ✓（第 107 轮补的 ✓）。
★ ③ 修饰符列表要【认全】✗✓ —— `override` ／ `open` ／ `suspend` ／ 多行签名 ／ 单表达式 ✓；
     少一个 ⇒ ★ 那个方法就"认不出"⇒ 报错说得含糊 ✓（第 175 ／ 176 轮踩过两次 ✓）。
```

## ★ 用法示例 ✓

```bash
# 把 MacHostInput.injectionProbe 搬到 InjectionProbe.kt（★ 追加 ✓）
python3 scripts/refactor/move_ext.py \
    --src daemon/src/main/kotlin/dev/aircontrol/daemon/input/MacHostInput.kt \
    --cls MacHostInput --sig "fun injectionProbe(" --dst InjectionProbe.kt

# 编译 ⇒ 按报错放开可见性 ＋ 补嵌套 import（★ 第 5 个参数是"往哪个文件补 import" ✓）
python3 scripts/refactor/open_members.py /tmp/c.log <主文件> <类名> <目标文件>

# ★ 全部搬完之后 ✓ 才剪 import
python3 scripts/refactor/prune_imports.py <新文件>
```

## ⚠️ 判据 ✓（★ 每一步都不是"看着对"✗）

```
★ 三步，顺序别省 ✗：
① :daemon:compileKotlin                  =>  ★ 0 错误 ✓（★ 但它【只编译 main】✗✓）
② ★ :daemon:compileTestKotlin             =>  ★ 0 错误 ✓✓（★ 几十秒 ✓ —— 见下面那一条 ✓）
③ :daemon:test                           =>  ★ 753 个测试 ✓（★ 6 分钟 ✓；用
                                              scripts/check-daemon-test-reds.sh 判 ✓）
"只动可见性"自查（非 internal 的新增行 = 0 ✓）=>  ★ 确认没顺手改逻辑 ✓
真机截图（★ 先跑 check-device-awake.sh ✗）  =>  ★ app 侧 ✓
```

### ★★ 第 ② 步【不能省】✗✓（2026-10-05 加 ✓ —— 被一次"1 秒失败"逮到 ✓）

```
★★ `:daemon:compileKotlin` ★【只编译 `main` ✗，不编译 `test`】✓✓。
★ 而 ★【测试也会调用 `internal` 成员】✗✓ —— ★ 那正是 `internal`（而不是 `private`）
   的意义 ✓：★ 让测试能测 ✓。
★ 实测 ✓（搬 `MacHostInput.dragTypeFor` ／ `upTypeFor` ✓）：
     · `:daemon:compileKotlin`     ⇒ ★ EXIT=0 ✓✓（★ 看起来全对 ✗）
     · 而 `ScreenInputTest.kt:254` ⇒ ★ `Unresolved reference 'dragTypeFor'` ✗✓
       （★ 它 `new MacHostInput()` 只为测一个纯映射 ✓ —— `input.dragTypeFor(…)` ✓）
     · ★ 于是 `:daemon:test` 【1 秒】就失败 ✓
★★ ⇒ ★【不跑第 ② 步 ⇒ 你要等 6 分钟才知道"这次搬家弄坏了 test"✗】✓✓
   ★ 而跑了它 ⇒ ★【几十秒】就知道 ✓。
```

### ⚠️ 而"搬走测试调用的 internal 成员"算不算"顺手改逻辑"✗

```
★ 不算 ✓ —— ★【但也【不能不管】✗】：
   ★ 搬走一个 `internal` 成员 ✗，本身就是【契约变更】✗ ⇒ ★ 调用点【必须跟着改】✓。
   ★ 所以两条路 ✓：
     · ★ 给测试加一条 `import <新位置>` ✗ —— ★ 那是【跟随性修改】✓，不是改逻辑 ✓；
       ★ 而它【要单独说清】✗，别混在"搬家"里 ✓。
     · ★ 或【挑测试不调的那族搬】✗ —— ★ 更稳 ✓。
```
