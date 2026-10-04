package dev.aircontrol.daemon.input

// ⚠️ **从 `MacHostInput.kt` 的 `companion object` 里搬出来的** ✗✓。
//
// ★ 为什么搬它 ✗✓：它在 `companion object` 里 ✓ ⇒
//   ★【实例方法里可以裸名调用 ✗，而【顶层扩展函数里不行】✗✓】——
//   因为搬出去之后【伴生对象的作用域就没了】✓。
//   ⇒ ★ 放到【顶层】✗ ⇒ 那些裸调在【同包】就能解析 ✓✓
//   ⇒ ★ 于是 `post` ／ `postMouse` ／ `tap` ／ `scroll`（142 行 ✓）跟着解锁 ✓


/**
 * 归一化坐标 → 屏幕点。**纯函数，单独测**。
 *
 * 这里最容易出的错是**边界**：Client客户端在屏幕最右边点一下，
 * 归一化值可能是 `1.0`，乘上宽度得到 `w` —— 那是屏幕**外面**一像素，
 * 点不到任何东西。所以右/下边界要夹到 `w-1` / `h-1`。
 *
 * 越界一律夹住**不抛**：Client客户端有点小偏差（甚至手滑传个 1.2）
 * 不该让整条连接出错，顶多点到边缘。
 */
fun mapNormalized(nx: Double, ny: Double, width: Int, height: Int): Pair<Double, Double> {
    val x = (nx.coerceIn(0.0, 1.0) * width).coerceIn(0.0, (width - 1).toDouble())
    val y = (ny.coerceIn(0.0, 1.0) * height).coerceIn(0.0, (height - 1).toDouble())
    return x to y
}
