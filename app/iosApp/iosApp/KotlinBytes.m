#import "KotlinBytes.h"

NSData *ACDataFromKotlinBytes(SharedKotlinByteArray *bytes) {
    if (bytes == nil) return [NSData data];
    NSInteger n = bytes.size;
    NSMutableData *d = [NSMutableData dataWithLength:(NSUInteger)n];
    uint8_t *b = d.mutableBytes;
    for (NSInteger i = 0; i < n; i++) b[i] = (uint8_t)[bytes getIndex:(int32_t)i];
    return d;
}

SharedKotlinByteArray *ACKotlinBytesFromData(NSData *data) {
    SharedKotlinByteArray *arr = [SharedKotlinByteArray arrayWithSize:(int32_t)data.length];
    const uint8_t *b = data.bytes;
    for (int32_t i = 0; i < (int32_t)data.length; i++) [arr setIndex:i value:(int8_t)b[i]];
    return arr;
}
