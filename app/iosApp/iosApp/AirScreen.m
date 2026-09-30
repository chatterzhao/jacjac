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
    /// **远端画面的尺寸**（每帧头里带着 ✓）—— 触摸归一化要用它 ✓。
    NSInteger _screenW, _screenH;
    NSUInteger _frameCount, _keepAliveCount;
    NSTimeInterval _lastAnnounceAt;
    BOOL _reconnectScheduled;
    /// **页面传下来的事件回调** ✓✓（2026-09-30 才弄明白，见下面 setProp 那段注释 ✓）。
    KuiklyRenderCallback _statusCallback;
    /// **输入/抓屏能力**这条通道（`AirScreenEvent.input` ✓）—— 2026-09-30 才接上 ✓✓。
    /// ⚠️ 不接它的后果**极其隐蔽** ✗✓：页面拿不到能力 ⇒ `screenCanCapture` 保持默认 false ✓
    /// ⇒ 正中那块「画面还没来」**被强制显示** ✓ ⇒ **画布永远进不来** ✓✓ ——
    /// 而且**跟收没收到画面毫无关系** ✗（我们收了几十帧，界面照旧 ✗）。
    /// 页面源码里那句注释写的就是这个症状 ✓：「只能看，点不动 ——」✓（截图最底下正是它 ✓）。
    KuiklyRenderCallback _inputCallback;
    /// **连接身份 ＝ 地址 ＋ 凭据** ✓✓（照 Android 的 `screenConnectionKey` ✓）。
    ///
    /// ⚠️⚠️ 为什么非有它不可 ✗✓（2026-09-30 实测撞到 ✓）：
    /// Kuikly 是**一个属性一个属性**设下来的 ✓，顺序不保证 ✗ ⇒
    /// 视图很可能在**令牌还没到**的时候就先连了一次 ✓ ——
    /// 那一连必然被拒 ✓（执行端日志：`/screen deviceId=（空） 带令牌=false 拿码=false` ✓），
    /// 而如果"连过就不再连" ✗，**后面令牌到了也不会重连** ✗ ⇒ 屏幕永远黑的 ✓。
    /// ⇒ 只比 `host:port` 是不够的 ✗（那样的 key 没变过 ✓，重连永远不触发 ✓）——
    ///   **必须把凭据也算进 key** ✓✓。
    NSString *_connectionKey;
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

#pragma mark - 触摸 → 输入注入（2026-09-30 补 ✓）

/// ⚠️⚠️ **补这个是因为界面在撒谎** ✗✓：屏幕页底下写着
/// 「点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽」✓ —— 而 iOS 这边**根本没有触摸处理** ✗，
/// 一行都没实现 ✓。**界面承诺了就得做到** ✓（这正是本仓"界面不许撒谎"那条规矩 ✓）。
///
/// 协议（与执行端 `Main.kt` 的 `when (type)` 一字不差 ✓，坐标全是 **0..1 归一化** ✓）：
///     {"type":"click",  "x":0..1, "y":0..1, "button":"left"}   ✓
///     {"type":"scroll", "x":0..1, "y":0..1, "dy":<像素比例>}    ✓
///     {"type":"move",   "x":0..1, "y":0..1}                     ✓（拖动过程，几十上百条 ✓）
///
/// ⚠️ **归一化必须相对【画面实际显示的那块矩形】** ✗✓ —— 图像是
/// `UIViewContentModeScaleAspectFit` 的 ✓ ⇒ 上下（或左右）会有**黑边** ✓；
/// 拿整个 `bounds` 去归一化的话，**点黑边也会被当成点了画面** ✗ ⇒ 坐标整体偏移 ✓。
- (CGPoint)p_normalizedFromViewPoint:(CGPoint)pt {
    if (_screenW <= 0 || _screenH <= 0 || self.bounds.size.width <= 0 || self.bounds.size.height <= 0) {
        return CGPointMake(-1, -1);
    }
    // 等比铺满后，画面在视图里占的那块矩形（与 UIImageView 的 aspectFit 一致 ✓）
    CGFloat scale = MIN(self.bounds.size.width / _screenW, self.bounds.size.height / _screenH);
    CGFloat dw = _screenW * scale, dh = _screenH * scale;
    CGFloat ox = (self.bounds.size.width - dw) / 2.0, oy = (self.bounds.size.height - dh) / 2.0;
    CGFloat nx = (pt.x - ox) / dw, ny = (pt.y - oy) / dh;
    // 落在黑边上就不发（**宁可不发，也不要在人家桌面上乱点** ✓ —— 与执行端"缺参数就丢掉"同一条规矩 ✓）
    if (nx < 0 || nx > 1 || ny < 0 || ny > 1) return CGPointMake(-1, -1);
    return CGPointMake(nx, ny);
}

- (void)p_sendControl:(NSDictionary *)dict {
    if (_ws == nil) return;
    NSData *d = [NSJSONSerialization dataWithJSONObject:dict options:0 error:NULL];
    if (d == nil) return;
    NSString *json = [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding];
    if (json.length == 0) return;
    [_ws sendMessage:[[NSURLSessionWebSocketMessage alloc] initWithString:json]
   completionHandler:^(NSError *e) {
        if (e) [self p_note:[NSString stringWithFormat:@"发控制帧失败：%@", e.localizedDescription]];
    }];
}

- (void)p_onTap:(UITapGestureRecognizer *)g {
    CGPoint n = [self p_normalizedFromViewPoint:[g locationInView:self]];
    if (n.x < 0) return;
    [self p_sendControl:@{@"type": @"click", @"x": @(n.x), @"y": @(n.y), @"button": @"left"}];
}

/// **拖动 = 滚动** ✓（dy 用位移比例 ✓，往上拖 ⇒ 内容往下走 ⇒ dy 取负 ✓）。
- (void)p_onPan:(UIPanGestureRecognizer *)g {
    if (g.state != UIGestureRecognizerStateChanged) return;
    CGPoint n = [self p_normalizedFromViewPoint:[g locationInView:self]];
    if (n.x < 0) return;
    CGPoint t = [g translationInView:self];
    [g setTranslation:CGPointZero inView:self];
    // 把"视图里的像素位移"换算成"画面的比例位移" ✓（与归一化同一套几何 ✓）
    CGFloat scale = MIN(self.bounds.size.width / MAX(_screenW, 1), self.bounds.size.height / MAX(_screenH, 1));
    if (scale <= 0) return;
    CGFloat dy = -t.y / (_screenH * scale);
    if (fabs(dy) < 0.0005) return;          // 太小就别发 ✓（几十上百条会把日志冲垮 ✓，执行端也这么想 ✓）
    [self p_sendControl:@{@"type": @"scroll", @"x": @(n.x), @"y": @(n.y), @"dy": @(dy)}];
}

/// **长按后拖 = 拖拽** ✓ —— 用长按识别器（它按住之后会继续给 `.changed` ✓，正好当拖动 ✓）。
- (void)p_onLongPressDrag:(UILongPressGestureRecognizer *)g {
    CGPoint n = [self p_normalizedFromViewPoint:[g locationInView:self]];
    if (n.x < 0) return;
    if (g.state == UIGestureRecognizerStateBegan) {
        [self p_note:@"长按 → 开始拖拽"];
    }
    if (g.state == UIGestureRecognizerStateBegan || g.state == UIGestureRecognizerStateChanged) {
        [self p_sendControl:@{@"type": @"move", @"x": @(n.x), @"y": @(n.y)}];
    }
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
    // ⚠️⚠️ **视图事件是当【属性】传下来的** ✗✓（2026-09-30 读 Android 侧才明白 ✓）——
    // 它的值是 **`KuiklyRenderCallback`（一个 block）** ✓，键名**就是事件名** ✓。
    // Android 那边一字不差 ✓：
    //     "status" -> { statusCallback = propValue as KuiklyRenderCallback; true }
    //     "input"  -> { inputCallback  = propValue as KuiklyRenderCallback; true }
    // ⇒ **必须自己接住并存起来** ✓，回调时用它 ✓。
    // 我原来一直想"把事件发上去" ✗（`sendWithEvent:` ✓，还试过 `sync:` ✓）——
    // **那条路根本不通** ✗：页面收不到 ✓，所以「画面还没来」永远不消失 ✓（实测两轮 ✓）。
    if ([propKey isEqualToString:@"status"]) {
        _statusCallback = [propValue isKindOfClass:[NSNull class]] ? nil : propValue;
        return;
    }
    if ([propKey isEqualToString:@"input"]) {
        _inputCallback = [propValue isKindOfClass:[NSNull class]] ? nil : propValue;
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

    // ★ 连接身份 ＝ 地址 ＋ 凭据 ✓（只比地址的话，令牌后到就永远不重连 ✗ —— 见 ivar 那段注释 ✓）
    NSString *key = [NSString stringWithFormat:@"%@:%ld|pin=%@|token=%@",
                     _host, (long)_port, _pin ?: @"", _token ?: @""];
    if ([key isEqualToString:_connectionKey] && _ws != nil) return;   // 已经连着同一个身份 ✓
    if (_ws != nil) {
        [self p_note:@"凭据变了 → 重连"];
        [self p_close];                                               // 换身份：断开旧的 ✓
    }
    _connectionKey = key;

    NSString *q = @"caps=jpeg&maxWidth=1280&maxFps=5&q=0.6";
    // ⚠️ **`pin` 也要带上** ✗✓（2026-09-30 补 ✓）：一次性码走的正是这条路 ✓ ——
    // 我第一版把 pin 只用在"要不要连"的判断上 ✗，URL 里漏了它 ✓
    // ⇒ 执行端那边看到的是"没令牌、也没码" ✓（实测日志 ✓）。
    NSString *url = [NSString stringWithFormat:
        @"ws://%@:%ld/screen?%@&pin=%@&deviceId=%@&token=%@",
        _host, (long)_port, q, [self p_enc:_pin], [self p_enc:_deviceId], [self p_enc:_token]];
    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/screen（凭据：%@）…", _host, (long)_port,
                                            _token.length ? @"令牌" : @"一次性码"]];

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
    NSURLSessionWebSocketTask *task = _ws;         // 记下「我这条」-- 见下面那段注释
    [task receiveMessageWithCompletionHandler:^(NSURLSessionWebSocketMessage *msg, NSError *err) {
        __strong typeof(weakSelf) self = weakSelf;   // 必须 __strong -- 只写 typeof 的话 self 仍是 weak，取成员会被编译器拦下
        if (self == nil) return;
        // 先确认回调属于「当前那条」socket（2026-09-30 实测撞到，是竞态）：
        // 换凭据时会 p_close 旧 socket 再开新的，而**旧 socket 的取消回调是异步到的** --
        // 它一到就调 p_close，而那时 _ws 已经是**新** socket 了，就把新连接也取消了。
        // 现场日志：凭据变了 -> 重连 -> 连 ...（凭据：令牌）-> **屏幕断开：cancelled**，
        // 而且 /screen attach 在服务端**一次都没出现**（连握手都没走完）。
        // 判据就是这个 task 还是不是 _ws -- 不是就直接返回，什么都别做。
        if (task != self->_ws) return;
        // ⚠️⚠️ **空消息也是"断开"** ✗✓（2026-09-30 定位 ✓）：
        // 对端**优雅关闭**时，`receiveMessage` 回的是 **`msg=nil, err=nil`** ✓（不是错误 ✗），
        // 而我原来只处理 `err != nil` ✗ ⇒ 空消息被当成"再收一次" ✓ ⇒ **死循环** ✓✓，
        // **既不断开、也不重连** ✓ —— 实测现场：执行端日志里**只有一次** `/screen attach` ✓，
        // 而应用侧**一条 "屏幕断开" 都没有** ✓，之后画面就再没动过 ✓。
        if (msg == nil && err == nil) {
            [self p_note:@"对端关闭了屏幕连接（收到空消息）"];
            [self p_close];
            [self p_scheduleReconnect];
            return;
        }
        if (err != nil) {
            [self p_note:[NSString stringWithFormat:@"屏幕断开：%@", err.localizedDescription]];
            // ⚠️ **不要把这个当"状态"报给页面** ✗✓（2026-09-30 定位到的真凶之二 ✓）：
            // 页面的 `status` 处理里，**任何一条普通状态都会把 `screenHasFrame` 打回 false** ✗
            //（`ConsolePage` 第 4993 行 ✓）⇒ 断线一报 ✓，刚显示出来的画布**立刻被收回** ✗✓
            //（实测：执行端 4 秒后 detach ✓，画面就再也没回来 ✓）。
            // ⇒ 断线只记日志 ✓，**不占用页面那条状态通道** ✓。
            [self p_close];
            [self p_scheduleReconnect];
            return;
        }
        // 诊断（临时的，定位完撤）：**每条消息都记**，证明 socket 到底有没有数据
        [self p_note:[NSString stringWithFormat:@"收到消息 type=%ld 字节=%lu",
                       (long)msg.type, (unsigned long)(msg.data.length ?: msg.string.length)]];
        if (msg.type == NSURLSessionWebSocketMessageTypeData) {
            [self p_onFrame:msg.data];
        } else if (msg.type == NSURLSessionWebSocketMessageTypeString) {
            // ⚠️⚠️ **文本帧就是"能力"那条通道** ✗✓（2026-09-30 修 ✓）：
            // 这里原来**只处理二进制** ✗ ⇒ 执行端 attach 时推的
            // `{"type":"input","click":{…},"text":{…},"screen":{…}}` ✓ **全被丢掉** ✓✓
            // ⇒ 页面以为"这机器抓不了屏" ✓ ⇒ 说明块赖着不走 ✓。
            [self p_onTextMessage:msg.string];
        }
        [self p_receiveLoop];
    }];
}

- (void)p_close {
    [_ws cancelWithCloseCode:NSURLSessionWebSocketCloseCodeNormalClosure reason:nil];
    _ws = nil;
    _connectionKey = nil;      // ⚠️ 清掉身份 ✓ —— 不然"断开之后想再连同一个人"会被 `if` 挡掉 ✓
    // 重连后**立刻**允许再播报一次 ✓（不要等下一个 2 秒窗口 ✓）。
    _lastAnnounceAt = 0;
}

#pragma mark - 能力消息（文本帧）

/// 执行端 attach 时推的能力（`{"type":"input", …}` ✓）——**原样转给页面** ✓。
///
/// ⚠️ 只做**转发** ✓，不在这里解释字段 ✗：那些键名（`click.available` / `screen.reason` …）
/// 的规矩在**共享侧**（`AirScreenEvent.input` 的注释里写得很细 ✓，还有单测钉着 ✓）。
/// 原生侧再解释一遍，等于把同一套规矩抄两处 ✓ —— 抄错了就是"界面说点不动、其实点得动" ✓。
- (void)p_onTextMessage:(NSString *)text {
    if (text.length == 0 || _inputCallback == nil) return;
    NSData *d = [text dataUsingEncoding:NSUTF8StringEncoding];
    id obj = d ? [NSJSONSerialization JSONObjectWithData:d options:0 error:NULL] : nil;
    if (![obj isKindOfClass:[NSDictionary class]]) return;
    NSDictionary *dict = obj;
    if (![@"input" isEqualToString:dict[@"type"] ?: @""]) return;
    [self p_note:@"收到能力（input）"];
    KuiklyRenderCallback cb = _inputCallback;
    dispatch_block_t fire = ^{ cb(dict); };
    // 与 status 同一条规矩：**必须发在 Kuikly 的 context 线程上** ✓。
    [KuiklyRenderThreadManager performOnContextQueueWithTask:fire delay:0];
}

#pragma mark - 帧解析（格式与 `ScreenStreamer.pack` 一字不差 ✓）

- (void)p_onFrame:(NSData *)data {
    [self p_note:[NSString stringWithFormat:@"解帧：收到 %lu 字节", (unsigned long)data.length]];
    if (data.length < 4) { [self p_note:@"解帧失败：不足 4 字节"]; return; }
    const uint8_t *b = data.bytes;
    // ⚠️ **大端** ✓（服务端是 `ByteBuffer.putInt` ✓，默认大端 ✓）
    uint32_t headLen = ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | b[3];
    if (data.length < 4 + headLen) { [self p_note:[NSString stringWithFormat:@"解帧失败：头长 %u 超出", headLen]]; return; }
    NSData *headData = [data subdataWithRange:NSMakeRange(4, headLen)];
    id obj = [NSJSONSerialization JSONObjectWithData:headData options:0 error:NULL];
    if (![obj isKindOfClass:[NSDictionary class]]) return;
    NSDictionary *head = obj;
    NSArray *tiles = head[@"tiles"];
    if (![tiles isKindOfClass:[NSArray class]]) return;

    // ★ **0 块 = 心跳，不是坏帧** ✓（见头文件那段 ✓）。数一下就走 ✓，别断连接 ✗。
    [self p_note:[NSString stringWithFormat:@"解帧 OK：full=%@ %@x%@ 块数=%lu",
                   head[@"full"], head[@"width"], head[@"height"], (unsigned long)tiles.count]];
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
    _screenW = w; _screenH = h;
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
        // ⚠️⚠️ **必须把"第一帧到了"这件事报回 Kuikly** ✗✓（2026-09-30 补，这是屏幕一片黑的真因 ✓✓）
        //
        // 页面上「说明块」和「画面视图」是**二选一**的 ✓
        //（`ConsolePage` 里那个 `vif({ !ctx.screenHasFrame })` ✓ —— 原生 View 会盖住 Kuikly ✓），
        // 而**切过去的那条信号**就是 `AirScreenEvent.FRAME_ARRIVED` ✓：
        //     const val FRAME_ARRIVED = "画面已到"    // 原来是 "\u0001第一帧"，控制符过不了 JSON，已改
        // Android 侧收到首帧就 `notifyStatus(FRAME_ARRIVED)` ✓；
        // 我这边**一个事件都没发** ✗ ⇒ 页面一直停在"画面还没来" ✓ ⇒ **画面永远是黑的** ✗✓
        //（实测：执行端明明推了 20 帧 ✓，界面上却写着"一帧都没送过来" ✓）。
        // ⚠️⚠️ **不能"只发一次"** ✗✓（2026-09-30 定位 ✓✓，这就是画面回不来的根因 ✓）：
        // 页面每次**画布进树**都会跑 `ref { awaitFirstFrame() }` ✓ ⇒ `screenHasFrame = false` ✓；
        // 而**画布进树正是这条标志造成的** ✗ ⇒ 一次性的播报必然被自己抵消 ✓：
        //     播报 ⇒ 画布进树 ⇒ ref 清标志 ⇒ 等够时间 ⇒ 说明块回来 ⇒ **再没人点亮它** ✗✗
        //（实测顶栏一直挂着"画面还没来" ✓）。
        // ⇒ 改成**持续维持** ✓：只要帧还在流，就**定期重播** ✓（`if` 那支不碰 `screenNote` ✓，
        //   所以重播**不会**打扰界面上的提示文字 ✓✓）。间隔 2 秒：够快兜住那次清零 ✓，又不刷屏 ✓。
        NSTimeInterval now = CACurrentMediaTime();
        if (now - self->_lastAnnounceAt > 2.0) {
            self->_lastAnnounceAt = now;
            // ⚠️ 这里**必须与 Kotlin 的 `AirScreenEvent.FRAME_ARRIVED` 一字不差** ✓。
            // 曾经写成 `%C` 拼一个控制符 ✗ —— 那个控制符**过不了 JSON** ✗ ⇒
            // 页面上的精确比较永远不成立 ✓（实测：反而把"第一帧"三个字显示到了顶栏 ✓）。
            [self p_fireStatus:@"画面已到"];
        }
    });
}

/// **意外断开后自己重连** ✓（与终端那条 `autoReconnect` 同样的做法 ✓）。
///
/// ⚠️ 为什么必须有 ✗✓：执行端那边**会在几秒后主动 detach** ✓
///（实测两次都是 `20 帧 / 4.2 秒` 后 `/screen detach` ✓）。
/// 没有自动重连的话，画布就**停在最后一帧或者干脆空着** ✗✓（正是用户报的第 7 条 ✓）。
- (void)p_scheduleReconnect {
    if (_reconnectScheduled) return;
    _reconnectScheduled = YES;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(1.5 * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;   // 必须 __strong（只写 typeof 的话 self 仍是 weak）
        if (self == nil) return;
        self->_reconnectScheduled = NO;
        [self p_maybeConnect];
    });
}

/// 回传事件给 Kuikly ✓（页面用 `AirScreenEvent.status` 收 ✓）。
/// ⚠️ **必须发在 Kuikly 的 context 线程上** ✗✓ —— 主线程、后台线程都不行 ✓
///（理由与 `AirTerminal` 那处一字不差 ✓，见那边的长注释 ✓）。
- (void)p_fireStatus:(NSString *)text {
    // 用**页面传下来的那个回调** ✓（不是"发事件" ✗ —— 见 setProp 那段 ✓）。
    KuiklyRenderCallback cb = _statusCallback;
    if (cb == nil) return;
    dispatch_block_t fire = ^{
        // ⚠️ 参数必须是 **JSON 能表达的东西** ✓（Kuikly 的事件通道按 JSON 解析 ✓，传字典 ✓）。
        cb(@{@"text": text ?: @""});
    };
    // ⚠️ 必须发在 **Kuikly 的 context 线程**上 ✗✓（主线程和后台线程都不行 ✓）。
    [KuiklyRenderThreadManager performOnContextQueueWithTask:fire delay:0];
}

/// 视图内可见的诊断 ✓（屏幕上就能看出卡在哪一步 ✓ —— 上一轮靠它才定位到 frame 的问题 ✓）。
- (void)p_note:(NSString *)line {
    NSLog(@"[AirScreen] %@ (已收帧 %lu / 心跳 %lu)", line, (unsigned long)_frameCount, (unsigned long)_keepAliveCount);
}

@end
