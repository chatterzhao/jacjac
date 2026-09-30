#import "AirTerminal.h"

/// ANSI 转义序列：CSI（`ESC [ … 字母`）、OSC（`ESC ] … BEL`）、以及两字节的 ESC x。
/// ⚠️ **这一版只做"剥掉"** ✗✓ —— 真终端要把它们**当指令执行**（颜色/定位/备用屏）✓，
///    那是下一步 ✓。剥掉至少让文字是干净的 ✓，而不是满屏 `[0m` ✓。
static NSString *StripANSI(NSString *s) {
    if (s.length == 0) return s;
    NSMutableString *out = [NSMutableString stringWithCapacity:s.length];
    NSUInteger i = 0, n = s.length;
    while (i < n) {
        unichar c = [s characterAtIndex:i];
        if (c == 0x1B) {                       // ESC
            if (i + 1 < n) {
                unichar d = [s characterAtIndex:i + 1];
                if (d == '[') {                // CSI：吃到字母/@ 结束
                    NSUInteger j = i + 2;
                    while (j < n) {
                        unichar e = [s characterAtIndex:j];
                        if ((e >= 'A' && e <= 'Z') || (e >= 'a' && e <= 'z') || e == '@') { j++; break; }
                        j++;
                    }
                    i = j; continue;
                }
                if (d == ']') {                // OSC：吃到 BEL 或 ST
                    NSUInteger j = i + 2;
                    while (j < n) {
                        unichar e = [s characterAtIndex:j];
                        if (e == 0x07) { j++; break; }
                        if (e == 0x1B && j + 1 < n && [s characterAtIndex:j + 1] == '\\') { j += 2; break; }
                        j++;
                    }
                    i = j; continue;
                }
            }
            i += 2; continue;                  // 其它两字节转义
        }
        if (c == '\r') { [out appendString:@"\n"]; i++; continue; }   // 终端里的 CR 当换行 ✓（这版不做光标归位 ✗）
        [out appendFormat:@"%C", c];
        i++;
    }
    return out;
}

@implementation AirTerminal {
    UITextView *_text;
    NSURLSession *_session;
    NSURLSessionWebSocketTask *_ws;
    NSString *_host, *_deviceId, *_token, *_pin;
    NSInteger _port;
    BOOL _wantConnectedOnce;
}

- (instancetype)init {
    if (self = [super init]) {
        self.backgroundColor = [UIColor colorWithWhite:0.06 alpha:1.0];
        _text = [[UITextView alloc] init];
        _text.editable = NO;
        _text.selectable = YES;                 // 允许选中复制 ✓（编辑走 UIKeyInput ✓，不走它 ✓）
        _text.backgroundColor = [UIColor clearColor];
        _text.textColor = [UIColor colorWithWhite:0.88 alpha:1.0];
        _text.font = [UIFont monospacedSystemFontOfSize:11 weight:UIFontWeightRegular];
        _text.textContainerInset = UIEdgeInsetsMake(6, 6, 6, 6);
        [self addSubview:_text];
        UITapGestureRecognizer *tap = [[UITapGestureRecognizer alloc] initWithTarget:self action:@selector(p_focus)];
        [self addGestureRecognizer:tap];
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    _text.frame = self.bounds;
    // ⚠️ 临时诊断（2026-09-30 ✓）：终端一直"看不见"✗，得先确认它到底有没有尺寸 ✓。
    // 用 NSLog 走系统日志 ✓（模拟器里 `simctl spawn … log show` 能捞到 ✓）。
    NSLog(@"[AirTerminal] layoutSubviews self=%@ text=%@ hidden=%d alpha=%.2f super=%@",
          NSStringFromCGRect(self.frame), NSStringFromCGRect(_text.frame),
          (int)self.hidden, self.alpha, NSStringFromClass(self.superview.class));
}

#pragma mark - 键盘（这条是 iOS 的正道 ✓：视图自己实现 UIKeyInput ✓）

- (BOOL)canBecomeFirstResponder { return YES; }
- (BOOL)hasText { return YES; }        // ⚠️ 恒 YES：否则退格键不出现 ✗（iOS 的规矩 ✓）
- (void)insertText:(NSString *)text { [self p_sendString:text]; }
- (void)deleteBackward { [self p_sendBytes:(const uint8_t[]){0x7F} length:1]; }

- (void)p_focus { [self becomeFirstResponder]; }

/// ⚠️ **签名必须是 `params:` ＋ `callback:`** ✗✓（2026-09-30 修 ✓）——
/// 我原来写的是 `args:` ✗，那是个**不存在**的签名 ✓ ⇒ **方法根本不会被调用** ✓
///（也就是"按键按了没反应" ✓）。正确的是协议里这条 ✓：
///     - (void)hrv_callWithMethod:(NSString *)method params:(NSString *)params callback:(KuiklyRenderCallback)callback;
/// 其中 `params` 是 **JSON 字符串** ✓（不是字典 ✗）。
- (void)hrv_callWithMethod:(NSString *)method
                    params:(NSString *)params
                  callback:(KuiklyRenderCallback)callback {
    NSDictionary *arg = nil;
    if ([params isKindOfClass:[NSString class]] && params.length) {
        NSData *d = [params dataUsingEncoding:NSUTF8StringEncoding];
        id obj = d ? [NSJSONSerialization JSONObjectWithData:d options:0 error:NULL] : nil;
        if ([obj isKindOfClass:[NSDictionary class]]) arg = obj;
    }
    NSString *name = arg[@"name"];
    if ([method isEqualToString:@"showKeyboard"]) {
        dispatch_async(dispatch_get_main_queue(), ^{ [self becomeFirstResponder]; });
    } else if ([method isEqualToString:@"key"]) {
        [self p_sendKeyNamed:name];
    } else if ([method isEqualToString:@"enterCopyMode"]) {
        // tmux 的 copy-mode 入口：Ctrl-B 然后 `[` ✓（与 Android 版同一个做法 ✓）
        const uint8_t seq[] = {0x02, '['};
        [self p_sendBytes:seq length:sizeof(seq)];
    } else if ([method isEqualToString:@"modifier"]) {
        // ⚠️ **粘滞修饰键这一版没做** ✗ —— 如实回一句状态，别让页面以为生效了 ✓。
        [self p_status:[NSString stringWithFormat:@"iOS 版暂不支持粘滞修饰键（%@）", name ?: @""]];
    }
    if (callback) callback(@{});
}

- (void)p_sendKeyNamed:(NSString *)name {
    // 软键盘打不出来的键 ✓（与 Android 版的键名对齐 ✓）
    static NSDictionary<NSString *, NSData *> *map;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        map = @{
            @"esc":   [NSData dataWithBytes:(const uint8_t[]){0x1B} length:1],
            @"tab":   [NSData dataWithBytes:(const uint8_t[]){0x09} length:1],
            @"enter": [NSData dataWithBytes:(const uint8_t[]){0x0D} length:1],
            @"up":    [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'A'} length:3],
            @"down":  [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'B'} length:3],
            @"right": [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'C'} length:3],
            @"left":  [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'D'} length:3],
            @"ctrlc": [NSData dataWithBytes:(const uint8_t[]){0x03} length:1],
        };
    });
    NSData *bytes = map[name.lowercaseString];
    if (bytes) {
        [_ws sendMessage:[[NSURLSessionWebSocketMessage alloc] initWithData:bytes]
       completionHandler:^(NSError *e) { if (e) [self p_status:[NSString stringWithFormat:@"发键失败：%@", e.localizedDescription]]; }];
    } else {
        [self p_status:[NSString stringWithFormat:@"iOS 版还不认识这个键：%@", name ?: @""]];
    }
}

- (void)p_sendString:(NSString *)s {
    NSData *d = [s dataUsingEncoding:NSUTF8StringEncoding];
    if (d.length) [self p_sendBytes:d.bytes length:d.length];
}

- (void)p_sendBytes:(const uint8_t *)bytes length:(NSUInteger)len {
    if (_ws == nil) return;
    NSData *d = [NSData dataWithBytes:bytes length:len];
    [_ws sendMessage:[[NSURLSessionWebSocketMessage alloc] initWithData:d]
   completionHandler:^(NSError *e) { if (e) [self p_status:[NSString stringWithFormat:@"发送失败：%@", e.localizedDescription]]; }];
}

#pragma mark - 属性（连哪台机器）

- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    // ⚠️⚠️ **`frame` 也是从这条属性通道来的** ✗✓（2026-09-30 查了一整轮才明白 ✓）：
    // Kuikly **不自己设 `view.frame`** ✗ —— 它的 `KuiklyRenderLayerHandler` 里是这么干的 ✓：
    //     - (void)setRenderViewFrameWithTag:(NSNumber *)tag frame:(CGRect)frame {
    //         [viewHandler hrv_setPropWithKey:@"frame" propValue:@(frame)];   // ← 当属性发!
    //     }
    // ⇒ **视图得自己接** ✓，而且值是 **`NSValue` 包着的 `CGRect`** ✓（要 `CGRectValue` ✓）。
    // 我原来只认 host/port/… 就把其它一律 `return` 掉了 ✗ ⇒ frame 永远是零 ✓✓
    //（现场证据：`NSLog` 打出 `self={{0, 0}, {0, 0}}` ✓）。
    if ([propKey isEqualToString:@"frame"]) {
        CGRect f = [propValue isKindOfClass:[NSValue class]] ? [propValue CGRectValue] : CGRectZero;
        dispatch_async(dispatch_get_main_queue(), ^{
            self.frame = f;
            [self setNeedsLayout];
        });
        return;
    }
    if ([propKey isEqualToString:@"host"])        _host = [propValue description];
    else if ([propKey isEqualToString:@"port"])   _port = [propValue integerValue];
    else if ([propKey isEqualToString:@"deviceId"]) _deviceId = [propValue description];
    else if ([propKey isEqualToString:@"token"])  _token = [propValue description];
    else if ([propKey isEqualToString:@"pin"])    _pin = [propValue description];
    else return;
    [self p_maybeConnect];
}

- (void)p_maybeConnect {
    if (_host.length == 0 || _port <= 0) return;
    // 凭据：**令牌或一次性码**，有一个就行 ✓（与 Android 版同一条规矩 ✓ ——
    // 只认 pin 的话，配对过的机器重连（pin 为空）会永远连不上 ✗，那边实测踩过 ✓）。
    if (_token.length == 0 && _pin.length == 0) return;
    if (_ws != nil) return;                     // 已经连了就别重复开 ✗（Kuikly 会反复设 prop ✓）

    NSString *url = [NSString stringWithFormat:
        @"ws://%@:%ld/term?pin=%@&cols=80&rows=24&deviceId=%@&token=%@",
        _host, (long)_port,
        [_pin stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @"",
        [_deviceId stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @"",
        [_token stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @""];
    [self p_status:[NSString stringWithFormat:@"正在连终端 %@:%ld…", _host, (long)_port]];
    [self p_note:[NSString stringWithFormat:@"开始连 %@:%ld…", _host, (long)_port]];

    _session = [NSURLSession sessionWithConfiguration:NSURLSessionConfiguration.defaultSessionConfiguration];
    _ws = [_session webSocketTaskWithURL:[NSURL URLWithString:url]];
    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/term（凭据：%@）…", _host, (long)_port,
                                            _token.length ? @"令牌" : @"一次性码"]];
    [_ws resume];
    [self p_receiveLoop];
    // ⚠️ 连接是否成功，靠**收到的第一帧**来判断 ✓ —— `resume` 不告诉你握手成没成 ✗
    //（Android 版那边也是这个结论 ✓）。
}

- (void)p_receiveLoop {
    __weak typeof(self) weakSelf = self;
    NSURLSessionWebSocketTask *task = _ws;   // 同 AirScreen：回调要先认领「这是我这条」
    [task receiveMessageWithCompletionHandler:^(NSURLSessionWebSocketMessage *msg, NSError *err) {
        __strong typeof(weakSelf) self = weakSelf;
        if (self == nil) return;
        // 换了 socket 之后，**旧 socket 的取消回调**会异步到 --
        // 不认领就会把新连接一起关掉（AirScreen 上实测撞到过，那边注释更详细）。
        if (task != self->_ws) return;
        if (err != nil) {
            [self p_note:[NSString stringWithFormat:@"socket 出错：%@", err.localizedDescription]];
            [self p_status:[NSString stringWithFormat:@"终端断开：%@", err.localizedDescription]];
            [self p_closeSocket];
            return;
        }
        NSString *text = nil;
        if (msg.type == NSURLSessionWebSocketMessageTypeData) {
            text = [[NSString alloc] initWithData:msg.data encoding:NSUTF8StringEncoding];
            if (text == nil) text = [[NSString alloc] initWithData:msg.data encoding:NSISOLatin1StringEncoding];
        } else {
            text = msg.string;
        }
        [self p_note:[NSString stringWithFormat:@"收到一帧 %lu 字节", (unsigned long)text.length]];
        if (text.length) [self p_append:text];
        [self p_receiveLoop];                   // 递归收下一帧 ✓
    }];
}

- (void)p_append:(NSString *)text {
    dispatch_async(dispatch_get_main_queue(), ^{
        if (!self->_wantConnectedOnce) {
            self->_wantConnectedOnce = YES;
            [self p_status:@"终端已连接"];
        }
        NSString *clean = StripANSI(text);
        if (clean.length == 0) return;
        self->_text.text = [self->_text.text stringByAppendingString:clean];
        // 只留最后 20000 字 ✓ —— 手机上没人往回翻两万字 ✓，留住只会吃内存 ✓。
        if (self->_text.text.length > 20000) {
            self->_text.text = [self->_text.text substringFromIndex:self->_text.text.length - 20000];
        }
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}

/// **把一句话写进终端自己的文本里** ✓（不只是回传事件 ✓）——
/// 为什么要这样 ✗✓：事件回传是给**页面**的 ✓，而"连接卡在哪一步"这类问题
/// **必须能直接看见** ✓（2026-09-30：终端区一直是空的 ✗，看不出是没连上还是没收到 ✓）。
- (void)p_note:(NSString *)line {
    dispatch_async(dispatch_get_main_queue(), ^{
        self->_text.text = [self->_text.text stringByAppendingFormat:@"\n[aircontrol] %@\n", line];
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}

- (void)p_closeSocket {
    [_ws cancelWithCloseCode:NSURLSessionWebSocketCloseCodeNormalClosure reason:nil];
    _ws = nil;
    _wantConnectedOnce = NO;
}

- (void)p_status:(NSString *)text {
    // 事件回传给 Kuikly ✓（页面用 `AirTerminalEvent.status` 收 ✓）。
    //
    // ⚠️⚠️ **必须发在 Kuikly 的 context 线程上** ✗✓（2026-09-30 惨痛教训 ✓）：
    // iOS 的断言要求 `currentThread == gContextThread` ✓ ——
    // **既不是主线程、也不是随便哪条后台线程** ✗✗（切主队列试过，照崩 ✓）。
    // ⇒ 用 Kuikly 自己的 `performOnContextQueueWithTask:` ✓（它在公共头里 ✓，
    //   `@import OpenKuiklyIOSRender;` 之后就能直接用 ✓）。
    //
    // ⚠️ 注意**两套队列别搞混** ✗✓：
    //   · **UI 操作**（改 `_text` ✓）要在**主线程** ✓（UIKit 的规矩 ✓）；
    //   · **回传 Kuikly 事件**要在它的 **context 线程** ✓。
    dispatch_block_t fire = ^{
        // 试过带 sync:YES 的那个口 -- 对"画面还没来"**没有效果**，已撤回（不留没验过的改动）。
        [self.hr_rootView sendWithEvent:@"status" data:@{@"text": text ?: @""}];
    };
    [KuiklyRenderThreadManager performOnContextQueueWithTask:fire delay:0];
}

- (void)dealloc { [self p_closeSocket]; }

@end
