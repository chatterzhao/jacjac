package android.util;

/**
 * JVM 侧的 Android 垫片（shim）。
 *
 * vendored 的 Termux 终端模拟器核心只有一个 Android 依赖：`android.util.Base64.decode`
 * （用于 OSC 52 剪贴板）。在 JVM 上跑就需要补这一个类。
 *
 * ⚠️ 本目录**只在 JVM 构建里挂**。Android 构建挂的是同一份 vendored 源码，
 * 但用 android.jar 里真实的 `android.util.Base64`——所以这个垫片绝不能进 APK，
 * 否则会和系统类冲突。
 */
public final class Base64 {

    private Base64() {
    }

    /** 语义对齐 Android 的 `Base64.decode(str, flags)`；OSC 52 场景下用宽松解码更安全。 */
    public static byte[] decode(String str, int flags) {
        return java.util.Base64.getMimeDecoder().decode(str);
    }
}
