# vendored: Termux `terminal-emulator`

终端模拟器核心，来自 [termux/termux-app](https://github.com/termux/termux-app) 的
`terminal-emulator` 模块，固定 tag **v0.118.0**。

## 许可证：Apache-2.0

Termux 主仓是 GPLv3，但仓库根目录的 `LICENSE.md` 明确列出例外：

> The `termux/termux-app` repository is released under [GPLv3 only] license.
> **Exceptions**: [Terminal Emulator for Android] code is used which is released under
> [Apache 2.0] license. Check `terminal-view` and `terminal-emulator` libraries.

`terminal-emulator` 源自 `jackpal/Android-Terminal-Emulator`（Apache-2.0）。
**本目录下的代码按 Apache-2.0 使用。**

> ⚠️ JitPack 上的 POM 把 license 写成 `Other`，自动扫描工具会报警。
> 我们的依据是上面这段仓库例外声明 + jackpal 的上游许可。

## 我们改了什么

## 我们对上游做的唯一增补

渲染要逐格取「字符 + 样式」。`TerminalRow.mText` / `getStyle(col)` / `findStartOfColumn(col)`
都是 public，唯独 `TerminalBuffer.mLines` 是包内可见——**只缺一个从 Buffer 取行的入口**。
所以在 `TerminalBuffer` 里加了**一个纯新增方法**（不改动任何现有行为，位置有显眼注释）：

```java
public TerminalRow getRow(int externalRow) { return mLines[externalToInternalRow(externalRow)]; }
```

升级上游版本时需重新套用这一处。

## 构建侧的两个垫片

除上面那一处增补外，**没有改任何代码**。垫片都在 `term/src/jvmShim/`，
**只在 JVM 构建挂**；Android 构建挂同一份源码 + android.jar 里的真类：

| 垫片 | 为什么 |
|---|---|
| `android/util/Base64.java` | 核心代码里**唯一**的 Android 类依赖（OSC 52 剪贴板），只用到 `decode` |
| `android/view/KeyEvent.java` | `KeyHandler` 需要的按键码常量（取 AOSP 真值，不能改） |

另在 `compat/java/` 放了一个 `TerminalSession` 空壳——上游 `TerminalSessionClient`
的方法签名带着它，而那是 PTY 生命周期类（Android + JNI），我们不要。

## 谁在用

**Client客户端 App**（手机渲染）。daemon **不用**它——
屏幕的权威在 tmux，daemon 只搬字节，不该维护第二份屏幕（见
{docs/terminal-pipe-design.md §5.1}）。daemon 只在测试里用它核对管道。

## 为什么是这几个文件

只取了模拟器核心，**没有取** `TerminalSession` / `JNI`（那是 PTY 生命周期 + 原生代码，
我们已经有 `pty4j` 了）：

| 文件 | 作用 |
|---|---|
| `TerminalEmulator.java` | VT 模拟器本体：`append(byte[], int)` 吃字节，维护屏幕 |
| `TerminalBuffer.java` / `TerminalRow.java` | 字符网格 + 回滚缓冲 |
| `TextStyle.java` | 单元格样式（颜色、粗体…） |
| `WcWidth.java` | Unicode 15 宽字符表（CJK/emoji 对齐） |
| `TerminalOutput.java` | 输出回调接口（我们要实现的） |
| `TerminalColors.java` / `TerminalColorScheme.java` | 调色板 |
| `ByteQueue.java` | 输入字节队列 |

## 怎么用

```java
TerminalEmulator emulator = new TerminalEmulator(output, 80, 24, 1000, client);
emulator.append(bytesFromPty, bytesFromPty.length);   // 字节进去
TerminalBuffer screen = emulator.getScreen();          // 字符网格出来
```
