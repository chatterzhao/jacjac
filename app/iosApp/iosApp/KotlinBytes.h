#import <Foundation/Foundation.h>
@import Shared;

NS_ASSUME_NONNULL_BEGIN

/**
 * `NSData` ⇄ Kotlin `ByteArray` 的互操作 —— **只此一份** ✓。
 *
 * ## 为什么单独拎出来
 *
 * 这是 **KMP 的标准动作** ✓（Kotlin/Native 把 `ByteArray` 映射成 `KotlinByteArray` ✓，
 * 两边都得逐字节拷 ✓），**不是业务逻辑** ✓ ——
 * 所以它既**不该写进某个视图**（那会让视图变成"什么都干"的地方 ✗），
 * 也**不该在两处各抄一遍** ✗（本仓的架构规矩：能共用的一律共用 ✓）。
 *
 * ⚠️ 构造是**类方法** `+arrayWithSize:` ✗✓ —— 不是 `alloc/initWithSize:` ✓
 *（后者头文件里标着 `unavailable` ✓，实测报 `'alloc' is unavailable` ✓）。
 */
NSData *ACDataFromKotlinBytes(SharedKotlinByteArray *bytes);
SharedKotlinByteArray *ACKotlinBytesFromData(NSData *data);

NS_ASSUME_NONNULL_END
