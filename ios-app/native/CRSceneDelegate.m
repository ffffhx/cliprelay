// SPDX-License-Identifier: GPL-3.0-or-later
#import "CRSceneDelegate.h"
#import "AppDelegate.h"
#import "CRMoonlightBridge.h"
#import "StreamFrameViewController.h"
#import "Moonlight-Swift.h"

@implementation CRRootNavigationController

- (BOOL)isStreamingTop {
    return [self.topViewController isKindOfClass:StreamFrameViewController.class];
}

- (BOOL)prefersStatusBarHidden {
    return [self isStreamingTop];
}

- (UIStatusBarAnimation)preferredStatusBarUpdateAnimation {
    return UIStatusBarAnimationFade;
}

- (UIInterfaceOrientationMask)supportedInterfaceOrientations {
    if ([self isStreamingTop]) {
        return UIInterfaceOrientationMaskLandscape;
    }
    if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) {
        return UIInterfaceOrientationMaskAll;
    }
    return UIInterfaceOrientationMaskAllButUpsideDown;
}

- (BOOL)shouldAutorotate {
    return YES;
}

- (void)pushViewController:(UIViewController *)viewController animated:(BOOL)animated {
    [super pushViewController:viewController animated:animated];
    [self refreshPresentationTraits];
}

- (UIViewController *)popViewControllerAnimated:(BOOL)animated {
    UIViewController *popped = [super popViewControllerAnimated:animated];
    [self refreshPresentationTraits];
    return popped;
}

- (NSArray<UIViewController *> *)popToRootViewControllerAnimated:(BOOL)animated {
    NSArray<UIViewController *> *popped = [super popToRootViewControllerAnimated:animated];
    [self refreshPresentationTraits];
    return popped;
}

- (void)refreshPresentationTraits {
    [self setNeedsStatusBarAppearanceUpdate];
    if (@available(iOS 16.0, *)) {
        [self setNeedsUpdateOfSupportedInterfaceOrientations];
    }
}

@end

@implementation CRSceneDelegate

- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)connectionOptions {
    if (![scene isKindOfClass:UIWindowScene.class]) {
        return;
    }
    UIWindowScene *windowScene = (UIWindowScene *)scene;
    UIWindow *window = [[UIWindow alloc] initWithWindowScene:windowScene];

    CRRootNavigationController *navigation = [[CRRootNavigationController alloc] init];
    navigation.navigationBarHidden = YES;
    UIViewController *root = [CRAppRootFactory makeRootViewControllerWithNavigationController:navigation];
    navigation.viewControllers = @[root];

    [CRMoonlightBridge shared].navigationController = navigation;

    window.rootViewController = navigation;
    self.window = window;

    id<UIApplicationDelegate> appDelegate = UIApplication.sharedApplication.delegate;
    if ([appDelegate isKindOfClass:AppDelegate.class]) {
        ((AppDelegate *)appDelegate).window = window;
    }

    [window makeKeyAndVisible];
}

- (void)sceneWillEnterForeground:(UIScene *)scene {
    [[CRMoonlightBridge shared] handleForeground];
}

- (void)sceneDidBecomeActive:(UIScene *)scene {
    [[CRMoonlightBridge shared] handleForeground];
}

- (void)sceneDidEnterBackground:(UIScene *)scene {
    [[CRMoonlightBridge shared] handleBackground];
}

@end
