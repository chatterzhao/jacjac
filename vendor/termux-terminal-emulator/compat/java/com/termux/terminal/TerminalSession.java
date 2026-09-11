package com.termux.terminal;

/**
 * 兼容层空壳（**这是我们写的，不是 vendored 代码**）。
 *
 * 上游的 `TerminalSession` 负责 PTY 生命周期（`android.os.Handler` / `android.system.Os` /
 * JNI），并且是 `TerminalSessionClient` 各回调的参数类型。我们**不需要它**——
 * PTY 由 `pty4j` 负责，终端字节我们自己搬。
 *
 * 但 `TerminalEmulator` 的构造函数要求传一个 `TerminalSessionClient`，
 * 而那个接口的方法签名里带着 `TerminalSession`。所以这里放一个同名空壳把类型凑齐。
 *
 * **永远不要实例化它**——我们从不构造它，只是让类型检查通过。
 */
public final class TerminalSession {

    private TerminalSession() {
        throw new UnsupportedOperationException(
            "兼容层空壳：AirControl 不需要 Termux 的 PTY 会话实现（我们用 pty4j）"
        );
    }
}
