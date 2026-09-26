package dev.aircontrol.daemon

import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * 传输加密用的自签身份（证书 + 私钥）。
 *
 * ## 为什么是自签 + 指纹固定，而不是买证书 / 用 CA
 *
 * 这个管道是**点对点**的：手机直连你自己那台机器，没有域名、也不该依赖公网 CA。
 * 自签证书 + **配对时固定指纹**能给出同样强的保证（中间人换不掉证书），
 * 而且不需要域名、不需要联网续期。
 *
 * 指纹会跟着连接串一起给到手机（`#fp=`），所以"信任哪个证书"是**配对那一刻决定的**，
 * 不是"系统信任谁就信谁"。
 *
 * ## 为什么用 keytool 生成
 *
 * JVM **没有**公开 API 能签一张 X.509 证书（要 BouncyCastle 之类的库）。
 * 而 `keytool` 就在 JDK 里 —— daemon 本来就要跑在 JDK 上，所以这不是新依赖。
 * 生成一次、落盘复用；下次启动直接读。
 */
object TlsIdentity {

    /** 密钥库里的别名。 */
    const val ALIAS = "aircontrol"

    /** 落盘文件名（PKCS12）。 */
    const val FILE_NAME = "tls-identity.p12"

    private const val PASSWORD = "aircontrol-local"

    /** 证书有效期。自签 + 指纹固定，过期只会让用户重配一次，所以给长一点。 */
    private const val VALIDITY_DAYS = 3650

    /**
     * 拿到（必要时先生成）这份身份。
     *
     * [dir] 通常是 `~/.aircontrol`。生成失败会**抛出**：宁可起不来，
     * 也不要"以为开了加密其实没开"。
     */
    fun ensure(dir: File): Material {
        val file = File(dir, FILE_NAME)
        if (!file.exists()) {
            dir.mkdirs()
            generate(file)
        }
        val ks = KeyStore.getInstance("PKCS12")
        file.inputStream().use { ks.load(it, PASSWORD.toCharArray()) }
        val cert = ks.getCertificate(ALIAS) as? X509Certificate
            ?: error("密钥库里没有证书（$file）—— 删掉它重启即可重新生成")
        return Material(ks, PASSWORD, fingerprintOf(cert))
    }

    /**
     * 证书的 SHA-256 指纹，形如 `AB:CD:...`。
     *
     * 这是**给人看、也给手机固定**的东西：配对时手机记住它，之后换了证书就拒连。
     */
    fun fingerprintOf(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }

    private fun generate(file: File) {
        val javaHome = System.getProperty("java.home")
        val candidates = keytoolCandidates(javaHome)
        val keytool = candidates.firstOrNull { it.canExecute() }
        check(keytool != null) {
            "找不到 keytool —— daemon 需要在 **JDK** 上跑，不是 JRE。找过这些位置：\n" +
                candidates.joinToString("\n") { "  $it${if (it.exists()) "" else "（不存在）"}" }
        }
        val proc = ProcessBuilder(
            keytool.absolutePath,
            "-genkeypair",
            "-alias", ALIAS,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "$VALIDITY_DAYS",
            "-dname", "CN=AirControl",
            "-storetype", "PKCS12",
            "-keystore", file.absolutePath,
            "-storepass", PASSWORD,
            "-keypass", PASSWORD,
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "生成证书失败（keytool 退出码 ${proc.exitValue()}）：\n$out" }
    }

    /** 一份可用的身份。 */
    data class Material(
        val keyStore: KeyStore,
        /** 密钥库口令（自签本地用途，不是机密）。 */
        val password: String,
        /** 证书 SHA-256 指纹，给手机固定用。 */
        val fingerprintSha256: String,
    )
}

/**
 * `keytool` 的候选路径 ✓（**纯函数** ✓ —— 所以"Windows 上要找 `.exe`"这件事在任何机器上都测得了 ✓）。
 *
 * ## 为什么需要它 ✗✓（2026-09-26 真机踩到 ✓）
 *
 * 原来写的是 `File(javaHome, "bin/keytool")` ✗ —— 在 macOS / Linux 上没问题 ✓，
 * 而 **Windows 上的可执行文件叫 `keytool.exe`** ✗ → `canExecute()` 永远 false ✓ →
 * `TlsIdentity.generate` 直接抛"找不到 keytool（…）—— daemon 需要在 JDK 上跑" ✓✓。
 * 后果不是"少个小功能" ✗：**`--tls` / wss 那条路在 Windows 上根本起不来** ✗，
 * 而且报错把锅推给"你得用 JDK" ✗（用户明明就是 JDK ✓）—— 典型的**报错指向错的方向** ✓。
 *
 * ⚠️ 同族的一条：**Windows 上的 `canExecute()` 认的是扩展名** ✓（`.exe`/`.bat`/`.cmd`/`.com` ✓），
 * 所以这里**不能**靠"少写后缀碰运气"✗ —— 必须真的把 `.exe` 列出来 ✓。
 */
internal fun keytoolCandidates(
    javaHome: String,
    osName: String = System.getProperty("os.name").orEmpty(),
): List<File> {
    val bin = File(javaHome, "bin")
    return if (osName.startsWith("Windows", ignoreCase = true)) {
        listOf(File(bin, "keytool.exe"), File(bin, "keytool"))
    } else {
        listOf(File(bin, "keytool"))
    }
}
