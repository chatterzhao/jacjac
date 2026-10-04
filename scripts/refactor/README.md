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
:daemon:compileKotlin                    =>  ★ 0 错误 ✓
"只动可见性"自查（非 internal 的新增行 = 0 ✓）=>  ★ 确认没顺手改逻辑 ✓
:daemon:test                             =>  ★ 753 个测试 ✓（daemon 侧 ✓）
真机截图（★ 先跑 check-device-awake.sh ✗）  =>  ★ app 侧 ✓
```
