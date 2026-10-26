// AirControl 屏幕采集原生 shim（macOS / ScreenCaptureKit）
// ScreenCaptureKit 是 ObjC API，JVM 侧 JNA 调不了，故包一层 C ABI。
#import <Foundation/Foundation.h>
#import <ScreenCaptureKit/ScreenCaptureKit.h>
#import <CoreGraphics/CoreGraphics.h>
#import <CoreVideo/CoreVideo.h>

typedef struct {
    uint8_t *data;       // BGRA 小端；由本库持有，**下次调用前有效**
    int32_t  width;
    int32_t  height;
    int32_t  bytesPerRow;
} ACFrame;

static SCDisplay            *gDisplay = nil;
static SCContentFilter      *gFilter  = nil;
static SCStreamConfiguration *gConfig = nil;
static uint8_t              *gBuf = NULL;
static size_t                gCap = 0;

int32_t ac_capture_init(int32_t maxWidth) {
    if (@available(macOS 14.0, *)) {
        __block SCDisplay *found = nil;
        __block NSError *failure = nil;
        dispatch_semaphore_t sem = dispatch_semaphore_create(0);
        [SCShareableContent getShareableContentWithCompletionHandler:
            ^(SCShareableContent *content, NSError *err) {
                if (content) found = content.displays.firstObject;
                failure = err;
                dispatch_semaphore_signal(sem);
            }];
        if (dispatch_semaphore_wait(sem, dispatch_time(DISPATCH_TIME_NOW, 15 * NSEC_PER_SEC)) != 0) return 4;
        if (!found) { gDisplay = nil; return failure ? 2 : 1; }
        gDisplay = found;

        // ⚠️⚠️ **SCDisplay 的 width/height 是【点】，不是像素** ✗✓（2026-10-26 修 ✓）：
        //   实测：2940×1912 的 Retina 桌面被按 1470×956 抓下来 ✓ ⇒ **原画天生只有一半分辨率** ✗
        //   （这正是"原画也不清晰"的一条根因 ✓，见 e2e/runs #7）。
        //   ⇒ 用 CGDisplayPixelsWide/High 拿**真实像素** ✓；拿不到才退回点 ✓。
        // 尺寸在 init 时定一次：手机屏不需要全分辨率，按 maxWidth 等比缩小
        // ⚠️ 这里**先用 SCDisplay 的点尺寸**（= 一直以来的行为 ✓，实测能采到画面 ✓）。
        //   「取 Retina 真像素（2940）」的尝试失败过：SCScreenshotManager 报
        //   "Can't create cache file!"（2026-10-26，见 e2e/runs）⇒ 先回退，
        //   等找到正确的高分采集路径再上（`docs`/下一轮）。
        // 先按显示模式的**真实像素**取（Retina 上 SCDisplay.width 是点 ⇒ 只有一半）；
        // 拿不到模式像素再退回点尺寸 ✓。
        size_t w = 0, h = 0;
        CGDisplayModeRef dmode = CGDisplayCopyDisplayMode(gDisplay.displayID);
        if (dmode) {
            w = (size_t)CGDisplayModeGetPixelWidth(dmode);
            h = (size_t)CGDisplayModeGetPixelHeight(dmode);
            CGDisplayModeRelease(dmode);
        }
        if (w == 0 || h == 0) { w = (size_t)gDisplay.width; h = (size_t)gDisplay.height; }
        if (maxWidth > 0 && (size_t)maxWidth < w) {
            h = (size_t)((double)h * (double)maxWidth / (double)w);
            w = (size_t)maxWidth;
        }
        gFilter = [[SCContentFilter alloc] initWithDisplay:gDisplay excludingWindows:@[]];
        gConfig = [[SCStreamConfiguration alloc] init];
        gConfig.width  = w;
        gConfig.height = h;
        gConfig.pixelFormat = kCVPixelFormatType_32BGRA;
        gConfig.showsCursor = YES;
        gConfig.queueDepth = 1;
        return 0;
    }
    return 3;
}

int32_t ac_screen_permission(void) { return CGPreflightScreenCaptureAccess() ? 1 : 0; }
int32_t ac_capture_width(void)  { return gConfig ? (int32_t)gConfig.width  : 0; }
int32_t ac_capture_height(void) { return gConfig ? (int32_t)gConfig.height : 0; }

int32_t ac_capture_frame(ACFrame *out) {
    if (!gFilter || !gConfig || !out) return 1;
    __block CGImageRef image = NULL;
    dispatch_semaphore_t sem = dispatch_semaphore_create(0);
    [SCScreenshotManager captureImageWithFilter:gFilter configuration:gConfig
        completionHandler:^(CGImageRef img, NSError *err) {
            if (img) image = CGImageRetain(img);
            dispatch_semaphore_signal(sem);
        }];
    if (dispatch_semaphore_wait(sem, dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC)) != 0) return 5;
    if (!image) return 2;

    size_t w = CGImageGetWidth(image), h = CGImageGetHeight(image), bpr = w * 4;
    if (gCap < bpr * h) {
        uint8_t *nb = realloc(gBuf, bpr * h);
        if (!nb) { CGImageRelease(image); return 6; }
        gBuf = nb; gCap = bpr * h;
    }
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGContextRef ctx = CGBitmapContextCreate(gBuf, w, h, 8, bpr, cs,
        kCGBitmapByteOrder32Little | kCGImageAlphaPremultipliedFirst);
    CGColorSpaceRelease(cs);
    if (!ctx) { CGImageRelease(image); return 7; }
    CGContextDrawImage(ctx, CGRectMake(0, 0, (CGFloat)w, (CGFloat)h), image);
    CGContextRelease(ctx);
    CGImageRelease(image);

    out->data = gBuf; out->width = (int32_t)w; out->height = (int32_t)h; out->bytesPerRow = (int32_t)bpr;
    return 0;
}
