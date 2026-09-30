package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 上传文件名的清洗。
 *
 * 判据盯着**两种会让事悄悄变坏的东西** ✗：路径穿越（写到别处去了 ✗）与
 * 会让文件系统直接失败的名字 ✗。
 */
class UploadNamesTest {

    @Test
    fun `路径部分被丢掉，只留文件名`() {
        assertEquals("photo.jpg", UploadNames.safeName("../../etc/photo.jpg"))
        assertEquals("photo.jpg", UploadNames.safeName("/sdcard/DCIM/photo.jpg"))
        assertEquals("photo.jpg", UploadNames.safeName("""C:\Users\x\photo.jpg"""))
    }

    @Test
    fun `穿越用的点点被清掉`() {
        val n = UploadNames.safeName("..")
        assertFalse(n.contains(".."), "结果里不该还有 .. ✗（实际 $n）")
        assertTrue(n.isNotBlank())
    }

    @Test
    fun `危险字符换成下划线，正常名字不动`() {
        assertEquals("my_file.txt", UploadNames.safeName("my:file.txt"))
        assertEquals("a b-c_d(1).tar.gz", UploadNames.safeName("a b-c_d(1).tar.gz"))
    }

    @Test
    fun `空名字给默认值（不能让Server服务端拿到空路径）`() {
        assertEquals("upload.bin", UploadNames.safeName(""))
        assertEquals("upload.bin", UploadNames.safeName("   "))
        assertEquals("upload.bin", UploadNames.safeName("..."))
    }

    @Test
    fun `超长名字被截断，但扩展名留着`() {
        val long = "x".repeat(300) + ".zip"
        val n = UploadNames.safeName(long)
        assertTrue(n.length <= 120, "该截短（实际 ${n.length}）")
        assertTrue(n.endsWith(".zip"), "扩展名要留着：$n")
    }
}
