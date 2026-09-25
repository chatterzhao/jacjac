package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.MacHostInput
import kotlin.test.Test

/**
 * **"能力位会不会说谎"的真机探针** ✓✓（2026-09-25 加）。
 *
 * 背景 ✓：实测过 `available=true` 而事件纹丝不动 ✗（判据是 TextEdit 滚动条那个数字 ✓）。
 * 现在加了**注入自检** ✓（真投一个 mouseMoved 到 +1 像素、再读回来 ✓）——
 * 这个探针就是把自检的结果打出来 ✓，看它和"事件到底生不生效"**对不对得上** ✓✓。
 *
 * 判据 ✓：自检说 false，而滚动条确实不动 → **对得上，修好了** ✓；
 * 自检说 true，而事件仍不动 → 自检本身不靠谱 ✗（那就得换办法 ✓）。
 */
class InjectionSelfCheckProbeTest {

    @Test
    fun `打印注入自检的结果与能力位`() {
        val input = MacHostInput()
        println("[selfcheck] injectionVerified = ${input.injectionVerified}")
        val c = input.click
        println("[selfcheck] click.available = ${c.available}  reason = ${c.reason}")
        val t = input.text
        println("[selfcheck] text.available = ${t.available}  reason = ${t.reason}")
    }
}
