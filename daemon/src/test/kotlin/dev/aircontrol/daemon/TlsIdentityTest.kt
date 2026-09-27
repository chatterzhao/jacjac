package dev.aircontrol.daemon

import java.security.KeyStore
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 自签身份的确定性测试。
 *
 * 为什么先测这一块：传输加密的最后一步是"手机固定证书指纹"，
 * 而**前提是 daemon 能稳定地生成同一份身份、并算出同一个指纹**。
 * 这件事不依赖网络、不依赖 Ktor，可以现在就钉死。
 */
class TlsIdentityTest {

    @Test
    fun `首次调用会生成身份，再次调用复用同一份（指纹不变）`() {
        val dir = java.nio.file.Files.createTempDirectory("aircontrol-tls").toFile().apply { deleteOnExit() }
        val a = TlsIdentity.ensure(dir)
        assertTrue(java.io.File(dir, TlsIdentity.FILE_NAME).exists(), "密钥库应当落盘")
        val b = TlsIdentity.ensure(dir)
        assertEquals(a.fingerprintSha256, b.fingerprintSha256, "同一份身份必须算出同一个指纹")
    }

    @Test
    fun `指纹是 SHA-256 的十六进制冒号形式`() {
        val dir = java.nio.file.Files.createTempDirectory("aircontrol-tls").toFile().apply { deleteOnExit() }
        val fp = TlsIdentity.ensure(dir).fingerprintSha256
        assertEquals(32, fp.split(":").size, "SHA-256 = 32 字节：$fp")
        assertTrue(fp.split(":").all { it.length == 2 && it.all { c -> c in "0123456789ABCDEF" } }, "格式不对：$fp")
    }

    @Test
    fun `生成的证书能装回密钥库，且主题是我们期望的`() {
        val dir = java.nio.file.Files.createTempDirectory("aircontrol-tls").toFile().apply { deleteOnExit() }
        val m = TlsIdentity.ensure(dir)
        val ks = KeyStore.getInstance("PKCS12")
        java.io.File(dir, TlsIdentity.FILE_NAME).inputStream().use { ks.load(it, m.password.toCharArray()) }
        val cert = ks.getCertificate(TlsIdentity.ALIAS) as? X509Certificate
        assertNotNull(cert, "密钥库里应当有证书")
        assertTrue(cert.subjectX500Principal.name.contains("CN=AirControl"), "主题：${cert.subjectX500Principal.name}")
        assertTrue(cert.notAfter.after(java.util.Date()), "证书不该已经过期")
    }

    /**
     * ⭐ **Windows 上要找 `keytool.exe`** ✓✓ —— 这条守的是真机上踩到的那个 bug ✗✓。
     *
     * 原来代码只拼 `bin/keytool` ✗，在 Windows 上 `canExecute()` 永远 false ✓ →
     * **`--tls` 那条路在 Windows 上根本起不来** ✗，而报错还写着"你得用 JDK" ✗（用户本来就是 ✓）。
     *
     * 为什么能在**任何**机器上测 ✓：`keytoolCandidates` 的 osName 是**参数** ✓，
     * 所以"Windows 的候选里必须有 `.exe`"这件事不依赖宿主系统 ✓（这正是把它抽成纯函数的理由 ✓）。
     */
    @Test
    fun `keytool 的候选路径按平台给（Windows 必须有 exe）`() {
        val win = keytoolCandidates("C:\\jdk17", osName = "Windows 10")
        assertTrue(
            win.any { it.name == "keytool.exe" },
            "Windows 上必须列 keytool.exe ✗✓（只写 keytool 的话 canExecute() 永远 false）：$win",
        )
        assertTrue(win.first().name == "keytool.exe", "而且要先试 .exe：$win")

        val mac = keytoolCandidates("/jdk17", osName = "Mac OS X")
        assertEquals(listOf("keytool"), mac.map { it.name }, "macOS 上就是 keytool 本身")
        val linux = keytoolCandidates("/jdk17", osName = "Linux")
        assertEquals(listOf("keytool"), linux.map { it.name }, "Linux 同上")
        assertTrue(mac.all { it.parentFile.path.endsWith("bin") }, "都要在 <java.home>/bin 下找：$mac")
    }

    /** 真机上（Windows）也得**真的**找得到并生成 ✓ —— 纯函数对了不代表路径拼对了 ✓。 */
    @Test
    fun `本机能找到 keytool（找不到就说明这台机器装的是 JRE）`() {
        val found = keytoolCandidates(System.getProperty("java.home")).firstOrNull { it.canExecute() }
        assertNotNull(
            found,
            "本机 java.home=${System.getProperty("java.home")} 下没有可执行的 keytool —— " +
                "要么是 JRE，要么候选名又漏了平台后缀 ✗",
        )
    }
}
