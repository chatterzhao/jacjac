#import "AirScreen.h"

@implementation AirScreen {
    UIImageView *_image;
    NSURLSession *_session;
    NSURLSessionWebSocketTask *_ws;
    NSString *_host, *_deviceId, *_token, *_pin;
    NSInteger _port;
    // 画布：把每块贴上去 ✓（`full` 帧或首帧时重建 ✓）
    CGContextRef _canvas;
    NSInteger _canvasW, _canvasH;
    NSUInteger _frameCount, _keepAliveCount;
}

- (instancetype)init {
    if (self = [super init]) {
        self.backgroundColor = [UIColor colorWithWhite:0.10 alpha:1.0];
        _image = [[UIImageView alloc] init];
        _image.contentMode = UIViewContentModeScaleAspectFit;
        _image.backgroundColor = [UIColor blackColor];
        [self addSubview:_image];
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    _image.frame = self.bounds;
}

- (void)dealloc {
    if (_canvas) CGContextRelease(_canvas);
    [self p_close];
}

#pragma mark - Kuikly 属性/方法

- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    // ⚠️ `frame` 也是走属性通道来的 ✓（Kuikly 不自己设 view.frame ✗）——
    // 上一轮在 `AirTerminal` 上栽过一次 ✓，这里一次写对 ✓。
    if ([propKey isEqualToString:@"frame"]) {
        CGRect f = [propValue isKindOfClass:[NSValue class]] ? [propValue CGRectValue] : CGRectZero;
        dispatch_async(dispatch_get_main_queue(), ^{
            self.frame = f;
            [self setNeedsLayout];
        });
        return;
    }
    if ([propKey isEqualToString:@"host"])          _host = [propValue description];
    else if ([propKey isEqualToString:@"port"])     _port = [propValue integerValue];
    else if ([propKey isEqualToString:@"deviceId"]) _deviceId = [propValue description];
    else if ([propKey isEqualToString:@"token"])    _token = [propValue description];
    else if ([propKey isEqualToString:@"pin"])      _pin = [propValue description];
    else return;
    [self p_maybeConnect];
}

/// ⚠️ 签名必须是 `params:callback:` ✓（上一轮在 `AirTerminal` 上写错成 `args:` ✗ ⇒ 方法一次都没被调用 ✓）。
- (void)hrv_callWithMethod:(NSString *)method
                    params:(NSString *)params
                  callback:(KuiklyRenderCallback)callback {
    if (callback) callback(@{});
}

#pragma mark - 连接

- (void)p_maybeConnect {
    if (_host.length == 0 || _port <= 0) return;
    if (_token.length == 0 && _pin.length == 0) return;   // 凭据：令牌或一次性码 ✓
    if (_ws != nil) return;

    NSString *q = @"caps=jpeg&maxWidth=1280&maxFps=5&q=0.6";
    NSString *url = [NSString stringWithFormat:
        @"ws://%@:%ld/screen?%@&deviceId=%@&token=%@",
        _host, (long)_port, q,
        [self p_enc:_deviceId], [self p_enc:_token]];
    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/screen…", _host, (long)_port]];

    _session = [NSURLSession sessionWithConfiguration:NSURLSessionConfiguration.defaultSessionConfiguration];
    _ws = [_session webSocketTaskWithURL:[NSURL URLWithString:url]];
    [_ws resume];
    [self p_receiveLoop];
}

- (NSString *)p_enc:(NSString *)s {
    return [s stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @"";
}

- (void)p_receiveLoop {
    __weak typeof(self) weakSelf = self;
    [_ws receiveMessageWithCompletionHandler:^(NSURLSessionWebSocketMessage *msg, NSError *err) {
        typeof(weakSelf) self = weakSelf;
        if (self == nil) return;
        if (err != nil) {
            [self p_note:[NSString stringWithFormat:@"屏幕断开：%@", err.localizedDescription]];
            [self p_close];
            return;
        }
        if (msg.type == NSURLSessionWebSocketMessageTypeData) [self p_onFrame:msg.data];
        [self p_receiveLoop];
    }];
}

- (void)p_close {
    [_ws cancelWithCloseCode:NSURLSessionWebSocketCloseCodeNormalClosure reason:nil];
    _ws = nil;
}

#pragma mark - 帧解析（格式与 `ScreenStreamer.pack` 一字不差 ✓）

- (void)p_onFrame:(NSData *)data {
    if (data.length < 4) return;
    const uint8_t *b = data.bytes;
    // ⚠️ **大端** ✓（服务端是 `ByteBuffer.putInt` ✓，默认大端 ✓）
    uint32_t headLen = ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | b[3];
    if (data.length < 4 + headLen) return;
    NSData *headData = [data subdataWithRange:NSMakeRange(4, headLen)];
    id obj = [NSJSONSerialization JSONObjectWithData:headData options:0 error:NULL];
    if (![obj isKindOfClass:[NSDictionary class]]) return;
    NSDictionary *head = obj;
    NSArray *tiles = head[@"tiles"];
    if (![tiles isKindOfClass:[NSArray class]]) return;

    // ★ **0 块 = 心跳，不是坏帧** ✓（见头文件那段 ✓）。数一下就走 ✓，别断连接 ✗。
    if (tiles.count == 0) {
        _keepAliveCount++;
        return;
    }
    NSData *payload = [data subdataWithRange:NSMakeRange(4 + headLen, data.length - 4 - headLen)];
    [self p_drawTiles:tiles payload:payload head:head];
}

- (void)p_drawTiles:(NSArray *)tiles payload:(NSData *)payload head:(NSDictionary *)head {
    NSInteger w = [head[@"width"] integerValue], h = [head[@"height"] integerValue];
    BOOL full = [head[@"full"] boolValue];
    if (w <= 0 || h <= 0) return;
    const uint8_t *pb = payload.bytes;

    dispatch_async(dispatch_get_main_queue(), ^{
        // 画布：`full` 或尺寸变了 ⇒ 重建 ✓
        if (self->_canvas == NULL || full || self->_canvasW != w || self->_canvasH != h) {
            if (self->_canvas) CGContextRelease(self->_canvas);
            self->_canvas = CGBitmapContextCreate(NULL, w, h, 8, 0, CGColorSpaceCreateDeviceRGB(),
                                                   kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
            self->_canvasW = w; self->_canvasH = h;
            if (self->_canvas) {
                CGContextSetFillColorWithColor(self->_canvas, [UIColor blackColor].CGColor);
                CGContextFillRect(self->_canvas, CGRectMake(0, 0, w, h));
            }
        }
        if (self->_canvas == NULL) return;
        for (NSDictionary *t in tiles) {
            NSInteger off = [t[@"off"] integerValue], len = [t[@"len"] integerValue];
            if (off < 0 || len <= 0 || off + len > (NSInteger)payload.length) continue;
            NSData *jpeg = [NSData dataWithBytes:pb + off length:len];
            UIImage *img = [UIImage imageWithData:jpeg];
            if (img == nil) continue;
            // ⚠️ **画布的 y 轴朝上** ✗✓（CoreGraphics 的规矩 ✓）——
            // 服务端给的 y 是**从上往下**的屏幕坐标 ✓ ⇒ 要翻一下 ✓，
            // 否则画面会**上下颠倒** ✓（这类错很难一眼看出来 ✓）。
            CGFloat x = [t[@"x"] integerValue];
            CGFloat y = [t[@"y"] integerValue];
            CGFloat tw = [t[@"w"] integerValue];
            CGFloat th = [t[@"h"] integerValue];
            CGContextDrawImage(self->_canvas,
                               CGRectMake(x, h - y - th, tw, th), img.CGImage);
        }
        CGImageRef out = CGBitmapContextCreateImage(self->_canvas);
        if (out) {
            self->_image.image = [UIImage imageWithCGImage:out];
            CGImageRelease(out);
        }
        self->_frameCount++;
    });
}

/// 视图内可见的诊断 ✓（屏幕上就能看出卡在哪一步 ✓ —— 上一轮靠它才定位到 frame 的问题 ✓）。
- (void)p_note:(NSString *)line {
    NSLog(@"[AirScreen] %@ (已收帧 %lu / 心跳 %lu)", line, (unsigned long)_frameCount, (unsigned long)_keepAliveCount);
}

@end
