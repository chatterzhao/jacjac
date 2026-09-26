# 输入交互：RustDesk 怎么做 + 我们的计划

> 2026-09-26 ✓。起因是用户的一批实测反馈 ✓（原话）：
> 「屏幕模式现在是**触摸模式和光标模式结合了** ✓，看看 rustdesk 他们是不是区分开 ✓，通过一个模式按钮切换 ✓」
> 「输入框『打出去』正常 ✓，但是**退格键就无用了** ✗」
> 「能否实现**手机键盘实时输入** ✓，一切操作都翻译过去 ✓，含快捷键 ✓，包括对方设置了自定义键都按对方的翻译 ✓」
> 「虚拟键盘按键与**终端模式页面布局一样** ✓」
> 「**分屏时手机键盘到底焦点在哪个输入框** ✓，或者怎么判断失焦 ✓ —— 用户即使分屏，还是**最后焦点点那边输入在哪边** ✓」

## 一、RustDesk 的移动端怎么做（源码级 ✓）

来源：`flutter/lib/mobile/pages/remote_page.dart` ✓（另参考桌面端 `desktop/pages/remote_page.dart` ✓）。

### 1. 触摸模式 / 鼠标模式是**分开**的 ✓ —— 而且是个**开关按钮**

```dart
gFFI.ffiModel.touchMode                    // 布尔状态 ✓
gFFI.ffiModel.toggleTouchMode()            // 切换 ✓
bind.mainSetLocalOption(key: kOptionTouchMode, value: v ? 'Y' : 'N')   // 记住 ✓
```
* 按钮图标直接体现模式 ✓：`Icons.touch_app` ↔ `Icons.mouse` ✓（就是用户说的"一个模式按钮" ✓）
* 开关住在 **手势帮助面板**里 ✓（`getGestureHelp()` → `GestureHelp(touchMode:, onTouchModeChange:)` ✓）
* **它决定手势怎么解释** ✓：
```dart
inputModel.isPhysicalMouse.value
  ? getBodyForMobile()                                   // 直接当鼠标 ✓
  : RawTouchGestureDetectorRegion(child: getBodyForMobile(), ffi: gFFI)   // 当触摸 ✓
```
* 鼠标模式另有 `mobile/widgets/floating_mouse.dart` ✓ —— 一个**悬浮光标** / 虚拟触控板 ✓
  （手指拖动 → 移动远端光标 ✓；点 → 在光标处点击 ✓）

### 2. 软键盘：**隐藏输入框 + 差分**（退格就是这么做出来的 ✓✓）

```dart
final initText = '1' * 1024;                    // 初值：1024 个 '1' ✓（防自动纠错/联想干扰 ✓）
final _textController = TextEditingController(text: initText);

void _handleNonIOSSoftKeyboardInput(String newValue) {
  final oldValue = _value; _value = newValue;
  if (newValue.length == oldValue.length) { /* ? */ }
  else if (newValue.length < oldValue.length) {
    inputModel.inputKey('VK_BACK');             // ⭐ 变短 → 发退格 ✓✓
  } else {
    final content = newValue.substring(oldValue.length);   // 只发**新增的那段** ✓
    if (content.length > 1) bind.sessionInputString(value: content);
    else inputChar(content);                    // 单字符走按键 ✓
  }
}
```
* **多字符**：`bind.sessionInputString` ✓（一次把一段塞过去 ✓）
* **单字符**：`inputChar()` ✓ —— 并且把 `'\n'`→`VK_RETURN` ✓、`' '`→`VK_SPACE` ✓
* **自动配对特判** ✓：`""` `()` `[]` `<>` `{}` `“”` `《》` `（）` `【】` 这些**成对**的，
  输入时整段发 ✓（不然第二个括号永远打不进去 ✓ —— 输入法会自动补第一个 ✓）
* **iOS 另有一套** ✓ `_handleIOSSoftKeyboardInput` ✓：按 `composing range`（拼音候选未上屏 ✓）
  和**公共前缀**算增量 ✓ —— 还在拼的时候**不发**，避免把候选字发过去 ✓
* **开键盘** ✓ `openKeyboard()` → `enable_soft_keyboard(true)` → **延时** `setState(_showEdit = true)`
  → **再延时** `_mobileFocusNode.requestFocus()` ✓（两次延时是为了**防键盘显示/隐藏来回跳** ✓）

### 3. 按键行（`KeyHelpTools`）：粘滞修饰键 + 分组

* 修饰键是**开关**（点一下粘住 ✓）：`Ctrl` / `Alt` / `Shift` / `Cmd`(Mac) 或 `Win`(其他) ✓
* 三个分组按钮：`Fn`（→ **F1..F12** ✓）、`📌`（常驻）、`...`（→ 更多键 ✓）
* 「更多」里是：`Esc` `Tab` `Home` `End` `Ins` `Del` `PgUp` `PgDn`（Win/Linux 还有 `PrtScr`
  `ScrollLock` `Pause` `Menu` ✓）+ `Enter` + **方向键** + **`Ctrl+C` / `Ctrl+V` / `Ctrl+S`** ✓
* 组合键用 `sendPrompt(isMac, 'VK_C')` ✓：**临时置位修饰键** → 发键 → **恢复原值** ✓
* 它还会 `_updateRect()` 把自己的矩形告诉 `cursorModel` ✓ —— 免得**远端光标画到按键行底下** ✓

### 4. 焦点：**两个 FocusNode + 键盘可见性**

```dart
final _mobileFocusNode   = FocusNode();   // 软键盘那个隐藏输入框 ✓
final _physicalFocusNode = FocusNode();   // 物理键盘 ✓
final keyboardVisibilityController = KeyboardVisibilityController();
// onSoftKeyboardChanged(visible): 不可见 → 收键盘 + physical 拿焦点；
//                                可见   → 延时后 mobile 拿焦点 ✓
```
* 桌面端还把"**指针按下**"当作**重新宣告所有权**的时机 ✓（`onPointerDown` → 置
  `_cursorOverImage = true` → `_syncMacOSKeyboardGrab()` ✓）—— 也就是用户说的
  **「最后点的哪边，输入就在哪边」** ✓✓

### 5. 其它值得抄的两条 ✓

* **自定义键 / 对方布局** ✓：物理键盘走 `sessionSetKeyboardMode('map')` ✓（Map 模式：
  按**对方**的键盘布局翻译 ✓，Wayland 上还会自动切到 map 模式 ✓）
* **不能乱发** ✓：`inputModel.keyboardInputAllowed` ✓ —— Wayland 对端要先弹框确认
  （因为那条路会走剪贴板 ✓）✓

## 二、我们现在是什么样（实测核对 ✓）

| 项 | RustDesk ✓ | 我们 |
|---|---|---|
| 触摸/光标模式 | **分开** ✓ + 模式按钮 ✓ + 记住 ✓ | **混在一起** ✗（代码里根本没有"模式"这个概念 ✓） |
| 软键盘 | 隐藏输入框**差分** ✓ → 实时 ✓、退格 ✓ | **草稿 + 「打进去」整段发** ✗（`ScreenTypeText.kt`：`{"text":"…"}` ✓）→ **退格必然无效** ✗、也无法实时 ✓ |
| 按键行 | 粘滞修饰键 + Fn/更多/方向/组合键 ✓ | 有（带 `mods` ✓），但布局与终端页不统一 ✗ |
| 焦点 | 两个 FocusNode + 可见性 ✓ / 指针按下重新宣告 ✓ | 未定义 ✗（分屏时"输入去哪儿"没有规则 ✗） |

## 三、我们的实现计划（按性价比排序 ✓）

1. **屏幕输入改成"差分实时"** ✓✓（收益最大 ✓，退格/实时/快捷键一起解决 ✓）
   * 本地维护一份 shadow 字符串 ✓
   * 每次输入 → 比长度：**变短** → 发 `/screen` 的 **`key: backspace`** ✓；
     **变长** → 发新增的那段（多字符走 `text` ✓、单字符可走 `key` ✓）
   * 保留「打进去」按钮 ✓ 但语义改成"把这段补发一次" ✓（兼容旧习惯 ✓）
   * 成对符号特判 ✓（照抄 RustDesk ✓）
2. **加"触摸 / 光标"模式开关** ✓（一个按钮 ✓ + 记住 ✓）
   * **触摸模式**：手指就是鼠标 ✓ —— 点 = 那边的点 ✓、拖 = 拖 ✓（现在就是这套 ✓）
   * **光标模式**：手指当**触控板** ✓ —— 拖 = **移动远端光标** ✓、点 = **在光标处点击** ✓
     （需要新的 `move` 报文 ✓；协议侧已有 `mouseMove` ✓，补一条归一化相对位移即可 ✓）
3. **按键行与终端页统一** ✓（同一套组件/布局 ✓，屏幕页复用终端的那个 ✓）
4. **焦点规则写死一句话** ✓✓：**最后点的那块拥有输入** ✓ ——
   点屏幕区 → 屏幕输入框拿焦点 & 终端输入框失焦 ✓；点终端 → 反过来 ✓；
   并在界面上**标出当前焦点在哪边** ✓（用户要求 ✓）
5. **对端布局/自定义键** ✓：接 RustDesk 的 **map 模式**思路 ✓ ——
   我们目前只发字符 ✓；具名键按**对端**解释 ✓ 这条要在协议里写清（`key` 的 `name` 用**标准名** ✓）

## 四、实测出来的坑（都是真机验证过的 ✓，别再踩第二次）

### 1. ⚠️ 屏幕画面区的**几何随状态变** —— 点位必须先问 app
同一条命令、同一台机器，`onSizeChanged` + `getLocationOnScreen` 记录到过：

```
493x1033 at (540,946)      ← 键盘收起时
493x1076 at (540,902)      ← 中间态
493x1033 at (540,946)      ← 又变回来
```
**高度差可达 341 px**（692 ↔ 1033 ✓）—— 因为**键盘是否弹起、☰ 面板是否打开**都会挤压它。

⇒ **规矩** ✓：**要坐标就现问** —— 视图自己在 `onSizeChanged` 里打一行
`Log.d("AirControl", "screen view geometry: ${w}x$h at (${loc[0]},${loc[1]})")` ✓
（`getLocationOnScreen` ✓），自动化脚本读这一行再算中心 ✓。
**目测截图 ✗ / 按布局推断 ✗ / 复用历史坐标 ✗ 都不行**（本项目的自动化测试为此栽过**三次** ✓）。

### 2. ⚠️ Kuikly 的 `attr { }` **只在创建时求值一次**
所以下面这种写法**切换后不会重绘** ✗：

```kotlin
attr { text(if (ctx.screenCursor) "光标模式的话" else "触摸模式的话") }   // ✗ 不重绘
```
（本文件里"发完要显式 setText"那条注释，说的是同一个坑 ✓。）

**正解** ✓：把两种文案**拆成两个 `vif`**，条件里带上那个 observable ✓：

```kotlin
vif({ ctx.showsScreen() && ctx.screenCursor })  { Text { attr { text("拖动 = 移动光标 · 点一下 = 在光标处点击") } } }
vif({ ctx.showsScreen() && !ctx.screenCursor }) { Text { attr { text("点一下 = 点一下 · 拖动 = 滚动 · 长按后拖 = 拖拽") } } }
```
判据 ✓：截图里那行字**真的跟着模式变**了 ✓（切换前是"拖动 = 滚动" ✗）。

### 3. ⚠️ 自动化点击：**别用缩放截图量坐标**
`adb exec-out screencap` 出来的是 **1080x2400**，肉眼在缩略图上读会**偏一行、偏一百多像素** ✗。
要用就用两种可靠手段之一 ✓：
* 让 app 自报（上面第 1 条 ✓）；
* `adb shell uiautomator dump` ✓（原生子 View 与 Kuikly 的命中区都在里面 ✓）——
  ⚠️ 但它**会把 app 的临时面板关掉** ✗，所以顺序必须是"**先 dump 拿坐标，再单独一条命令去点**" ✓。

### 4. ✅ 已经验证过的两条链路（判据留档）
* **打字 / 退格**（差分实时 ✓）：`ABC` → 目标端 `…ABC` ✓；按一次退格 → `…AB` ✓；再两次 → 回到基线 ✓；
  执行端日志逐字符可见（`/screen 打字 1 个字符：A` ✓）与 `/screen 按键 backspace` ✓。
* **触摸 / 光标模式** ✓：触摸 —— 点画面区 → `/screen 点击 归一化=(0.499, 0.5) → 屏幕点=(733, 478)` ✓；
  光标 —— 拖动 → 远端光标 `733,476 → 1073,929` ✓（`/tmp/cursorpos` 判据 ✓）。

## 五、焦点可见性：做成了（2026-09-26 ✓）

**用户的要求** ✓：「分屏时手机键盘到底焦点在哪个输入框 ✓，或者怎么判断失焦 ✓ ——
用户即使分屏，还是**最后焦点点那边输入在哪边** ✓」。

**行为**（本来就是 Android 的规矩 ✓，实测过 ✓）：
* 点屏幕输入框 / 在框里打字 → 键盘为**屏幕**弹 ✓、字进屏幕 ✓
* 按终端 ⌨ 按钮 / 按终端的按键行 → 键盘为**终端**弹 ✓、字节进 PTY ✓

**可见性** ✓：`noteFocus(which)` → 设 `status` → setter 里**顺带设 `notice`** →
顶部状态行下面出现一行浅蓝提示 ✓（`键盘输入 → 屏幕区 ✓` / `键盘输入 → 终端 ✓`）。
⚠️ 它**只亮 6 秒**（`NOTICE_MS = 6_000` ✓、淡入 0.2 秒 ✓、淡出 2.4 秒 ✓）——
**自动化测试抓图必须在 6 秒内** ✓，否则会误判成"没显示" ✗（本项目的测试为此绕过一次弯 ✓）。

**调用点** ✓：① 屏幕输入框 `textDidChange` ✓；② 终端 `showKeyboard()`（⌨ 按钮 ✓）；
③ 终端按键行（往终端按键 ✓）。**未覆盖** ✗：光点终端**画面**（不按键）不会切 ✓ ——
主路径已够用，这条留作后续 ✓。

## 六、对端键盘布局 / 自定义键：我们的答案（2026-09-26 实测 ✓）

用户的要求 ✓：「一切操作都翻译过去，含快捷键，**包括对方设置了自定义键都按对方的翻译或者解释**」。

我们分两条路走，各司其职 ✓：

| 操作 | 走哪条 | 谁说了算 | 实测 |
|---|---|---|---|
| **打字**（输入框实时差分 ✓） | `/screen` 的 `text` → 宿主 `typeText` ✓ | **字符本身**（Unicode 直插 ✓） | `@` → 目标端 `@` ✓；`中文✓` → 原样 ✓✓ |
| **具名键**（ESC / TAB / 方向键 / F1–F12…） | `/screen` 的 `key` → `HostInput.key(name)` ✓ | **宿主的键码表**（`macKeyCode` ✓ / X11 ✓ / Windows VK ✓） | 终端与屏幕两侧的键条都已验证可用 ✓ |
| **组合键**（Ctrl+C 等 ✓） | 同上，带 `mods` ✓ → 一个字符一次按键事件 ✓ | 宿主 ✓ | `hostInput.key(ch, mods)` ✓ |

**为什么这样就是"按对方的解释"** ✓：
* **字符**不经过任何布局翻译 ✓ —— 用户打 `@`，对面就得到 `@` ✓（**不受对端键盘布局影响** ✓）；
  这正是"按用户意图"的那一半 ✓。
* **具名键**交给宿主的键码表 ✓ —— 对端把 CapsLock / 自定义重映射 / 输入法怎么解释，**由对端决定** ✓；
  我们只发**标准名**（`ESC`/`TAB`/`UP`/`PAGEUP`… ✓），绝不自作主张翻译成字符 ✗。

⚠️ **没有照抄 RustDesk 的 "map 模式"** ✓：那是为**物理键盘**准备的（把键位按对端布局映射 ✓）。
我们的输入来自**手机软键盘** ✓ —— 到手上时已经是**字符**了 ✓，再做布局映射等于**翻译两遍** ✗✗。
**结论** ✓：`text` 走字符、`key` 走标准名，就是对端布局正确的那条路 ✓。

## 七、四个坑（做这一批时踩的，别再踩 ✓）

1. **`vif` 的条件块没关好** ✓ → 后面的东西被一起关进那个分支里 ✗
   （实测：屏幕的输入行与键条被关进 `!screenCursor`，切到光标模式就"整块不建" ✗✓）。
   定位办法：**括号深度回溯**找最近的外层开口 ✓（一刀命中 ✓）。
2. **Kuikly 的 `attr { }` 只在创建时求值一次** ✓ → 动态文案必须拆成两个 `vif` ✓。
3. **`notice` 提示只亮 6 秒** ✓（`NOTICE_MS=6000` ✓）→ **抓图要在 6 秒内** ✓，
   否则会把"显示过"误判成"没显示" ✗。
4. **横向父容器里，两行键条必须用 `flexDirectionColumn` 包住** ✓
   （不然会被并排摆成一行 ✗ —— 实测截图里 `ESC SHIFT ↑ END PGUP` 与 `TAB CTRL ALT` 挤在一起 ✓）。
