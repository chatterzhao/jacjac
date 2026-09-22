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
}
