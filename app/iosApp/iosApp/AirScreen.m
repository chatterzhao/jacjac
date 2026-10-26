#import "AirScreen.h"
#import "KotlinBytes.h"

@implementation AirScreen {
    UIImageView *_image;
    /// ⚠️⚠️ **连接本身在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    /// 这个视图**不再自己开 socket** ✗：连 URL、握手、收帧、解帧、重连**全在 `ScreenChannel`**（Kotlin ✓）。
    /// 视图只剩两件事 ✓：**把帧画出来**、**把手指事件交上去** ✓。
    ///（这正是官方 `expand-native-ui.md` 说的定位 ✓：原生 View 是"把原生 UI 暴露给 Kuikly" ✓，
    ///  不是放协议与连接的地方 ✗。）
    SharedScreenChannel *_channel;
    NSString *_host, *_deviceId, *_token, *_pin;
    NSInteger _port;
    // 画布：把每块贴上去 ✓（`full` 帧或首帧时重建 ✓）
    CGContextRef _canvas;
    NSInteger _canvasW, _canvasH;
    /// **远端画面的尺寸**（每帧头里带着 ✓）—— 触摸归一化要用它 ✓。
    NSInteger _screenW, _screenH;
    NSUInteger _frameCount, _keepAliveCount;
    NSTimeInterval _lastAnnounceAt;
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
    /// 那一连必然被拒 ✓（Server服务端日志：`/screen deviceId=（空） 带令牌=false 拿码=false` ✓），
    /// 而如果"连过就不再连" ✗，**后面令牌到了也不会重连** ✗ ⇒ 屏幕永远黑的 ✓。
    /// ⇒ 只比 `host:port` 是不够的 ✗（那样的 key 没变过 ✓，重连永远不触发 ✓）——
    ///   **必须把凭据也算进 key** ✓✓。
    NSString *_connectionKey;
    /// **光标模式**（触摸 / 光标 ✓）—— 由共有层经 `inputMode` 设下来 ✓。
    ///
    /// ⚠️ 与 `AirScreenRenderView.kt`（Android）同名同义 ✓ —— **两端的模式语义必须一致** ✓，
    /// 否则"同一个按钮、两边手感不同" ✗。
    BOOL _cursorMode;
    /// 重连期间为 NO：页面仍可看，但触摸/按键不写进死 socket（与 Android 同义）。
    BOOL _inputEnabled;
    /// **光标状态机**（共有层 ✓ —— 增益／夹紧／边界／变化检测都在它里面 ✓，有单测钉着 ✓）。
    ///
    /// ⚠️ **它才是"该共用"的那部分** ✗✓：iOS 这边**只干两件事** ✓ ——
    /// **把手势换算成归一化增量** ✓（那要用控件尺寸 ✓，是平台的事 ✓）、**把结果发出去** ✓。
    /// 中间那些算术**一行都不在这边** ✓。
    SharedScreenCursor *_cursor;
    /// **手势只挂一遍** ✓（`p_setupGestures` 会从两条路被调 ✓，见它的注释 ✓）。
    BOOL _gesturesReady;

    /// ⭐ **长按这一轮的状态** ✓✓（2026-10-25 加 ✓，为了右键 ✓）。
    ///
    /// 为什么需要 ✗：原来长按 `.began` **立刻发 `down`** ✗ ⇒ 长按后**没动就松手**
    /// 在远端会变成一次"按下又松开"（= 左键 ✓），而用户想要的是**右键菜单** ✗。
    /// 现在：`.began` 只记落点 ✓ ⇒ **第一次真的拖动才发 `down`** ✓；
    /// **没拖过就松手 = 右键** ✓（判据在共有层 `ScreenClickRule` ✓）。
    BOOL _dragStarted;
    /// 这一轮长按**手指有没有真的动过**（光标模式下没有 `down`，用它区分"右键"与"移光标"✓）。
    BOOL _dragMoved;
    /// 长按落点：**视图坐标**（判"动没动"✓）＋ **帧内归一化**（右键与 `down` 的落点 ✓）。
    CGPoint _dragStartView;
    CGPoint _dragN;
    /// ⭐ **画面怎么放进控件** ✓✓（2026-09-30 加 ✓ —— 治"点不动" ✓，见 `ScreenFit`）。
    ///
    /// ⚠️ **默认 `FIT`** ✓（= 一直以来的行为 ✓）—— 页面没设过时保持它 ✓，
    /// 别让"没设"变成"没行为" ✗。
    SharedScreenFit *_fit;
    /// **画面滚到哪儿了** ✓（只有 `ORIGINAL` 那一档会非 0 ✓）。
    float _offX;
    float _offY;

    /// ⚠️⚠️ **三根画质杠杆：iOS 原来【根本没接】** ✗✓（2026-10-01 实测抓到的 ✓）
    ///
    /// **症状** ✓：共有层算好了 `ScreenQualityLevel.levers()` ✓、属性链也发下来了 ✓，
    /// 而这里**只认 `host/port/…/fit/offX/offY`** ✗ ⇒ 建通道时**写死了 1280/5/normal** ✓
    /// ⇒ **iOS 上切「原画/省流/流畅」三档，发出去的永远是同一组数** ✗✓
    ///（**Android 那侧是认的** ✓，所以只有 iOS 一直没生效 ✓）。
    ///
    /// ⚠️ **这正是"搬了就必须接上"那条判据说的病** ✗✓：
    /// **共有层建好了、而这一端还在用自己那份 ⇒ 等于又多了一份** ✓。
    ///
    /// 默认值**保持与以前逐字一致** ✓（`1280 / 5 / normal` ✓）——
    /// **万一页面没设**（老版本 ✓），行为不变 ✓。
    int _maxWidth;
    int _maxFps;
    NSString *_quality;
}

- (instancetype)init {
    if (self = [super init]) {
        _inputEnabled = YES;
        self.backgroundColor = [UIColor colorWithWhite:0.10 alpha:1.0];
        _image = [[UIImageView alloc] init];
        _image.contentMode = UIViewContentModeScaleAspectFit;
        _image.backgroundColor = [UIColor blackColor];
        // FILL / ORIGINAL 时画面会**超出控件** ⇒ 必须裁 ✓（否则盖到相邻窗格上 ✗）
        _image.contentMode = UIViewContentModeScaleToFill;
        self.clipsToBounds = YES;
        [self addSubview:_image];
        // 光标状态机（共有层 ✓，初始在屏幕正中 ✓）。
        // ⚠️ **显式传两个参数** ✓ —— Kotlin 的默认值**不会**给 ObjC 生成无参 init ✗
        //（编出来的头文件里无参 `init` 是 `unavailable` ✓，只有 `initWithGain:maxStep:` ✓）。
        // 传的就是那对**手感参数** ✓：增益 1.6 ✓、单步上限 0.25 ✓（取值由来见 `ScreenCursor` 的 KDoc ✓）。
        _fit = [SharedScreenFit fit];   // 默认"缩到装得下" ✓（= 老行为 ✓）
        // ⚠️ **画质三根杠杆的默认值：与接上之前【逐字一致】** ✓（1280 / 5 / normal ✓）——
        //   页面没设过时（老版本 ✓）行为不变 ✓。
        _maxWidth = 1280;
        _maxFps = 5;
        _quality = @"normal";
        _cursor = [[SharedScreenCursor alloc] initWithGain:SharedScreenCursor.companion.DEFAULT_GAIN
                                                    maxStep:SharedScreenCursor.companion.DEFAULT_MAX_STEP];
        [self p_setupGestures];
    }
    return self;
}

/// **挂手势** ✓✓（2026-09-30 补 ✓ —— 原来三个处理方法写好了、**却没有任何人创建识别器** ✗✓，
/// 也就是 `p_onTap` / `p_onPan` / `p_onLongPressDrag` **一次都没被调用过** ✓ ⇒
/// **iOS 的画面视图收不到任何触摸** ✗）。
///
/// ## 两个模式的手势分工 ✓（2026-09-30 定 ✓，见 `docs/input-ux.md` §十七／§十九 ✓）
///
/// | 手势 | 触摸模式（默认 ✓） | **光标模式** |
/// |---|---|---|
/// | **单指拖** | 滚动 ✓ | **移动远端光标** ✓（触控板惯例 ✓）|
/// | **单指轻点** | **点哪儿点哪儿** ✓ | **在【光标处】点击** ✓（不是手指处 ✗）|
/// | **双指拖** | ——（单指已经管滚动 ✓） | **滚动** ✓ |
/// | **长按后拖** | 拖拽（三件套 ✓） | 同左 ✓ |
///
/// ⚠️ **双指识别器【一直挂着】** ✓，而它只在光标模式下起作用 ✓ ——
/// 因为触摸模式下**单指拖就是滚动** ✓，双指再滚一遍会**一次手势滚两份** ✗。
/// **谁接住了这一下** ✓✓（2026-09-30 加 ✓，纯诊断 ✓）。
///
/// 为什么需要它 ✗：实测「识别器挂上了（日志 1 次 ✓）可处理器一次都没触发（0 次 ✗）」✓ ——
/// 那就必须回答"**手指到底落在哪个视图上**" ✓。Kuikly 的渲染视图是有可能把触摸自己吞掉的 ✗，
/// 或者这个原生视图的 frame 是空的/在屏幕外 ✗。
- (UIView *)hitTest:(CGPoint)point withEvent:(UIEvent *)event {
    UIView *hit = [super hitTest:point withEvent:event];
    NSLog(@"[AirControl] AirScreen hitTest (%g,%g) → %@ ｜ 自己 frame=(%g,%g %gx%g) ｜ 命中=%@",
          point.x, point.y,
          hit == self ? @"自己 ✓" : (hit ? NSStringFromClass([hit class]) : @"nil ✗"),
          self.frame.origin.x, self.frame.origin.y, self.frame.size.width, self.frame.size.height,
          hit ? NSStringFromClass([hit class]) : @"nil");
    return hit;
}

- (void)p_setupGestures {
    // ⚠️⚠️ **幂等** ✗✓ + **必须能从两条路进来** ✓（2026-09-30 修 ✓）
    //
    // 症状：手势一个都不触发 ✓（Server服务端「收到控制帧」恒为 0 ✗），
    // 而 **`inputMode` 明明被调用了** ✓（日志：`[AirControl] AirScreen 输入模式 → 触摸` ✓）
    // ⇒ **视图是活的、`hrv_callWithMethod` 也通** ✓ ⇒ 那就只剩"识别器压根没挂上" ✗。
    //
    // 最可能的原因 ✗：**Kuikly 创建这个视图时不走 `-init`** ✓ ——
    // 本文件里 `frame` 是**当属性传下来的** ✓（见 `hrv_setPropWithKey` ✓），
    // 说明它自己管布局 ✓ ⇒ 很可能用 `-initWithFrame:` 之类的路 ✓，**那样 `-init` 里这句就不会执行** ✗✓。
    //
    // ⇒ 两个修法一起上 ✓：
    //   ① **幂等**（`_gesturesReady` ✓）—— 从两条路进来也只挂一遍 ✗（挂两遍 = 一次点击发两次 ✗）；
    //   ② **`frame` 属性那条路也调它** ✓ —— 那是 Kuikly **一定会走**的一条 ✓（实测 ✓）。
    if (_gesturesReady) return;
    _gesturesReady = YES;
    NSLog(@"[AirControl] AirScreen 挂手势 ✓（四个识别器）");

    UITapGestureRecognizer *tap = [[UITapGestureRecognizer alloc] initWithTarget:self action:@selector(p_onTap:)];
    [self addGestureRecognizer:tap];

    // 单指拖：**触摸模式 = 滚动；光标模式 = 移动光标** ✓（`p_onPan` 里按模式分叉 ✓）
    UIPanGestureRecognizer *pan = [[UIPanGestureRecognizer alloc] initWithTarget:self action:@selector(p_onPan:)];
    pan.maximumNumberOfTouches = 1;      // ⚠️ 单指专属 ✓ —— 双指那条走下面那个 ✗
    [self addGestureRecognizer:pan];

    // ⭐ 双指拖：**光标模式下的滚动** ✓（触控板惯例 ✓：单指移光标 ✓、双指滚动 ✓）
    UIPanGestureRecognizer *twoFinger = [[UIPanGestureRecognizer alloc] initWithTarget:self
                                                                               action:@selector(p_onTwoFingerPan:)];
    twoFinger.minimumNumberOfTouches = 2;
    [self addGestureRecognizer:twoFinger];

    UILongPressGestureRecognizer *press =
        [[UILongPressGestureRecognizer alloc] initWithTarget:self action:@selector(p_onLongPressDrag:)];
    [self addGestureRecognizer:press];

    self.userInteractionEnabled = YES;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    [self p_layoutImage];
}

/**
 * **把画面按 `fit` 放到控件里** ✓✓（2026-10-26 加 ✓，由 E2E 抓到 ✓）。
 *
 * ## 修的是什么 ✗
 *
 * 「画面」三档（适应 / 铺满 / 原始尺寸）以前**只影响触摸换算**（`ScreenTap` ✓），
 * **绘制一点没变** ✗ —— `_image.contentMode = ScaleAspectFit` 写死 ✓
 * ⇒ 用户点「铺满」，**屏幕上什么都不会发生** ✓（E2E：`/tmp/v-quality.png` 前几轮）。
 *
 * ## 算式与 `ScreenTap.toFrameNormalized` **必须逐字对应** ✗✓
 *
 * 那边是：`scale = min/max/1` ⇒ `dw = frameW * scale`、`left = (viewW - dw)/2 - offX`
 * （`ScreenTap.kt:183-200` ✓）。这里照抄同一套 ⇒ **画在哪儿，点就落在哪儿** ✓。
 * ⚠️ 改任何一处都要同步改另一边 ✓，否则"看着在这、点着在那" ✗（本仓已经栽过一次 ✓）。
 *
 * ⚠️ FIT/FILL 以外（ORIGINAL）不缩放 ⇒ 画面通常比控件大 ✓ ⇒ 靠 `clipsToBounds` 裁 ✓。
 */
- (void)p_layoutImage {
    if (_screenW <= 0 || _screenH <= 0) {
        _image.frame = self.bounds;
        return;
    }
    CGFloat vw = self.bounds.size.width;
    CGFloat vh = self.bounds.size.height;
    if (vw <= 0 || vh <= 0) return;
    // ⚠️⚠️ **帧尺寸要先从像素换成 pt** ✗✓（2026-10-26 修 ✓，由 E2E 的"原始尺寸还是糊"逼出来 ✓）：
    //   ORIGINAL 原来是 1 画面像素 = 1 **point** ✓ ⇒ 在 3x 屏上等于**放大 3 倍** ✗
    //   （1470px 的画被画成 4410 设备像素 ⇒ 糊 + 只看得到 1/3 ✓）。
    //   "原始尺寸"该是 **1 画面像素 = 1 屏幕像素** ✓ ⇒ 先除 scale 再算 ✓。
    CGFloat pxToPt = 1.0 / MAX(UIScreen.mainScreen.scale, 1.0);
    CGFloat sw = (CGFloat)_screenW * pxToPt;
    CGFloat sh = (CGFloat)_screenH * pxToPt;
    CGFloat scale;
    if (_fit == [SharedScreenFit fill]) {
        scale = MAX(vw / sw, vh / sh);
    } else if (_fit == [SharedScreenFit original]) {
        scale = 1.0;
    } else {
        scale = MIN(vw / sw, vh / sh);   // 默认 FIT（与老行为一致 ✓）
    }
    CGFloat dw = sw * scale;
    CGFloat dh = sh * scale;
    CGFloat left = (vw - dw) / 2.0 - _offX;
    CGFloat top = (vh - dh) / 2.0 - _offY;
    _image.frame = CGRectMake(left, top, dw, dh);
}

#pragma mark - 触摸 → 输入注入（2026-09-30 补 ✓）

/// ⚠️⚠️ **补这个是因为界面在撒谎** ✗✓：屏幕页底下写着
/// 「点一下 = 点击 · 拖动 = 滚动 · 长按后拖 = 拖拽」✓ —— 而 iOS 这边**根本没有触摸处理** ✗，
/// 一行都没实现 ✓。**界面承诺了就得做到** ✓（这正是本仓"界面不许撒谎"那条规矩 ✓）。
///
/// 协议（与Server服务端 `Main.kt` 的 `when (type)` 一字不差 ✓，坐标全是 **0..1 归一化** ✓）：
///     {"type":"click",  "x":0..1, "y":0..1, "button":"left"}   ✓
///     {"type":"scroll", "x":0..1, "y":0..1, "dy":<像素比例>}    ✓
///     {"type":"move",   "x":0..1, "y":0..1}                     ✓（拖动过程，几十上百条 ✓）
///
/// ⚠️ **归一化必须相对【画面实际显示的那块矩形】** ✗✓ —— 图像是
/// `UIViewContentModeScaleAspectFit` 的 ✓ ⇒ 上下（或左右）会有**黑边** ✓；
/// 拿整个 `bounds` 去归一化的话，**点黑边也会被当成点了画面** ✗ ⇒ 坐标整体偏移 ✓。
- (CGPoint)p_normalizedFromViewPoint:(CGPoint)pt {
    // ⚠️⚠️ **算法在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    // 这一段原来是**我自己在这儿手写的** ✗，而 Android 那边也有一份一模一样的 ✗
    //（"一个协议、三份实现" ✓）。现在只调 `ScreenGeometry` ✓：
    // 它是**纯数学、零平台类型** ✓ ⇒ 本来就该待在 `commonMain` ✓。
    //
    // **本方法剩下的唯一职责**：把 UIKit 的坐标系（`bounds` ＋ 触摸点 ✓）喂进去 ✓。
    // 这才是"必须分平台"的那一小块 ✓。
    // ⚠️⚠️ **用仓库里【早就有的】那份** ✓✓（2026-09-30 修正 ✓）——
    // `ScreenTap.toFrameNormalized` 一直都在 `commonMain` 里 ✓（Android 一直在用 ✓，还有自己的单测 ✓），
    // 而我**没先找**就自己写了一份 `ScreenGeometry` ✗ ⇒ **又造了一个重复** ✗✓
    //（正是"跑偏"本身 ✓）。已把那份删掉 ✓，这里改用既有的 ✓。
    // ⚠️⚠️ **把喂进去的数打出来** ✗✓（2026-09-30 加 ✓，纯诊断 ✓）——
    // 实测卡在"点被当成黑边"✓，而**屏幕尺寸明明有值（1280x832 ✓）** ✗✓ ⇒
    // 光看结论（null ✓）反推不出来，必须看**喂进去的那五个数** ✓。
    NSLog(@"[AirControl] AirScreen 归一化入参：viewW=%d viewH=%d frameW=%d frameH=%d pt=(%.1f,%.1f) bounds=(%.1f,%.1f %.1fx%.1f)",
          (int32_t)self.bounds.size.width, (int32_t)self.bounds.size.height,
          (int32_t)_screenW, (int32_t)_screenH, pt.x, pt.y,
          self.bounds.origin.x, self.bounds.origin.y,
          self.bounds.size.width, self.bounds.size.height);
    // ⚠️⚠️ **必须显式传 `fit`** ✗✓（2026-09-30 修 ✓，**归档时才炸出来的** ✓）
    //
    // Kotlin 那边加的是**带默认值的参数** ✓ —— 对 Kotlin 调用方是源码兼容的 ✓，
    // **但 ObjC 没有"默认参数"这回事** ✗✓ ⇒ 选择子从 `…x:y:` 变成 `…x:y:fit:` ✓
    // ⇒ 这里不跟着改，**模拟器 Release 编得过、真机归档却编不过** ✗✓
    //（实测：`no visible @interface for 'SharedScreenTap' declares the selector
    //   'toFrameNormalizedViewW:viewH:frameW:frameH:x:y:'` ✓）。
    //
    // ⚠️ 这和前几天 `ScreenCursor` 的 `init` 是**同一个坑** ✗✓（Kotlin 默认值不给 ObjC 生成重载 ✓）——
    // 我记过那条教训，这次又栽在同一处 ✓ ⇒ **以后再改共有层的公开签名，先查头文件** ✓。
    //
    // 这一步先传 [fit]（**= 一直以来的行为** ✓）—— 等界面有了切换入口再让它可变 ✓。
    // 与 p_layoutImage 同一套单位：view 是 pt、frame 也换成 pt ✓（见那边的注释）
    CGFloat pxToPt = 1.0 / MAX(UIScreen.mainScreen.scale, 1.0);
    SharedKotlinPair *n = [SharedScreenTap.shared
        toFrameNormalizedViewW:(int32_t)self.bounds.size.width
                         viewH:(int32_t)self.bounds.size.height
                        frameW:(int32_t)(_screenW * pxToPt)
                        frameH:(int32_t)(_screenH * pxToPt)
                             x:(float)pt.x
                             y:(float)pt.y
                           fit:_fit ?: [SharedScreenFit fit]
                           offX:_offX
                           offY:_offY];
    // nil ＝ 这个点**落在黑边上** ✓ ⇒ 调用方**不要发** ✓
    //（"宁可不发，也不要在人家桌面上乱点" ✓ —— 与Server服务端"缺参数就丢掉、不猜坐标"同一条规矩 ✓）。
    if (n == nil) return CGPointMake(-1, -1);
    return CGPointMake([(SharedDouble *)n.first doubleValue], [(SharedDouble *)n.second doubleValue]);
}

- (void)p_sendControlJSON:(NSString *)json {
    if (!_inputEnabled) return;
    // **发输入也在共有层** ✓（它知道连接状态 ✓、也知道怎么重试 ✓）。
    //
    // ⚠️ **这里加一行 NSLog** ✗✓（2026-09-30 加 ✓，纯诊断 ✓）：
    // 为啥非加不可 ✗ —— 共有层那边的诊断走的是 Kotlin 的 `println` ✓，
    // 而**实测 Kotlin/Native 的 `println` 不上 iOS 统一日志** ✗✓（`[acp]` 一条都捞不到 ✓）⇒
    // **"报文到底发出去没有"在 Client客户端 这侧是【不可观测】的** ✗。
    // 这一行补上那个洞 ✓（它是 `p_sendControlJSON`，每一种输入都必经此处 ✓）。
    BOOL ok = [_channel sendInputJson:json ?: @""];
    NSLog(@"[AirControl] AirScreen 发输入（通道%@）：%@ ← %@",
          _channel == nil ? @"【没有】✗" : @"在 ✓",
          ok ? @"已入队 ✓" : @"【没入队】✗",
          json ?: @"");
}

- (void)p_onTap:(UITapGestureRecognizer *)g {
    NSLog(@"[AirControl] AirScreen 手势：tap ✓");
    // ⭐ **两种模式的分水岭** ✓（见 `docs/input-ux.md` §十九 ✓）：
    //   触摸模式 = **点哪儿点哪儿** ✓；光标模式 = **在【光标处】点击** ✓（**不是手指处** ✗）。
    //   后者正是触控板的手感 ✓ —— 手指只负责推光标 ✓，点下去的落点是光标所在 ✓。
    if (_cursorMode) {
        [self p_sendControlJSON:[[SharedScreenInputMessages shared] clickNx:_cursor.x ny:_cursor.y button:@"left"]];
        return;
    }
    CGPoint n = [self p_normalizedFromViewPoint:[g locationInView:self]];
    if (n.x < 0) {
        // ⚠️⚠️ **这一句是"控制帧一直是 0"的答案** ✗✓（2026-09-30 加日志 ✓）
        //
        // `p_normalizedFromViewPoint` 在"**这一点不在画面上**"时返回 `(-1,-1)` ✓
        //（那条规则本身是对的 ✓：「宁可不发，也不要在人家桌面上乱点」✓）。
        // 而**画面一帧都没来过** ⇒ `_screenW/_screenH` 是 **0** ✓ ⇒ 归一化必然越界 ✓
        // ⇒ **每一次点都被判成"黑边"** ✗✓ ⇒ **一条报文都不发** ✓。
        //
        // **实测链**（Client客户端侧日志 ✓）：`手势：tap ✓` 打了 ✓、而
        // `p_sendControlJSON` 里那句 `发输入` **一条都没有** ✗ ⇒ 就是断在这儿 ✓。
        // ⇒ **"控制帧 0"不是独立 bug，是"没有画面"的后果** ✓✓。
        NSLog(@"[AirControl] AirScreen 点被当成黑边 ⇒ 不发 ✗（屏幕尺寸 %ldx%ld —— 画面还没来过就是 0 ✓）",
              (long)_screenW, (long)_screenH);
        return;
    }
    // 消息**由共有层拼** ✓（字段名与Server服务端 `when (type)` 一字不差 ✓，两边共用同一份 ✓）
    [self p_sendControlJSON:[[SharedScreenInputMessages shared] clickNx:n.x ny:n.y button:@"left"]];
}

/// **双指拖 = 滚动** ✓✓（**光标模式下才有意义** ✓）。
///
/// ⚠️ 为什么光标模式要单独给滚动一条路 ✗✓：那条模式下**单指拖已经用来移光标了** ✓
/// （触控板惯例 ✓：单指移光标 ✓、双指滚动 ✓）——
/// 而**触摸模式下单指拖就是滚动** ✓，双指再来一遍会一次手势滚两份 ✗ ⇒ 所以这里直接返回 ✓。
///（决定见 `docs/input-ux.md` §十七／§十九 ✓ —— 这一条是【取代】原来"按住 500ms 才移光标"那个混合态 ✓。）
- (void)p_onTwoFingerPan:(UIPanGestureRecognizer *)g {
    NSLog(@"[AirControl] AirScreen 手势：双指 pan ✓");
    if (!_cursorMode) return;
    [self p_scrollFromPan:g];
}

/// **拖动 = 滚动** ✓（dy 用位移比例 ✓，往上拖 ⇒ 内容往下走 ⇒ dy 取负 ✓）。
///
/// ⚠️ **光标模式下它改走"移光标"** ✗✓ —— 见 `p_onPan` 里的分叉 ✓。
- (void)p_onPan:(UIPanGestureRecognizer *)g {
    if (g.state != UIGestureRecognizerStateChanged) return;
    NSLog(@"[AirControl] AirScreen 手势：单指 pan ✓（光标模式=%@）", _cursorMode ? @"是" : @"否");
    // ⭐⭐ **原始尺寸档：单指拖 = 拖动画布** ✓✓（2026-10-26 加 ✓，由 E2E 抓到 ✓）
    //
    // 为什么必须有它 ✗：ORIGINAL 是 1:1（画面通常比窗格**大**）✓ ⇒ 不让人拖，
    // 用户**只能看见中间一小块、而且一点办法都没有** ✗（E2E 实测：切到原始尺寸后
    // 画面被裁、手指拖下去却变成了"滚动远端"，本地画布纹丝不动 ✓）。
    // ⇒ 这一档里"拖"的语义**归本地画布** ✓（滚动远端请切回适应/铺满 ✓）。
    //
    // 算式与 p_layoutImage 对齐：left = (vw-dw)/2 - offX ✓
    // （offX 变大 = 画布往左跑 ✓）⇒ 手指往右拖，offX 要**减小** ✓；
    // 边界：|offX| ≤ (dw-vw)/2 ✓（到边就停，不会拖出空白 ✓）。
    if (_fit == [SharedScreenFit original] && !_cursorMode) {
        CGPoint t = [g translationInView:self];
        [g setTranslation:CGPointZero inView:self];
        CGFloat vw = self.bounds.size.width, vh = self.bounds.size.height;
        CGFloat pxToPt = 1.0 / MAX(UIScreen.mainScreen.scale, 1.0);
        CGFloat dw = (CGFloat)_screenW * pxToPt, dh = (CGFloat)_screenH * pxToPt;   // ORIGINAL：scale = 1
        CGFloat maxX = MAX(0.0, (dw - vw) / 2.0);
        CGFloat maxY = MAX(0.0, (dh - vh) / 2.0);
        _offX = MIN(maxX, MAX(-maxX, _offX - t.x));
        _offY = MIN(maxY, MAX(-maxY, _offY - t.y));
        [self p_layoutImage];
        NSLog(@"[AirControl] AirScreen 拖动画布：off=(%.1f,%.1f) 上限=(%.1f,%.1f)", _offX, _offY, maxX, maxY);
        return;
    }
    if (_cursorMode) {
        // ⭐ **手指当触控板：拖动 = 移动远端光标** ✓✓
        // ⚠️ 这一层只做两件平台的事 ✓：**读手指位移** ✓、**把结果发出去** ✓。
        //   增益／单步夹紧／边界／"真的变了才发"**全在共有层的 `ScreenCursor` 里** ✓（有单测钉着 ✓）。
        CGPoint t = [g translationInView:self];
        [g setTranslation:CGPointZero inView:self];
        if (self.bounds.size.width <= 0 || self.bounds.size.height <= 0) return;
        // 归一化增量 = 手指走了控件宽/高的几分之几 ✓（与指针坐标同一套归一化 ✓）
        BOOL moved = [_cursor dragDxNorm:(t.x / self.bounds.size.width)
                                  dyNorm:(t.y / self.bounds.size.height)];
        if (moved) {
            [self p_sendControlJSON:[[SharedScreenInputMessages shared] moveNx:_cursor.x ny:_cursor.y]];
        }
        return;
    }
    [self p_scrollFromPan:g];
}

/// 从一次 pan 里取出滚动量发出去 ✓（**触摸模式的单指、光标模式的双指都走它** ✓）。
- (void)p_scrollFromPan:(UIPanGestureRecognizer *)g {
    NSLog(@"[AirControl] AirScreen 手势：滚动 ✓");
    if (g.state != UIGestureRecognizerStateChanged) return;
    CGPoint n = [self p_normalizedFromViewPoint:[g locationInView:self]];
    if (n.x < 0) return;
    CGPoint t = [g translationInView:self];
    [g setTranslation:CGPointZero inView:self];
    // 把"视图里的像素位移"换算成"画面的比例位移" ✓（与归一化同一套几何 ✓）
    CGFloat pxToPt = 1.0 / MAX(UIScreen.mainScreen.scale, 1.0);
    CGFloat fw = _screenW * pxToPt, fh = _screenH * pxToPt;
    CGFloat scale = MIN(self.bounds.size.width / MAX(fw, 1), self.bounds.size.height / MAX(fh, 1));
    if (scale <= 0) return;
    CGFloat dy = -t.y / (fh * scale);
    if (fabs(dy) < 0.0005) return;          // 太小就别发 ✓（几十上百条会把日志冲垮 ✓，Server服务端也这么想 ✓）
    [self p_sendControlJSON:[[SharedScreenInputMessages shared] scrollNx:n.x ny:n.y dy:dy]];
}

/// 长按生效之后、还没开始拖时的**抖动阈值**（pt）✓。
///
/// ⚠️ 它和 Android 的 `touchSlop*2` **不是同一个数** ✓（单位是 pt vs px ✓）——
/// 但两边做的是同一件事："手指抖一下不算拖动" ✓。10pt 就是系统长按识别器的默认容许位移 ✓。
static const CGFloat kAirScreenDragSlop = 10.0;

/// **长按 = 右键 / 长按后拖 = 拖拽** ✓✓（2026-10-25 重写 ✓）。
///
/// ## 为什么原来没有右键 ✗✓
///
/// 原来 `.began` **立刻发 `down`** ✗ ✓ ⇒ 长按后没动就松手，远端收到的是一次
/// "按下又松开" = **左键** ✓ —— 而用户按住不放想要的恰恰是**右键菜单** ✗。
/// 这在本仓是一条真缺口：Server服务端**早就支持** `button:"right"` ✓
///（macOS/Windows 的 `HostInput` 都注入了 ✓），是两个Client客户端没发过 ✗。
///
/// ## 现在的三条规矩 ✓
///
/// 1. `.began` **只记落点** ✓ —— 一个字节都不发 ✗（按住看看不该在别人桌面上按一下 ✓）；
/// 2. `.changed` 里**第一次真的拖过阈值**才补发 `down` ✓（落点＝按下的地方 ✓），之后照旧 `move` ✓；
/// 3. `.ended`：拖过 ⇒ `up` ✓（不收尾远端会"粘键"✗）；**没拖过 ⇒ 右键** ✓。
///    光标模式下没有 `down/up`（单指拖由 `p_onPan` 移光标 ✓）⇒ 判据换成"手指动没动" ✓，
///    右键落在**光标处** ✓（触控板惯例 ✓，不是手指处 ✗）。
///
/// ⚠️ 判据本身在**共有层** `ScreenClickRule` ✓（与 Android 同一句 ✓）——
/// 这一端只负责把 UIKit 的状态翻译成"拖过没有" ✓。
- (void)p_onLongPressDrag:(UILongPressGestureRecognizer *)g {
    CGPoint loc = [g locationInView:self];
    switch (g.state) {
        case UIGestureRecognizerStateBegan: {
            CGPoint n = [self p_normalizedFromViewPoint:loc];
            if (n.x < 0) return;
            _dragStartView = loc;
            _dragN = n;
            _dragStarted = NO;
            _dragMoved = NO;
            [self p_note:@"长按 → 松手是右键，拖动是拖拽"];
            NSLog(@"[AirControl] AirScreen 长按生效 (%.3f,%.3f) —— 松手是右键，拖动才发 down", n.x, n.y);
            break;
        }
        case UIGestureRecognizerStateChanged: {
            if (hypot(loc.x - _dragStartView.x, loc.y - _dragStartView.y) > kAirScreenDragSlop) {
                _dragMoved = YES;
            }
            if (_cursorMode) return;      // 光标模式：长按只管右键（移光标归 p_onPan ✓）
            if (!_dragMoved) return;      // 还在抖：不按下（否则右键会变成隐形左键 ✗）
            if (!_dragStarted) {
                _dragStarted = YES;
                NSLog(@"[AirControl] AirScreen 拖拽真正开始 —— 补发 down (%.3f,%.3f)", _dragN.x, _dragN.y);
                [self p_sendControlJSON:[[SharedScreenInputMessages shared] downNx:_dragN.x ny:_dragN.y button:@"left"]];
            }
            CGPoint n = [self p_normalizedFromViewPoint:loc];
            if (n.x < 0) return;
            [self p_sendControlJSON:[[SharedScreenInputMessages shared] moveNx:n.x ny:n.y]];
            break;
        }
        case UIGestureRecognizerStateEnded: {
            if (_dragStarted) {
                // ⚠️ **松手必须发 `up`** ✗✓ —— 不发的话远端会一直以为按键还按着 ✓（然后就"粘"住了 ✓）。
                CGPoint n = [self p_normalizedFromViewPoint:loc];
                if (n.x < 0) n = _dragN;
                [self p_sendControlJSON:[[SharedScreenInputMessages shared] upNx:n.x ny:n.y button:@"left"]];
                NSLog(@"[AirControl] AirScreen 拖拽结束 ✓");
            } else if ([SharedScreenClickRule.shared longPressReleaseIsRightClickDragged:_dragMoved]) {
                CGFloat nx = _cursorMode ? _cursor.x : _dragN.x;
                CGFloat ny = _cursorMode ? _cursor.y : _dragN.y;
                NSLog(@"[AirControl] AirScreen 右键（长按松手，没拖）→ (%.3f,%.3f) 光标模式=%@",
                      nx, ny, _cursorMode ? @"是" : @"否");
                [self p_sendControlJSON:[[SharedScreenInputMessages shared] clickNx:nx ny:ny button:@"right"]];
                [self p_note:@"右键"];
            }
            _dragStarted = NO;
            _dragMoved = NO;
            break;
        }
        case UIGestureRecognizerStateCancelled:
        case UIGestureRecognizerStateFailed: {
            // 被系统收走：**只收尾已经按下的拖拽** ✓（没按下过就什么都不欠对面 ✓）
            if (_dragStarted) {
                [self p_sendControlJSON:[[SharedScreenInputMessages shared] upNx:_dragN.x ny:_dragN.y button:@"left"]];
            }
            _dragStarted = NO;
            _dragMoved = NO;
            break;
        }
        default:
            break;
    }
}

- (void)dealloc {
    if (_canvas) CGContextRelease(_canvas);
    // 视图没了 ⇒ 断掉共有通道 ✓（连接的生命周期归视图管 ✓，但**连接本身**在共有层 ✓）
    [_channel disconnect];
}

/**
 * **视图离开窗口就断流** ✓✓（2026-10-25 加 ✓，由 E2E 抓到 ✓）。
 *
 * ⚠️ 为什么不能只靠 `dealloc` ✗：Kuikly 在换布局/换窗格时会把旧视图从树上摘掉 ✓，
 * 但**它可能还被 retain 着**（桥/缓存）⇒ `dealloc` 迟迟不来 ⇒ 通道一直活着 ✓。
 * 实测证据：切到省流后服务端仍在打 `1470x956 @8fps 画质0.92`，同一时刻挂着三条流 ✓。
 * "离开窗口"是"它已经不在屏幕上"的**确定信号** ✓ ⇒ 在这里兜底断开 ✓。
 */
- (void)didMoveToWindow {
    [super didMoveToWindow];
    if (self.window == nil && _channel != nil) {
        NSLog(@"[AirControl] AirScreen 离开窗口 ⇒ 断开通道 ✓");
        [_channel disconnect];
        _channel = nil;
        _connectionKey = nil;
    }
}

#pragma mark - Kuikly 属性/方法

- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    // ⚠️ `frame` 也是走属性通道来的 ✓（Kuikly 不自己设 view.frame ✗）——
    // 上一轮在 `AirTerminal` 上栽过一次 ✓，这里一次写对 ✓。
    if ([propKey isEqualToString:@"frame"]) {
        CGRect f = [propValue isKindOfClass:[NSValue class]] ? [propValue CGRectValue] : CGRectZero;
        // ⚠️ **手势也在这儿补挂一次** ✗✓（2026-09-30 加 ✓）——
        // 这条路是 Kuikly **一定会走**的 ✓，而 `-init` 不一定被调 ✓（见 `p_setupGestures` 的注释 ✓）。
        [self p_setupGestures];
        dispatch_async(dispatch_get_main_queue(), ^{
            self.frame = f;
            [self setNeedsLayout];
            NSLog(@"[AirControl] AirScreen frame ← (%g,%g %gx%g) ｜ 父视图 %@ ｜ 可交互 %@ ｜ 兄弟 %lu",
                  f.origin.x, f.origin.y, f.size.width, f.size.height,
                  NSStringFromClass([self.superview class]),
                  self.userInteractionEnabled ? @"是" : @"否",
                  (unsigned long)self.superview.subviews.count);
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
    if ([propKey isEqualToString:@"inputEnabled"]) {
        _inputEnabled = [propValue isKindOfClass:[NSNull class]] ? YES : [propValue boolValue];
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
    // ⭐ 画面怎么放 ✓（走**既有的属性链** ✓，和 maxFps/quality 一样 ✓）——
    //   ⚠️ **取值只许由共有层的 `ScreenFit.wire()` 产出** ✗✓，这里**不写字符串字面量** ✓，
    //   还原也走共有层的 `fromWire` ✓（**一处定义、三处引用** ✓ —— 写歪一个字母的表现是
    //   "某一档静默失效"✗，没有报错 ✓）。
    else if ([propKey isEqualToString:@"fit"]) {
        _fit = [[SharedScreenFit companion] fromWireS:[propValue description]];
        [self p_layoutImage];
    }
    // ⭐ **画面滚到哪儿了** ✓（只有 ORIGINAL 那一档会非 0 ✓）。
    //   ⚠️ 状态在 Kuikly 那侧 ✓，这里只是"收到就用" ✓（见 `AirScreenAttr.offX` 的注释 ✓）。
    else if ([propKey isEqualToString:@"offX"]) { _offX = [propValue floatValue]; [self p_layoutImage]; }
    // ⚠️ **画质三根杠杆** ✗✓（2026-10-01 补 ✓ —— 以前**一个都没接** ✓，
    //   建通道时写死 1280/5/normal ⇒ **三档在 iOS 上从来没生效过** ✓）。
    //   ⚠️ 取值**只许由共有层的 `ScreenQualityLevel.levers()` 产出** ✓，
    //   这里**不写任何数字** ✓（写歪一个的表现是"某一档静默失效" ✓，没有报错 ✓）。
    else if ([propKey isEqualToString:@"maxWidth"]) _maxWidth = [propValue intValue];
    else if ([propKey isEqualToString:@"maxFps"])   _maxFps = [propValue intValue];
    else if ([propKey isEqualToString:@"quality"])  _quality = [propValue description];
    else if ([propKey isEqualToString:@"offY"]) { _offY = [propValue floatValue]; [self p_layoutImage]; }
    else return;
    [self p_maybeConnect];
}

/// ⚠️ 签名必须是 `params:callback:` ✓（上一轮在 `AirTerminal` 上写错成 `args:` ✗ ⇒ 方法一次都没被调用 ✓）。
///
/// ## ⚠️⚠️ 这里原来是**空实现** ✗✓（2026-09-30 补 ✓ —— 用户第 7 条②的另一面 ✓）
///
/// 原来整个方法体只有 `if (callback) callback(@{});` ✗ ⇒ **共有层递过来什么都当没看见** ✓。
/// 而共有层（`AirScreen.kt:105`）和 Android（`AirScreenRenderView.kt:336` 起）**两边都是通的** ✓
/// ⇒ 只有 iOS 这端是空的 ✓ —— 正是本仓那条"**搬了就必须接上**" ✗✓。
///
/// **实测后果** ✓：iOS 上「请 Server服务端打开屏幕录制设置页」点了**毫无反应** ✗ ——
/// 而 Android 那边的注释写着它是「**采集缺权限时用户唯一的出路**」✓
///（采集缺权限 → 画面出不来 → 用户唯一能自救的动作就是"去那台电脑上开权限" ✓）。
///
/// ⚠️ **`inputMode`（触摸／光标）【有意不在这里补】** ✗✓：
/// 它必须**连手势一起改** ✓（拖动＝移动光标 ✗、点＝在光标处点击 ✗），
/// 而**只存一个布尔、没人用**，会比不补更糟 ✗ —— 那正是"看着接上了、其实还是不动" ✓。
/// ⇒ 它与 iOS 的手势分支**一起做**（下一步 ✓）。
- (void)hrv_callWithMethod:(NSString *)method
                    params:(NSString *)params
                  callback:(KuiklyRenderCallback)callback {
    if ([method isEqualToString:@"key"]) {
        // ⚠️⚠️ **这个分支原来【根本不存在】** ✗✓（2026-10-26 补 ✓，由 E2E 抓到 ✓）：
        //   共有层 `AirScreen.sendKey()` 发的是 `callMethod("key", payload)` ✓，
        //   而 iOS 这边只认 keyframe/inputMode/screen-permission/input-permission ✗
        //   ⇒ 屏幕上那排按键（ESC / TAB / CTRL / 方向 / END / PGUP / 历史）
        //   **在 iOS 上点了等于没点** ✓（实测：服务端没有任何按键日志、远端也没反应 ✓）。
        //   Android 一直在实现它（`"key" -> …`）⇒ **又是"同一份共有层、两端不一致"** ✓。
        //
        // 载荷两种形态（与 Android 逐字一致 ✓）：裸名字 `"TAB"`，或
        // `{"name":"TAB","mods":["shift"]}` ✓；发给服务端的是
        // `{"type":"key","name":"TAB","mods":[...]}` ✓。
        NSString *raw = params ?: @"";
        NSString *name = raw;
        NSMutableArray<NSString *> *mods = [NSMutableArray array];
        if ([raw hasPrefix:@"{"]) {
            NSData *pd = [raw dataUsingEncoding:NSUTF8StringEncoding];
            id obj = pd ? [NSJSONSerialization JSONObjectWithData:pd options:0 error:NULL] : nil;
            if ([obj isKindOfClass:[NSDictionary class]]) {
                NSDictionary *dict = (NSDictionary *)obj;
                id n = dict[@"name"];
                name = [n isKindOfClass:[NSString class]] ? (NSString *)n : @"";
                id ms = dict[@"mods"];
                if ([ms isKindOfClass:[NSArray class]]) {
                    for (id m in (NSArray *)ms) {
                        if ([m isKindOfClass:[NSString class]]) [mods addObject:(NSString *)m];
                    }
                }
            } else {
                name = @"";
            }
        }
        if (name.length > 0) {
            NSMutableDictionary *msg = [NSMutableDictionary dictionary];
            msg[@"type"] = @"key";
            msg[@"name"] = name;
            if (mods.count > 0) msg[@"mods"] = mods;
            NSData *jd = [NSJSONSerialization dataWithJSONObject:msg options:0 error:NULL];
            NSString *json = jd ? [[NSString alloc] initWithData:jd encoding:NSUTF8StringEncoding] : nil;
            NSLog(@"[AirControl] AirScreen 按键 → Server服务端 %@%@", name,
                  mods.count ? [NSString stringWithFormat:@"（修饰键 %@）", [mods componentsJoinedByString:@","]] : @"");
            if (json) [self p_sendControlJSON:json];
        }
    } else if ([method isEqualToString:@"keyframe"]) {
        // 请 Server服务端**立刻补一帧** ✓（画面卡住时用户唯一的自救动作 ✓，与 Android 同名同义 ✓）
        [self p_sendControlJSON:@"{\"type\":\"keyframe\"}"];
    } else if ([method isEqualToString:@"inputMode"]) {
        // ⭐ **触摸 / 光标模式** ✓✓（与 Android 同名同义 ✓，见 `docs/input-ux.md` §十七／§十九 ✓）。
        // 参数形如 `{"cursor":true}` ✓。
        //
        // ⚠️ **切模式时把影子光标放回正中** ✗✓（`reset` ✓）——
        // 否则"上一条连接／上一次会话留下的坐标"会被带过来 ✓，
        // 而下一次拖动的**起点就是错的** ✗（表现：一拖光标就飞过去 ✗）。
        BOOL on = NO;
        NSData *d = [params dataUsingEncoding:NSUTF8StringEncoding];
        if (d) {
            id obj = [NSJSONSerialization JSONObjectWithData:d options:0 error:NULL];
            if ([obj isKindOfClass:[NSDictionary class]]) {
                id v = [(NSDictionary *)obj objectForKey:@"cursor"];
                if ([v isKindOfClass:[NSNumber class]]) on = [v boolValue];
            }
        }
        _cursorMode = on;
        [_cursor reset];
        NSLog(@"[AirControl] AirScreen 输入模式 → %@", on ? @"光标（拖动 = 移光标 · 双指滚 · 点 = 左键 · 长按松手 = 右键）" : @"触摸（点哪点哪 · 长按松手 = 右键 · 拖 = 滚动）");
    } else if ([method isEqualToString:@"screen-permission"]) {
        // 请 Server服务端打开「屏幕录制」设置页 ✓ —— **采集缺权限时用户唯一的出路** ✓
        //（开关在那台电脑上 ✓；手机这边做什么都没用 ✓）
        NSLog(@"[AirControl] 请 Server服务端打开屏幕录制权限设置页");
        [self p_sendControlJSON:@"{\"type\":\"screen-permission\"}"];
    } else if ([method isEqualToString:@"input-permission"]) {
        // 同上，但那条是「辅助功能」✓（两条各开各的 ✓，不指错门 ✓）
        NSLog(@"[AirControl] 请 Server服务端打开输入权限设置页");
        [self p_sendControlJSON:@"{\"type\":\"input-permission\"}"];
    }
    // ⚠️ 认不出的 method **照样回声** ✓（保持与以前一致 ✓，也让共有层知道"收到了" ✓）
    if (callback) callback(@{});
}

#pragma mark - 连接

- (void)p_maybeConnect {
    if (_host.length == 0 || _port <= 0) return;
    if (_token.length == 0 && _pin.length == 0) return;   // 凭据：令牌或一次性码 ✓

    // **连接身份 ＝ 地址 ＋ 凭据** ✓ —— 这个判断也在共有层（`ScreenChannel.identity` ✓），
    // 这里只负责"要不要新建一个通道" ✓。
    // ⚠️⚠️ **键里必须含三根画质杠杆** ✗✓（2026-10-25 加 ✓，由 E2E 抓到 ✓）：
    //   原来只比「地址 + 凭据」⇒ 切档时 key 不变 ⇒ 走"复用"分支 ⇒ 新杠杆不生效 ✗
    //   （或者页面重建视图 ⇒ 新视图建新流、旧视图的流没人关 ⇒ 多条 /screen 并行 ✓）。
    //   把 w/fps/q 并进 key ⇒ 同一视图上换档 ⇒ 走下面的"换通道"分支：
    //   **先 disconnect 旧的，再建新的** ✓（服务端同一时刻只有一条 ✓）。
    NSString *key = [NSString stringWithFormat:@"%@:%ld|pin=%@|token=%@|w=%d|fps=%d|q=%@",
                                               _host, (long)_port, _pin ?: @"", _token ?: @"",
                                               _maxWidth, _maxFps, _quality ?: @"normal"];
    if ([key isEqualToString:_connectionKey] && _channel != nil) {
        // ⭐ **复用** ✓（2026-09-30 加日志 ✓）—— 这条能回答"到底有没有开出第二条通道" ✗✓
        //   （真机上出现过 `/screen attach` 两条、收到能力两次 ✓，而"报文写进哪条"靠读代码推不出来 ✓）。
        NSLog(@"[AirControl] AirScreen 通道复用（key=%@）✓", key);
        return;
    }
    if (_channel != nil) {
        // ⭐ **换通道** ✓ —— 只在【身份变了】时才走到这儿 ✓（键里含 pin 与 token ✓）
        NSLog(@"[AirControl] AirScreen 换通道：key %@ → %@ ✓（旧的先关 ✓）", _connectionKey, key);
    }
    [_channel disconnect];
    _connectionKey = key;

    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/screen（凭据：%@）…", _host, (long)_port,
                                            _token.length ? @"令牌" : @"一次性码"]];
    __weak typeof(self) weakSelf = self;
    // ⚠️⚠️ **把真正发出去的三根杠杆打出来** ✗✓（2026-10-01 加 ✓，纯诊断 ✓）——
    //   这是"iOS 到底有没有接上画质三档"的**唯一现成判据** ✓：
    //   模拟器上没有真机那种顶部状态行 ✓，而 attach 参数只有服务端日志有 ✓
    //   ⇒ **两端对不上时，要有句话能立刻说明是哪一头错了** ✓。
    NSLog(@"[AirControl] AirScreen 建通道用的画质杠杆：maxWidth=%d maxFps=%d quality=%@ ✓",
          _maxWidth, _maxFps, _quality ?: @"(nil)");
    _channel = [[SharedScreenChannel alloc]
        initWithHost:_host
                port:(int32_t)_port
                 pin:_pin ?: @""
            deviceId:_deviceId ?: @""
               token:_token ?: @""
            // ⚠️ **用页面发下来的值** ✗✓（不再写死 ✓）—— 见 `_maxWidth` 那段注释 ✓。
            //   默认值在 init 里给（与老行为逐字一致 ✓）。
            maxWidth:_maxWidth
              maxFps:_maxFps
             quality:_quality ?: @"normal"
             onFrame:^(SharedScreenProtocolFrame *f) {
                 // ⚠️ Kuikly/Kotlin 的 lambda 映射成 **ObjC block** ✓ ⇒ 桥的形状很自然 ✓。
                 //    ⚠️ 这个 block 在**共有层的协程线程**上被调 ✓ —— 所以里面**只做**两件事：
                 //    把数据转成 NSData ✓、然后**跳回主线程**再碰 UIKit ✓（UIKit 的规矩 ✓）。
                 __strong typeof(weakSelf) self = weakSelf;
                 if (self == nil) return;
                 [self p_onSharedFrame:f];
             }
        onCapability:^(NSString *json) {
            __strong typeof(weakSelf) self = weakSelf;
            if (self == nil) return;
            dispatch_async(dispatch_get_main_queue(), ^{ [self p_onTextMessage:json]; });
        }
            onStatus:^(SharedScreenChannelScreenChannelStatus *st) {
                __strong typeof(weakSelf) self = weakSelf;
                if (self == nil) return;
                // ⚠️ **不要拿它去刷界面提示** ✗✓（页面的 `screenHasFrame` 会被普通状态打回 false ✓，
                //    这个坑踩过 ✓）。这里只记日志 ✓（`p_note` 就是 NSLog ✓，它**不回调页面** ✓）。
                [self p_note:[NSString stringWithFormat:@"通道状态：%@", st.name]];

                // ⭐⭐ **而"连上了"这一句【必须】告诉页面** ✗✓（2026-09-30 补 ✓）
                //
                // ## 原来为什么不发 ✗（那次是对的，但结论下早了 ✓）
                //
                // 那次踩的坑是"**随便什么状态都往页面推**"✗ —— 而页面收到普通状态会把
                // `screenHasFrame` 打回 false ✓ ⇒ 画面已经在放了、说明块却又冒出来 ✓。
                // ⇒ 当时的修法是"**干脆什么都不发**"✗✓ —— **把洗澡水和孩子一起倒了** ✓。
                //
                // ## 不发会怎样 ✗（真机量出来的 ✓）
                //
                // 页面里有一段「**通道刚连上 ⇒ 等帧的计时与'见过帧'都归零**」✓，
                // 判据是 `it.startsWith("屏幕已连接")` ✗ —— 而 **iOS 从来没发过那句话** ✗✓
                // ⇒ **那段归零在 iOS 上一次都没生效过** ✓ ⇒ `screenWaited` 一直背着
                // "进视图起 8 秒"那笔账 ⇒ **说明块照常准时上位** ✗
                // ⇒ **用户第 7 条**（「点了能看到画面，过一会又断开」✓）。
                //
                // ## 现在 ✗✓
                //
                // **只发"连上了"这一种** ✓（不推 CONNECTING/DISCONNECTED ✓ —— 那正是当年踩的坑 ✓），
                // 而且**那句话由共有层的 `ScreenStatusText` 产出** ✓
                // ⇒ 与 Android **一字不差** ✓（原来两端各写一份，然后漂移了 ✗✓）。
                if ([st.name isEqualToString:@"CONNECTED"]) {
                    [self p_fireStatus:[[SharedScreenStatusText shared]
                                           channelConnectedHost:_host
                                                           port:(int32_t)_port]];
                }
            }];
    NSLog(@"[AirControl] AirScreen 新通道已建（凭据：%@）✓",
          _token.length ? @"令牌" : @"一次性码");
    [_channel connect];
}

#pragma mark - 能力消息（文本帧）

/// Server服务端 attach 时推的能力（`{"type":"input", …}` ✓）——**原样转给页面** ✓。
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

- (void)p_onSharedFrame:(SharedScreenProtocolFrame *)f {
    // 共有层已经**解好帧**了 ✓（大端、JSON 头、块 —— 全在 `ScreenProtocol` ✓，还有单测钉着 ✓）。
    // 这里只做**跨语言的数据交接** ✓：Kotlin `ByteArray` ⇒ `NSData`（逐字节 ✓，KMP 标准动作 ✓）。
    SharedScreenProtocolHeader *h = f.header;
    if (h.width <= 0 || h.height <= 0) return;
    _screenW = h.width; _screenH = h.height;
    NSArray *tiles = h.tiles;
    // ★ **0 块 = 心跳，不是坏帧** ✓✓（这条踩过 ✓，所以专测钉着 ✓）—— 数一下就走 ✓，别当没画面 ✗。
    if (tiles.count == 0) { _keepAliveCount++; return; }
    NSData *payload = ACDataFromKotlinBytes(f.payload);
    [self p_drawTiles:tiles payload:payload head:h];
}

- (void)p_onFrameUnused:(NSData *)data {
    // ⚠️⚠️ **解析在共有层** ✓✓（2026-09-30 拽回来 ✓）——
    // 这一段原来是**我在这儿手写的** ✗（大端读长度 ✓、切 JSON 头 ✓、数块 ✓），
    // 而 Android 那边有一份一模一样的 ✗，Server服务端还有第三份 ✓ ⇒ **一个协议三份实现** ✓。
    // 现在只调 `ScreenProtocol.parse` ✓ —— 它与Server服务端 `pack()` **逐字对齐** ✓，还有单测钉着 ✓
    //（`ScreenProtocolTest` ✓：大端 ✓、**0 块帧是心跳不是坏帧** ✓ —— 后者正是踩过的坑 ✓）。
    //
    // **本方法剩下的唯一职责**：把 `NSData` 递给共有层 ✓（Kotlin 侧收 `ByteArray` ✓，
    // 所以这里要做一次**逐字节拷贝** ✓ —— 这是 KMP 互操作的标准动作 ✓，不是逻辑 ✓）。
    SharedScreenProtocol *proto = [SharedScreenProtocol shared];
    SharedScreenProtocolFrame *f = [proto parseBytes:ACKotlinBytesFromData(data)];
    if (f == nil) {
        [self p_note:@"收到一帧但解不开（当坏帧丢掉）"];
        return;
    }
    SharedScreenProtocolHeader *h = f.header;
    NSInteger w = h.width, hh = h.height;
    if (w <= 0 || hh <= 0) return;
    _screenW = w; _screenH = hh;

    // ★ **0 块 = 心跳，不是坏帧** ✓✓（见 `ScreenProtocol` 的注释 ✓）—— 数一下就走 ✓，别断连接 ✗。
    NSArray *tiles = h.tiles;
    if (tiles.count == 0) {
        _keepAliveCount++;
        return;
    }
    [self p_drawTiles:tiles payload:ACDataFromKotlinBytes(f.payload) head:h];
}

- (void)p_drawTiles:(NSArray *)tiles payload:(NSData *)payload head:(SharedScreenProtocolHeader *)head {
    NSInteger w = head.width, h = head.height;
    BOOL full = head.full;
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
        for (SharedScreenProtocolTile *t in tiles) {
            NSInteger off = t.off, len = t.len;
            if (off < 0 || len <= 0 || off + len > (NSInteger)payload.length) continue;
            NSData *jpeg = [NSData dataWithBytes:pb + off length:len];
            UIImage *img = [UIImage imageWithData:jpeg];
            if (img == nil) continue;
            // ⚠️ **画布的 y 轴朝上** ✗✓（CoreGraphics 的规矩 ✓）——
            // Server服务端给的 y 是**从上往下**的屏幕坐标 ✓ ⇒ 要翻一下 ✓，
            // 否则画面会**上下颠倒** ✓（这类错很难一眼看出来 ✓）。
            CGFloat x = t.x;
            CGFloat y = t.y;
            CGFloat tw = t.w;
            CGFloat th = t.h;
            CGContextDrawImage(self->_canvas,
                               CGRectMake(x, h - y - th, tw, th), img.CGImage);
        }
        CGImageRef out = CGBitmapContextCreateImage(self->_canvas);
        if (out) {
            self->_image.image = [UIImage imageWithCGImage:out];
            CGImageRelease(out);
            [self p_layoutImage];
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
        //（实测：Server服务端明明推了 20 帧 ✓，界面上却写着"一帧都没送过来" ✓）。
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
/// ⚠️ 为什么必须有 ✗✓：Server服务端那边**会在几秒后主动 detach** ✓
///（实测两次都是 `20 帧 / 4.2 秒` 后 `/screen detach` ✓）。
/// 没有自动重连的话，画布就**停在最后一帧或者干脆空着** ✗✓（正是用户报的第 7 条 ✓）。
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

#pragma mark - 截图：`data:` URI 图片加载（Kuikly expand 回调）

/// ⚠️⚠️ **Kuikly 的 `Image` 在 iOS 上不会自己加载任何 URL** ✗✓（2026-10-26 由 E2E 抓到 ✓）：
/// `KRImageView setImageWithUrl:` 在"没人注册 expand 回调"时**直接 `NSAssert(0, …)`** ✓
/// ⇒ App 里**任何 `Image(src = …)` 都会把进程打死** ✗。
/// 实测现场：点「现在截屏」→ 服务端 `<- ScreenshotReq` → 截图一回到页面就崩 ✓，
/// 崩溃报告：`NSInternalInconsistencyException: should expand hr_setImageWithUrl:forImageView:` ✓。
///
/// 截图用的是 `data:image/png;base64,…` ✓ —— 这里把它解成 UIImage 直接设上去 ✓；
/// **不是 `data:image/` 的一律 `return NO`** ✓（不处理，也不会再崩 ✓）。
///
/// 为什么放这个文件：`iosApp` 的 Xcode 工程不是"文件夹自动同步"型 ✗，
/// 新建 .m 要手改 pbxproj（四处）✓ —— 为一个 60 行的加载器动工程文件不划算 ✓。
@interface AirDataImageLoader : NSObject <KuiklyRenderComponentExpandProtocol>
@end

@implementation AirDataImageLoader

+ (void)load {
    // `+load` 早于任何页面创建 ✓，注册一次就够（Kuikly 内部只存一个 handler ✓）
    [KuiklyRenderBridge registerComponentExpandHandler:(id)[AirDataImageLoader new]];
}

- (BOOL)hr_setImageWithUrl:(NSString *)url forImageView:(UIImageView *)imageView {
    if (![url isKindOfClass:[NSString class]] || ![url hasPrefix:@"data:image/"]) return NO;
    NSRange comma = [url rangeOfString:@","];
    if (comma.location == NSNotFound) return NO;
    NSString *meta = [url substringToIndex:comma.location];
    NSString *payload = [url substringFromIndex:comma.location + 1];
    NSData *data = nil;
    if ([meta containsString:@"base64"]) {
        data = [[NSData alloc] initWithBase64EncodedString:payload
                                                   options:NSDataBase64DecodingIgnoreUnknownCharacters];
    } else if ([payload stringByRemovingPercentEncoding]) {
        data = [[payload stringByRemovingPercentEncoding] dataUsingEncoding:NSUTF8StringEncoding];
    }
    UIImage *image = data.length ? [UIImage imageWithData:data] : nil;
    if (image) {
        imageView.image = image;
        return YES;
    }
    NSLog(@"[AirControl] 截图 data: URI 解不开（%lu 字节）", (unsigned long)data.length);
    return YES;   // 认领了这条 URL ✓（只是没图 ✓），别再让 Kuikly 断言
}

@end
