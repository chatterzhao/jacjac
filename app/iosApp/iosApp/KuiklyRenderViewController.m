// ⚠️⚠️ **这一行是 SPM 接入必需的** ✗✓（2026-09-30 加，CocoaPods 时代不需要 ✓）。
//
// 下面两句是 `#import <OpenKuiklyIOSRender/某某.h>` 的**模块内写法** ✓ ——
// 它只有在"这个模块已经被导入"的前提下才解析得了 ✓。
// CocoaPods 会把那些头**摆成一个真目录** `Pods/Headers/Public/OpenKuiklyIOSRender/…` ✓，
// 于是这种写法直接按**路径**就找到了 ✓；而 SwiftPM 走的是 `publicHeadersPath: "include"` ✓，
// Xcode 给它生成的是**一张 umbrella modulemap** ✓（根本没有同名目录 ✗）⇒ 按路径找必然失败 ✓
//（实测：`file not found` ✓，而且把 modulemap 所在目录加进 `-I` 也没用 ✗ —— 路径确实进去了 ✓，
//  但写成 `<模块/头>` 就必须先让它知道"有这么个模块" ✓）。
@import OpenKuiklyIOSRender;
#import "KuiklyRenderViewController.h"
#import "UINavigationController+FDFullscreenPopGesture.h"
// ⚠️⚠️ **原来这里还有两行 `#import <OpenKuiklyIOSRender/某某.h>`，2026-09-30 删掉了** ✗✓
//
// 它们**本来就是多余的** ✓：上面那句 `@import OpenKuiklyIOSRender;` 已经把整个模块
//（连同 `KuiklyRenderViewControllerBaseDelegator` / `KuiklyRenderContextProtocol` 这些声明 ✓）
// 全引进来了 ✓ —— 再写一遍 `<模块/头.h>` 只是重复 ✓，而且在 **SPM 下必然失败** ✗✓：
// 那种写法在模块外是**按路径**解析的 ✓，而 SPM 生成的是 umbrella modulemap ✓、
// **根本没有** `OpenKuiklyIOSRender/` 这个目录 ✗（详见 app/iosApp/README.md「当前卡点」✓）。
//
// ⇒ 结论 ✓：**SPM 接入时，模块内的头不要用 `<模块/头.h>` 那种写法** ✗ ——
//   一句 `@import 模块名;` 就够 ✓（CocoaPods 时代能那么写，是因为它把头摆成了真目录 ✓）。

#define HRWeakSelf __weak typeof(self) weakSelf = self;
@interface KuiklyRenderViewController()<KuiklyRenderViewControllerBaseDelegatorDelegate>

@property (nonatomic, strong) KuiklyRenderViewControllerBaseDelegator *delegator;

@end

@implementation KuiklyRenderViewController {
    NSDictionary *_pageData;
}

- (instancetype)initWithPageName:(NSString *)pageName pageData:(NSDictionary *)pageData {
    if (self = [super init]) {
        pageData = [self p_mergeExtParamsWithOriditalParam:pageData];
        _pageData = pageData;
        _delegator = [[KuiklyRenderViewControllerBaseDelegator alloc] initWithPageName:pageName pageData:pageData];
        _delegator.delegate = self;
    }
    return self;
}

- (void)viewDidLoad {
    [super viewDidLoad];
    self.fd_prefersNavigationBarHidden = YES;
    self.view.backgroundColor = [UIColor whiteColor];
    [_delegator viewDidLoadWithView:self.view];
    [self.navigationController setNavigationBarHidden:YES animated:NO];

}

- (void)viewDidLayoutSubviews {
    [super viewDidLayoutSubviews];
    [_delegator viewDidLayoutSubviews];

}

- (void)viewWillAppear:(BOOL)animated {
    [super viewWillAppear:animated];
    [_delegator viewWillAppear];
    [self.navigationController setNavigationBarHidden:YES animated:NO];
}

- (void)viewDidAppear:(BOOL)animated {
    [super viewDidAppear:animated];
    [_delegator viewDidAppear];
    [self.navigationController setNavigationBarHidden:YES animated:NO];
}

- (void)viewWillDisappear:(BOOL)animated {
    [super viewWillDisappear:animated];
    [_delegator viewWillDisappear];
}

- (void)viewDidDisappear:(BOOL)animated {
    [super viewDidDisappear:animated];
    [_delegator viewDidDisappear];
}

#pragma mark - private

- (NSDictionary *)p_mergeExtParamsWithOriditalParam:(NSDictionary *)pageParam {
    NSMutableDictionary *mParam = [(pageParam ?: @{}) mutableCopy];

    return mParam;
}

#pragma mark - KuiklyRenderViewControllerDelegatorDelegate

- (UIView *)createLoadingView {
    UIView *loadingView = [[UIView alloc] init];
    loadingView.backgroundColor = [UIColor whiteColor];
    return loadingView;
}

- (UIView *)createErrorView {
    UIView *errorView = [[UIView alloc] init];
    errorView.backgroundColor = [UIColor whiteColor];
    return errorView;
}

- (void)fetchContextCodeWithPageName:(NSString *)pageName resultCallback:(KuiklyContextCodeCallback)callback {
    if (callback) {
        // ⚠️⚠️ **这里返回的是「框架名」，必须与 Gradle 侧的 `baseName` 一字不差** ✗✓
        //（2026-09-30 修 —— 这是 iOS 起不来的真因 ✓）。
        //
        // 现场 ✓：照样板写 `@"shared"`（小写 ✓）⇒ 启动直接崩 ✓：
        //     *** Terminating app due to uncaught exception 'NSInternalInconsistencyException',
        //         reason: 'entry未实现该方法，请check下entry文件'
        //     栈：KuiklyRenderFrameworkContextHandler initWithContext:contextParam:
        //         ← KuiklyRenderCore initWithRootView:contextCode:contextParam:param:
        // ⇒ **Kuikly 拿这个名字去找入口类** ✓，找不到就抛这句 ✓。
        //
        // ⚠️ 样板那边为什么是小写 ✓：它的 Podfile 写的是 `pod 'shared'` ✓，
        //    框架名就是小写 `shared` ✓；而本项目的 `baseName = "Shared"`（大写 ✓，
        //    见 `app/shared/build.gradle.kts` ✓）⇒ **这里必须跟着大写** ✓。
        // ⇒ 两边改名时**要一起改** ✗（Gradle 的 baseName ✓ ↔ 这一行 ✓ ↔ Swift 的 `import` ✓）。
        // ⚠️⚠️ **这里直接同步回调是对的 —— 别改成切主队列** ✗✓（2026-09-30 试过又撤回 ✓）
        //
        // 我一度以为"连上就崩"是因为这里同步回调 ✗，于是改成
        //     dispatch_async(dispatch_get_main_queue(), ^{ callback(@"Shared", nil); });
        // **结果照崩不误** ✗✓ —— 然后去读了那个断言的判据才明白方向反了 ✓：
        //     + (BOOL)isContextQueue {
        //         return gContextThread != nil && NSThread.currentThread == gContextThread;
        //     }
        // ⇒ 它要的 **`gContextThread` 是 Kuikly 自己起的一条线程** ✗✓
        //   （`+[KuiklyRenderThreadManager p_contextThreadMain]` ✓）——
        //   **既不是主线程，也不是随便哪条后台线程** ✗✗。
        // ⇒ 切到主队列 = 从"错的线程"换到"另一条错的线程" ✓，当然没用 ✓。
        // ⚠️ 与 Android 那条规矩**方向相反** ✗✓（`docs/kuikly-thread-discipline.md` 说"绝不在主线程碰 Kuikly" ✓）；
        //   iOS 这边要的是**它自己那条 context 线程** ✓ ——
        //   Kuikly 也为此提供了 `performOnContextQueueWithTask:delay:` ✓（见它的头文件 ✓）。
        callback(@"Shared", nil);
    }
}

- (void)dealloc {
    [[NSNotificationCenter defaultCenter] removeObserver:self];
}

@end