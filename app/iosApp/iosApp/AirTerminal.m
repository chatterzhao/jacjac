#import "AirTerminal.h"
#import "KotlinBytes.h"

/// ANSI 转义序列：CSI（`ESC [ … 字母`）、OSC（`ESC ] … BEL`）、以及两字节的 ESC x。
/// ⚠️ **这一版只做"剥掉"** ✗✓ —— 真终端要把它们**当指令执行**（颜色/定位/备用屏）✓，
///    那是下一步 ✓。剥掉至少让文字是干净的 ✓，而不是满屏 `[0m` ✓。
@implementation AirTerminal {
    UITextView *_text;
    /// ⚠️⚠️ **连接本身在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    /// 这个视图**不再自己开 socket** ✗：URL、握手、收字节、重连全在 `TerminalChannel`（Kotlin ✓）。
    /// 视图只剩两件事 ✓：**把字节喂给显示缓冲**、**把按键字节发出去** ✓。
    SharedTerminalChannel *_channel;
    /// **连接身份 ＝ 地址 ＋ 凭据** ✓（只比地址不够 ✗ —— 令牌后到时不会重连 ✓，踩过 ✓）。
    NSString *_connectionKey;
    NSString *_host, *_deviceId, *_token, *_pin;
    NSInteger _port;
    BOOL _wantConnectedOnce;
    /// 重连期间为 NO：键盘/按键不写进死 socket（与 Android 同义）。
    BOOL _inputEnabled;
    /// ⚠️⚠️ **显示缓冲在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    /// 转义剥离 ✓、行缓冲 ✓、**UTF-8 跨帧** ✓、回车覆写 ✓ 全在 `TerminalBuffer`（Kotlin ✓），
    /// 还有 **9 条单测**钉着那四个踩过的坑 ✓。
    /// 这里原来**自己写了一份** ✗（而且还漏了"UTF-8 跨帧"那条 ⇒ 中文被劈开就成乱码 ✓）。
    SharedTerminalBuffer *_buffer;
    /// 同 `AirScreen`：**事件回调是当属性传下来的** ✓（键名就是事件名 ✓）。
    KuiklyRenderCallback _statusCallback;
    KuiklyRenderCallback _modifiersCallback;
    /// ⚠️⚠️ **修饰键状态机在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    /// 轻点一次性 ✓、长按锁定 ✓、用过即清 ✓ —— 全在 `StickyModifiers`（Kotlin ✓），有单测钉着 ✓。
    /// 这里原来自己写了一份 ✗（Android 也有一份 ✗ ⇒ 同一套规矩两份实现 ✓）。
    SharedStickyModifiers *_mods;
}

- (instancetype)init {
    if (self = [super init]) {
        _inputEnabled = YES;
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
        // 粘滞修饰键（2026-09-30 补 ✓）——
        // ⚠️ 原来这里回的是"**暂不支持**" ✗✓：而 `CTRL/ALT/SHIFT` 那排键**就摆在界面上** ✓，
        //    按了却什么都不发生 ✓ ⇒ 又一处"**界面在撒谎**" ✗（与触摸那处同病 ✓）。
        [self p_toggleModifier:name mode:(arg[@"mode"] ?: @"tap")];
    }
    if (callback) callback(@{});
}

- (void)p_sendKeyNamed:(NSString *)name {
    // 按键表与 Shift+Tab 那条特例全在共有层 ✓（Shift+Tab 换的是**另一个序列** ✓，不是"加个标志" ✓）
    SharedKotlinByteArray *b = // ⚠️ **第三个参数＝应用光标键模式** ✗✓（2026-09-30 加 ✓）——
        //   它在共有层由 `TerminalBuffer` **从字节流里跟踪** ✓（`ESC[?1h` / `?1l` ✓），
        //   这里只是把它**传进去** ✓。不传的话，`vim`/`less` 里方向键就是坏的 ✗。
        [SharedTerminalKeys.shared bytesName:name mods:_mods appCursorKeys:_buffer.appCursorKeys];
    if (b == nil) {
        [self p_status:[NSString stringWithFormat:@"iOS 版还不认识这个键：%@", name ?: @""]];
        return;
    }
    NSData *d = ACDataFromKotlinBytes(b);
    [self p_sendBytes:d.bytes length:d.length];
}

- (void)p_sendString:(NSString *)s {
    NSData *d = [s dataUsingEncoding:NSUTF8StringEncoding];
    if (d.length) [self p_sendBytes:d.bytes length:d.length];
}

- (void)p_sendBytes:(const uint8_t *)bytes length:(NSUInteger)len {
    if (!_inputEnabled) return;
    if (bytes == NULL || len == 0) return;
    NSData *raw = [NSData dataWithBytes:bytes length:len];
    // 修饰键在**唯一出口**生效 ✓（`key` 与键盘打字共用 ✓ ⇒ 一处接上、两处都生效 ✓）
    NSData *d = [self p_applyModifiersToBytes:raw];
    if (d != raw) [self p_consumeSticky];
    // **发也在共有层** ✓（它知道连接状态 ✓）
    [_channel sendBytes:ACKotlinBytesFromData(d)];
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
    if ([propKey isEqualToString:@"inputEnabled"]) {
        _inputEnabled = [propValue isKindOfClass:[NSNull class]] ? YES : [propValue boolValue];
        return;
    }
    if ([propKey isEqualToString:@"frame"]) {
        CGRect f = [propValue isKindOfClass:[NSValue class]] ? [propValue CGRectValue] : CGRectZero;
        dispatch_async(dispatch_get_main_queue(), ^{
            self.frame = f;
            [self setNeedsLayout];
        });
        return;
    }
    // 事件回调（键名即事件名）—— 与 `AirScreen` 同一套机制，那边注释更详细。
    if ([propKey isEqualToString:@"status"])         { _statusCallback = propValue; return; }
    if ([propKey isEqualToString:@"modifiers"]) {
        _modifiersCallback = propValue;
        // ⚠️⚠️ **回调一到就补发当前状态** ✗✓（2026-09-30 修 ✓，与 Android 的
        //    `lastCapability` 重放是同一条道理 ✓）：
        // 属性是**一个一个、顺序不保证**地设下来的 ✓ ⇒ 视图很可能在**回调还没到**时
        // 就已经改过状态了 ✓（我实测就撞上：启动时锁定 CTRL ✓，可那一刻回调还是 nil ✗
        // ⇒ 页面那边**灯不亮** ✓）。而且 Kuikly 会**复用视图** ✓ ⇒ 复用后会拿到**新回调** ✓，
        // 不重放的话页面显示的还是**上一轮的状态** ✗。
        [self p_notifyModifiers];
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
    if (_token.length == 0 && _pin.length == 0) return;

    NSString *key = [NSString stringWithFormat:@"%@:%ld|pin=%@|token=%@", _host, (long)_port, _pin ?: @"", _token ?: @""];
    if ([key isEqualToString:_connectionKey] && _channel != nil) return;
    [_channel disconnect];
    _connectionKey = key;

    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/term（凭据：%@）…", _host, (long)_port,
                                            _token.length ? @"令牌" : @"一次性码"]];
    __weak typeof(self) weakSelf = self;
    _channel = [[SharedTerminalChannel alloc]
        initWithHost:_host port:(int32_t)_port pin:_pin ?: @""
            deviceId:_deviceId ?: @"" token:_token ?: @""
                cols:80 rows:24
             onBytes:^(SharedKotlinByteArray *b) {
                 // ⚠️ **原样把字节交下去** ✗✓ —— 这里**不解码** ✓（汉字可能被分帧劈开 ✓，
                 //    等齐是 `TerminalBuffer` 的事 ✓）。⚠️ block 在**共有层协程线程**上被调 ✓
                 //    ⇒ 转成 NSData 后**跳主线程**再碰 UIKit ✓。
                 __strong typeof(weakSelf) self = weakSelf;
                 if (self == nil) return;
                 NSData *d = ACDataFromKotlinBytes(b);
                 [self p_appendBytes:d];
             }
            onStatus:^(SharedTerminalChannelStatus *st) {
                __strong typeof(weakSelf) self = weakSelf;
                if (self == nil) return;
                // 只记日志 ✓ —— 别拿它刷界面提示 ✗（页面那边的状态会被普通状态打回 ✓，踩过 ✓）
                [self p_note:[NSString stringWithFormat:@"通道状态：%@", st.name]];
            }];
    [_channel connect];
}



- (void)p_note:(NSString *)line {
    // ⚠️⚠️ **不能用 `_text.text = …`** ✗✓（2026-09-30 修 ✓，**终端颜色一直出不来的真凶** ✓）
    //
    // 给一个**已经有 `attributedText`** 的 `UITextView` 设 `.text` ✗ ⇒
    // **整个内容会被换成纯字符串、属性全部丢掉** ✗✗。
    // 而 `p_note` 是**通道状态回调**（见 `onStatus` ✓），**一连接就会连着调好几次** ✓
    // ⇒ 刚由 `p_appendBytes` 染上的颜色，**转眼被这一行抹平** ✓✓
    //（这就是为什么真抓包里有 8 个 SGR ✓、共享层也解得出来 ✓，**界面上却一个颜色都没有** ✗）。
    //
    // ⇒ 改成：**从同一条带样式的路重建** ✓，再把这条通知**当纯文本接在后面** ✓。
    dispatch_async(dispatch_get_main_queue(), ^{
        NSMutableAttributedString *m = [[self p_attributedText] mutableCopy];
        NSString *tail = [NSString stringWithFormat:@"\n[aircontrol] %@\n", line];
        [m appendAttributedString:[[NSAttributedString alloc] initWithString:tail
                                                                 attributes:@{
            NSFontAttributeName: self->_text.font ?: [UIFont monospacedSystemFontOfSize:11 weight:UIFontWeightRegular],
            NSForegroundColorAttributeName: [UIColor colorWithWhite:0.55 alpha:1.0],   // 比正文暗一点 ⇒ 一眼看出是"通知"✓
        }]];
        self->_text.attributedText = m;
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}

/**
 * 把共有层的 `styledRuns` 拼成 NSAttributedString ✓（2026-09-30 加 ✓）。
 *
 * ⚠️ **默认色必须显式给** ✗✓：`UITextView` 设了 `attributedText` 之后，
 * `textColor` **不再生效** ✓ ⇒ 不显式设前景色的话，默认文字会变成**黑色** ✗
 * —— 而这个界面是深色底 ✓，表现就是"终端内容凭空消失" ✓（最难查的那种 ✓）。
 *
 * ⚠️ **ANSI 的"黑"（索引 0）要给成深灰** ✗✓：真终端在深色主题上都这么干 ✓，
 * 纯黑在深色底上等于看不见 ✓。
 */
- (NSAttributedString *)p_attributedText {
    NSString *plain = self->_buffer.text;
    UIFont *base = _text.font ?: [UIFont monospacedSystemFontOfSize:11 weight:UIFontWeightRegular];
    UIFont *bold = [UIFont monospacedSystemFontOfSize:base.pointSize weight:UIFontWeightBold];
    UIColor *defaultColor = [UIColor colorWithWhite:0.88 alpha:1.0];

    NSMutableAttributedString *out =
        [[NSMutableAttributedString alloc] initWithString:(plain ?: @"")
                                               attributes:@{ NSFontAttributeName: base,
                                                             NSForegroundColorAttributeName: defaultColor }];
    // ⚠️ **按顺序用游标推进** ✗✓（2026-09-30 修 ✓）——
    //    原来用 `[out.string rangeOfString:run.text]` ✗：它找的是**首次出现** ✓，
    //    而终端里**重复的串太多了**（同一个提示符、同一句输出 ✓）⇒
    //    后面的段全会**落到前面那一次**上 ⇒ 颜色整体错位 ✗（比没颜色更糟 ✓）。
    NSUInteger cursor = 0;
    for (SharedTerminalStylesStyledRun *run in self->_buffer.styledRuns) {
        NSRange r = NSMakeRange(cursor, run.text.length);
        if (NSMaxRange(r) > out.length) break;       // 对不上就不动它 ✓（宁可没颜色，也不能画错 ✗）
        if (![[out.string substringWithRange:r] isEqualToString:run.text]) {
            r = [out.string rangeOfString:run.text options:0 range:NSMakeRange(cursor, out.length - cursor)];
            if (r.location == NSNotFound) continue;
        }
        cursor = NSMaxRange(r);
        SharedTerminalStylesTerminalStyle *st = run.style;
        UIFont *f = st.bold ? bold : base;
        UIColor *fg = [self p_colorForIndex:st.fg default:defaultColor];
        [out addAttributes:@{ NSFontAttributeName: f, NSForegroundColorAttributeName: fg } range:r];
    }
    return out;
}

/** ANSI 色索引 → UIColor ✓（`-1` = 默认 ✓；`0..15` = 基本 16 色 ✓；`>=16` 先按默认 ✓）。 */
- (UIColor *)p_colorForIndex:(int32_t)idx default:(UIColor *)fallback {
    // ⚠️⚠️ **颜色表现在在共有层** ✗✓（2026-09-30 收上去 ✓）—— 这里只负责"把 RGB 变成 UIColor" ✓。
    //
    // **为什么收** ✓：索引空间**早就定义在共有层**（`TerminalStyles` 的 fg/bg ✓：
    // `-1` 默认 ✓、`0..15` 基本 16 色 ✓、`16..255` 256 色表 ✓、`>= 0x1000000` 真彩 ✓），
    // 而"索引怎么变成颜色"**两端各写了一份** ✗ —— 更要紧的是：
    // **iOS 这份只做到 16 色** ✗（原注释就写着「256 色/真彩**先按默认**，下一轮再补」✗），
    // 而 Android 借 Termux 的**一直是完整 256** ✓ ⇒ **同一段 256 色输出，两端颜色不一样** ✗✓。
    //
    // ⇒ 现在：**查表在共有层** ✓（`AnsiPalette.rgb` ✓，有 6 条单测钉着 ✓），
    //   **这里只做 `Int → UIColor`** ✓（那才是渲染的事 ✓）。
    //   ⚠️ **顺带 iOS 补上了缺的 240 色** ✓ —— 这是**前进**，不是"行为变化" ✗。
    NSNumber *rgb = [SharedAnsiPalette.shared rgbIndex:idx];
    if (rgb == nil) return fallback;      // 默认色/越界 ⇒ 由调用方给 ✓（两端默认色本来就不同 ✓）
    int32_t v = rgb.intValue;
    return [UIColor colorWithRed:((v >> 16) & 0xFF) / 255.0
                           green:((v >> 8) & 0xFF) / 255.0
                            blue:(v & 0xFF) / 255.0
                           alpha:1.0];
}

- (void)p_appendBytes:(NSData *)data {
    // ⚠️ **喂的是【字节】不是字符串** ✗✓ —— 这一点很关键：
    //    终端的字节流里，一个汉字可能被 WebSocket **分帧劈开** ✓，
    //    各帧独立解码就会变成乱码 ✓（原来就是这么写的 ✗）。
    //    共有层的 `TerminalBuffer.feed(bytes:)` 会按 UTF-8 首字节等齐再解 ✓。
    dispatch_async(dispatch_get_main_queue(), ^{
        if (self->_buffer == nil) {
            // 20000 字上限与页面那边的截断保持一致 ✓
            self->_buffer = [[SharedTerminalBuffer alloc] initWithMaxChars:20000];
        }
        if (!self->_wantConnectedOnce) {
            self->_wantConnectedOnce = YES;
            [self p_status:@"终端已连接"];
        }
        [self->_buffer feedBytes:ACKotlinBytesFromData(data)];
        // ⚠️ **带样式地刷** ✗✓（2026-09-30 改 ✓，goal ④ 的 iOS 一侧 ✓）。
        //
        // 以前这里只有 `_text.text = _buffer.text` ✗ —— 而 `TerminalBuffer` 是**剥掉转义**的纯文本 ✓
        // ⇒ iOS 上**从来没有颜色** ✗（实测那张控制台截图上，「绿 红 普通」就是剥完的纯文字 ✓）。
        //
        // 改法**只有这一处** ✓：用共有层新给的 `styledRuns`（`TerminalStyles.split(text)` ✓，
        // **派生**的 ✓ —— 没动 `text` 那条已被截图验证过的路 ✗）拼一个 NSAttributedString ✓。
        self->_text.attributedText = [self p_attributedText];
        // 上面那行等价于老行为 ＋ 颜色 ✓；`_text.text` 仍然返回同一串字符 ✓，
        // 所以下一行（按长度滚到底 ✓）不用改 ✗。
        if (NO) self->_text.text = self->_buffer.text;   // 老写法留在眼前，便于对照 (永不执行)
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}



- (void)p_status:(NSString *)text {
    // 用页面传下来的回调 ✓（不是"发事件" ✗ —— 见 `AirScreen` 的 setProp 注释 ✓）。
    KuiklyRenderCallback cb = _statusCallback;
    if (cb == nil) return;
    dispatch_block_t fire = ^{ cb(@{@"text": text ?: @""}); };
    // ⚠️ 必须发在 Kuikly 的 context 线程上 ✓（主线程、后台线程都不行 ✓）。
    [KuiklyRenderThreadManager performOnContextQueueWithTask:fire delay:0];
}

#pragma mark - 粘滞修饰键（照 Android 的状态机 ✓）

/// 轻点 = 一次性 ✓；长按 = 锁定 ✓（`mode == "lock"` ✓）。与 Android 逐字一致 ✓。
- (void)p_toggleModifier:(NSString *)name mode:(NSString *)mode {
    if (_mods == nil) _mods = [[SharedStickyModifiers alloc] init];
    [_mods toggleName:name ?: @"" mode:mode ?: @"tap"];
    [self p_notifyModifiers];
}

/// 一次性修饰键**用过即清** ✓；锁定过的保持 ✓（同 Android 的 `consumeSticky` ✓）。
- (void)p_consumeSticky {
    [_mods consumeSticky];
    [self p_notifyModifiers];
}

- (BOOL)p_ctrlOn  { return _mods.ctrl;  }
- (BOOL)p_altOn   { return _mods.alt;   }
- (BOOL)p_shiftOn { return _mods.shift; }

/// 回传状态给页面 ✓（页面据此**高亮**那几个键 ✓）—— 原生侧才是权威 ✓。
- (void)p_notifyModifiers {
    KuiklyRenderCallback cb = _modifiersCallback;
    if (cb == nil) return;
    NSDictionary *state = @{@"ctrl": @([self p_ctrlOn]), @"alt": @([self p_altOn]), @"shift": @([self p_shiftOn])};
    [KuiklyRenderThreadManager performOnContextQueueWithTask:^{ cb(state); } delay:0];
}

/// **把修饰键应用到要发的字节上** ✓。
///
/// ⚠️ 三种键各有各的规矩 ✗✓（不是简单拼一起 ✓）：
///   · **Ctrl ＋ 字母 ⇒ 控制字符** ✓（`Ctrl+A` = 0x01、`Ctrl+C` = 0x03 ✓ —— 终端的根本约定 ✓）；
///   · **Alt ⇒ 前缀一个 ESC** ✓（终端界通行做法 ✓，即 meta 键 ✓）；
///   · **Shift ⇒ 不硬改字节** ✓（软键盘本来就会给出大写 ✓；硬改会把中文与多字节序列弄坏 ✗）。
/// ⇒ 这里**只动 Ctrl 和 Alt** ✓，Shift 只回传状态给页面 ✓（与 Android 一致 ✓）。
- (NSData *)p_applyModifiersToBytes:(NSData *)data {
    // **Ctrl ⇒ 控制字符、Alt ⇒ ESC 前缀、Shift 不动字节** —— 全在共有层 ✓✓
    //（且只对 ASCII 字母转 ✓ —— 对多字节 UTF-8 动手会毁掉一个字 ✓，那条也有单测钉着 ✓）。
    SharedKotlinByteArray *out = [SharedTerminalKeys.shared
        applyModifiersData:ACKotlinBytesFromData(data) mods:_mods];
    return ACDataFromKotlinBytes(out);
}

- (void)dealloc {
    // 视图没了 ⇒ 断掉共有通道 ✓（连接的生命周期归视图管 ✓，但**连接本身**在共有层 ✓）
    [_channel disconnect];
}

@end
