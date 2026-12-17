// SPDX-License-Identifier: GPL-3.0-or-later
#import "CRMoonlightBridge.h"
#import "AppListResponse.h"
#import "ConnectionHelper.h"
#import "ControllerSupport.h"
#import "CryptoManager.h"
#import "DataManager.h"
#import "DiscoveryManager.h"
#import "HttpManager.h"
#import "HttpRequest.h"
#import "HttpResponse.h"
#import "PairManager.h"
#import "ServerInfoResponse.h"
#import "StreamConfiguration.h"
#import "StreamFrameViewController.h"
#import "TemporaryApp.h"
#import "TemporaryHost.h"
#import "TemporarySettings.h"
#import "Utils.h"
#import "WakeOnLanManager.h"

#import <AVFoundation/AVFoundation.h>
#import <ImageIO/ImageIO.h>
#import <VideoToolbox/VideoToolbox.h>
#include <Limelight.h>

@implementation CRHostItem
@end

@implementation CRAppItem
@end

@implementation CRStreamSettingsData
@end

@implementation CRClipboardPayload
@end

@interface CRMoonlightBridge () <DiscoveryCallback, PairCallback>
@end

@implementation CRMoonlightBridge {
    DiscoveryManager *_discoveryManager;
    NSOperationQueue *_opQueue;
    NSMutableDictionary<NSString *, TemporaryHost *> *_hostsByUUID;
    PairManager *_pairOperation;
    TemporaryHost *_pairingHost;
    NSUInteger _pairingGeneration;
    HttpManager *_clipboardHttpManager;
    NSObject *_clipboardToken;
    BOOL _started;
    BOOL _background;
}

+ (instancetype)shared {
    static CRMoonlightBridge *instance;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        instance = [[CRMoonlightBridge alloc] init];
    });
    return instance;
}

- (instancetype)init {
    self = [super init];
    if (self) {
        _opQueue = [[NSOperationQueue alloc] init];
        _opQueue.maxConcurrentOperationCount = 4;
        _hostsByUUID = [NSMutableDictionary dictionary];
        _isDemoMode = [NSProcessInfo.processInfo.arguments containsObject:@"--cr-ui-demo"];
    }
    return self;
}

- (BOOL)isPairing {
    return _pairOperation != nil;
}

#pragma mark - Validation

+ (BOOL)validatePNGData:(NSData *)data {
    static const unsigned char signature[] = {137, 80, 78, 71, 13, 10, 26, 10};
    if (data.length < 24 || data.length > 8 * 1024 * 1024 || memcmp(data.bytes, signature, sizeof(signature)) != 0) {
        return NO;
    }
    CGImageSourceRef source = CGImageSourceCreateWithData((__bridge CFDataRef)data, NULL);
    if (!source) return NO;
    NSDictionary *properties = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0, NULL));
    CFRelease(source);
    uint64_t width = [properties[(__bridge id)kCGImagePropertyPixelWidth] unsignedLongLongValue];
    uint64_t height = [properties[(__bridge id)kCGImagePropertyPixelHeight] unsignedLongLongValue];
    return width > 0 && height > 0 && width <= 4096 && height <= 4096 && width * height <= 6000000;
}

+ (BOOL)validateClipboardText:(NSString *)text {
    unichar zero = 0;
    return [text isKindOfClass:NSString.class] &&
        text.length > 0 &&
        [text dataUsingEncoding:NSUTF8StringEncoding].length <= 1024 * 1024 &&
        [text rangeOfString:[NSString stringWithCharacters:&zero length:1]].location == NSNotFound;
}

#pragma mark - Identity & Lifecycle

- (void)refreshIdentity {
    [CryptoManager generateKeyPairUsingSSL];
    NSData *cert = [CryptoManager readCertFromFile];
    NSString *fingerprint = nil;
    NSString *errorMessage = [CryptoManager identityError].localizedDescription;
    if (cert.length > 0) {
        NSData *der = [CryptoManager pemToDer:cert];
        if (der.length > 0) {
            NSData *hash = [[[CryptoManager alloc] init] SHA256HashData:der];
            NSString *hex = [[Utils bytesToHex:hash] uppercaseString];
            if (hex.length >= 16) {
                fingerprint = [NSString stringWithFormat:@"%@ %@ %@ %@",
                               [hex substringWithRange:NSMakeRange(0, 4)],
                               [hex substringWithRange:NSMakeRange(4, 4)],
                               [hex substringWithRange:NSMakeRange(8, 4)],
                               [hex substringWithRange:NSMakeRange(12, 4)]];
            }
        }
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        [self.delegate bridgeDidUpdateIdentityFingerprint:fingerprint error:errorMessage];
    });
}

- (void)startDiscoveryIfNeeded {
    if (_isDemoMode) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self.delegate bridgeDidUpdateIdentityFingerprint:@"A4F2 8B91 C03D 7E14" error:nil];
        });
        return;
    }
    if (_started) {
        [self notifyHostsSnapshot];
        return;
    }
    _started = YES;
    _background = NO;
    [self refreshIdentity];

    DataManager *dataMan = [[DataManager alloc] init];
    NSArray<TemporaryHost *> *savedHosts = [dataMan getHosts] ?: @[];
    @synchronized (_hostsByUUID) {
        [_hostsByUUID removeAllObjects];
        for (TemporaryHost *host in savedHosts) {
            if (host.uuid.length) {
                _hostsByUUID[host.uuid] = host;
            }
        }
    }
    _discoveryManager = [[DiscoveryManager alloc] initWithHosts:savedHosts andCallback:self];
    [_discoveryManager startDiscovery];
    [self notifyHostsSnapshot];
}

- (void)handleForeground {
    if (_isDemoMode) return;
    _background = NO;
    [self refreshIdentity];
    if (!_started) {
        [self startDiscoveryIfNeeded];
        return;
    }
    if (!_pairOperation) {
        [_discoveryManager startDiscovery];
    }
    [self notifyHostsSnapshot];
}

- (void)handleBackground {
    if (_isDemoMode) return;
    _background = YES;
    [self cancelPairing];
    [self cancelClipboardOperations];
    [_discoveryManager stopDiscovery];
}

- (void)rescanHosts {
    if (_isDemoMode) return;
    if (!_started) {
        [self startDiscoveryIfNeeded];
        return;
    }
    if (_pairOperation) return;
    [_discoveryManager stopDiscovery];
    [_discoveryManager resetDiscoveryState];
    [_discoveryManager startDiscovery];
    [self notifyHostsSnapshot];
}

#pragma mark - Host Conversion & DiscoveryCallback

- (CRHostItem *)itemFromHost:(TemporaryHost *)host {
    CRHostItem *item = [[CRHostItem alloc] init];
    item.uuid = host.uuid ?: @"";
    item.name = host.name ?: @"未命名电脑";
    item.activeAddress = host.activeAddress;
    item.localAddress = host.localAddress ?: host.address;
    item.macAddress = host.mac;
    item.currentGameId = host.currentGame;
    item.hasCertificate = host.serverCert.length > 0;
    item.appCount = host.appList.count;
    switch (host.state) {
        case StateOnline: item.state = CRHostStateOnline; break;
        case StateOffline: item.state = CRHostStateOffline; break;
        default: item.state = CRHostStateUnknown; break;
    }
    switch (host.pairState) {
        case PairStatePaired:
            item.pairState = host.serverCert.length > 0 ? CRPairStatePaired : CRPairStateUnpaired;
            break;
        case PairStateUnpaired:
            item.pairState = CRPairStateUnpaired;
            break;
        default:
            item.pairState = CRPairStateUnknown;
            break;
    }
    return item;
}

- (void)notifyHostsSnapshot {
    NSArray<TemporaryHost *> *hosts;
    @synchronized (_hostsByUUID) {
        hosts = [_hostsByUUID.allValues sortedArrayUsingSelector:@selector(compareName:)];
    }
    NSMutableArray<CRHostItem *> *items = [NSMutableArray arrayWithCapacity:hosts.count];
    for (TemporaryHost *host in hosts) {
        [items addObject:[self itemFromHost:host]];
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        [self.delegate bridgeDidUpdateHosts:items];
    });
}

- (void)updateAllHosts:(NSArray *)hosts {
    @synchronized (_hostsByUUID) {
        [_hostsByUUID removeAllObjects];
        for (TemporaryHost *host in hosts) {
            if (host.uuid.length) {
                _hostsByUUID[host.uuid] = host;
            }
        }
    }
    [self notifyHostsSnapshot];
}

- (nullable TemporaryHost *)hostForUUID:(NSString *)uuid {
    if (!uuid.length) return nil;
    @synchronized (_hostsByUUID) {
        return _hostsByUUID[uuid];
    }
}

#pragma mark - Host Management

- (void)addHostWithAddress:(NSString *)address completion:(void (^)(BOOL, NSString * _Nullable))completion {
    NSString *trimmed = [address stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet];
    if (!trimmed.length) {
        if (completion) completion(NO, @"请输入电脑的局域网 IP 或主机名。");
        return;
    }
    [CryptoManager generateKeyPairUsingSSL];
    if (![CryptoManager readCertFromFile]) {
        if (completion) {
            completion(NO, [CryptoManager identityError].localizedDescription ?: @"无法读取配对身份，请解锁设备后重试。");
        }
        return;
    }
    if (!_discoveryManager) {
        [self startDiscoveryIfNeeded];
    }
    [_discoveryManager discoverHost:trimmed withCallback:^(TemporaryHost *host, NSString *error) {
        dispatch_async(dispatch_get_main_queue(), ^{
            if (host != nil) {
                @synchronized (self->_hostsByUUID) {
                    if (host.uuid.length) {
                        self->_hostsByUUID[host.uuid] = host;
                    }
                }
                [[[DataManager alloc] init] updateHost:host];
                [self notifyHostsSnapshot];
                if (completion) completion(YES, nil);
            } else {
                if (completion) completion(NO, error.length ? error : @"未能连接到该地址，请确认电脑已开启 ClipRelay 远程访问。");
            }
        });
    }];
}

- (void)removeHostWithUUID:(NSString *)uuid {
    TemporaryHost *host = [self hostForUUID:uuid];
    if (!host) return;
    if (_pairingHost == host) {
        [self cancelPairing];
    }
    [_discoveryManager removeHostFromDiscovery:host];
    [[[DataManager alloc] init] removeHost:host];
    @synchronized (_hostsByUUID) {
        [_hostsByUUID removeObjectForKey:uuid];
    }
    [self notifyHostsSnapshot];
}

- (void)wakeHostWithUUID:(NSString *)uuid completion:(void (^)(BOOL, NSString * _Nullable))completion {
    TemporaryHost *host = [self hostForUUID:uuid];
    if (!host) {
        if (completion) completion(NO, @"未找到该设备。");
        return;
    }
    if (!host.mac.length || [host.mac isEqualToString:@"00:00:00:00:00:00"]) {
        if (completion) completion(NO, @"该电脑未提供有效 MAC 地址，暂无法发送局域网唤醒包。");
        return;
    }
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        [WakeOnLanManager wakeHost:host];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (completion) completion(YES, @"已向电脑发送 Wake-on-LAN 唤醒包。");
        });
    });
}

#pragma mark - Pairing

- (void)cancelPairing {
    _pairingGeneration++;
    [_pairOperation cancel];
    _pairOperation = nil;
    _pairingHost = nil;
    if (!_background && _started) {
        [_discoveryManager startDiscovery];
    }
}

- (void)startPairingHostWithUUID:(NSString *)uuid {
    TemporaryHost *host = [self hostForUUID:uuid];
    if (!host) return;

    [self cancelPairing];
    [CryptoManager generateKeyPairUsingSSL];
    NSData *clientCert = [CryptoManager readCertFromFile];
    if (!clientCert.length) {
        NSString *err = [CryptoManager identityError].localizedDescription ?: @"无法读取配对身份，请解锁设备后重试。";
        dispatch_async(dispatch_get_main_queue(), ^{
            [self.delegate bridgePairingDidFailForHostUUID:uuid message:err];
        });
        return;
    }

    NSUInteger generation = _pairingGeneration;
    _pairingHost = host;
    dispatch_async(dispatch_get_main_queue(), ^{
        [self.delegate bridgePairingDidStartForHostUUID:uuid message:@"正在联系电脑…"];
    });

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        HttpManager *hMan = [[HttpManager alloc] initWithHost:host];
        ServerInfoResponse *serverInfoResp = [[ServerInfoResponse alloc] init];
        [self->_discoveryManager pauseDiscoveryForHost:host];
        [hMan executeRequestSynchronously:[HttpRequest requestForResponse:serverInfoResp
                                                           withUrlRequest:[hMan newServerInfoRequest:false]
                                                            fallbackError:401
                                                          fallbackRequest:[hMan newHttpServerInfoRequest]]];
        [self->_discoveryManager resumeDiscoveryForHost:host];

        if (![serverInfoResp isStatusOk]) {
            NSString *message = serverInfoResp.statusMessage.length ? serverInfoResp.statusMessage : @"无法连接电脑，请检查局域网连接后重试。";
            dispatch_async(dispatch_get_main_queue(), ^{
                if (self->_pairingGeneration != generation || self->_background) return;
                self->_pairingHost = nil;
                [self.delegate bridgePairingDidFailForHostUUID:uuid message:message];
            });
            return;
        }

        [serverInfoResp populateHost:host];
        if (host.pairState == PairStatePaired && host.serverCert.length > 0) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if (self->_pairingGeneration != generation || self->_background) return;
                self->_pairingHost = nil;
                [self notifyHostsSnapshot];
                [self.delegate bridgePairingDidSucceedForHostUUID:uuid];
            });
            return;
        }

        [self->_discoveryManager stopDiscoveryBlocking];
        PairManager *pMan = [[PairManager alloc] initWithManager:hMan clientCert:clientCert callback:self];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (self->_background || self->_pairingHost != host || self->_pairingGeneration != generation) {
                [pMan cancel];
                return;
            }
            self->_pairOperation = pMan;
            [self->_opQueue addOperation:pMan];
        });
    });
}

- (BOOL)isCurrentPairing:(PairManager *)operation {
    return _pairOperation == operation && !_background;
}

- (void)startPairing:(NSString *)message {
    NSString *uuid = _pairingHost.uuid ?: @"";
    [self.delegate bridgePairingDidStartForHostUUID:uuid message:message ?: @"正在联系电脑…"];
}

- (void)updatePairingCode:(NSString *)code {
    NSString *uuid = _pairingHost.uuid ?: @"";
    [self.delegate bridgePairingDidUpdateCode:code ?: @"" forHostUUID:uuid];
}

- (void)pairSuccessful:(NSData *)serverCert {
    TemporaryHost *host = _pairingHost;
    _pairOperation = nil;
    _pairingHost = nil;
    if (host) {
        host.serverCert = serverCert;
        host.pairState = PairStatePaired;
        [[[DataManager alloc] init] updateHost:host];
    }
    if (!_background) {
        [_discoveryManager startDiscovery];
    }
    [self notifyHostsSnapshot];
    [self.delegate bridgePairingDidSucceedForHostUUID:host.uuid ?: @""];
}

- (void)pairFailed:(NSString *)message {
    NSString *uuid = _pairingHost.uuid ?: @"";
    _pairOperation = nil;
    _pairingHost = nil;
    if (!_background) {
        [_discoveryManager startDiscovery];
    }
    [self notifyHostsSnapshot];
    [self.delegate bridgePairingDidFailForHostUUID:uuid message:message ?: @"配对失败，请重试。"];
}

#pragma mark - App List & Streaming

- (NSArray<CRAppItem *> *)sortedAppItemsForHost:(TemporaryHost *)host {
    NSArray<TemporaryApp *> *apps = [host.appList.allObjects sortedArrayUsingSelector:@selector(compareName:)];
    NSMutableArray<CRAppItem *> *result = [NSMutableArray arrayWithCapacity:apps.count];
    for (TemporaryApp *app in apps) {
        if (app.hidden) continue;
        CRAppItem *item = [[CRAppItem alloc] init];
        item.appId = app.id ?: @"";
        item.name = app.name ?: @"桌面";
        item.hdrSupported = app.hdrSupported;
        item.hidden = app.hidden;
        item.isRunning = host.currentGame.length > 0 && [app.id isEqualToString:host.currentGame];
        [result addObject:item];
    }
    return result;
}

- (void)mergeApps:(NSSet<TemporaryApp *> *)newApps intoHost:(TemporaryHost *)host {
    DataManager *database = [[DataManager alloc] init];
    NSMutableSet<TemporaryApp *> *merged = [NSMutableSet setWithSet:host.appList ?: [NSSet set]];
    for (TemporaryApp *app in newApps) {
        BOOL found = NO;
        for (TemporaryApp *saved in merged) {
            if ([app.id isEqualToString:saved.id]) {
                saved.name = app.name;
                saved.hdrSupported = app.hdrSupported;
                saved.host = host;
                found = YES;
                break;
            }
        }
        if (!found) {
            app.host = host;
            [merged addObject:app];
        }
    }
    NSMutableSet<TemporaryApp *> *removed = [NSMutableSet set];
    for (TemporaryApp *saved in merged) {
        BOOL stillPresent = NO;
        for (TemporaryApp *app in newApps) {
            if ([app.id isEqualToString:saved.id]) {
                stillPresent = YES;
                break;
            }
        }
        if (!stillPresent) {
            [removed addObject:saved];
        }
    }
    [merged minusSet:removed];
    host.appList = merged;
    [database updateAppsForExistingHost:host];
}

- (void)fetchAppsForHostUUID:(NSString *)uuid completion:(void (^)(NSArray<CRAppItem *> * _Nullable, NSString * _Nullable))completion {
    TemporaryHost *host = [self hostForUUID:uuid];
    if (!host) {
        if (completion) completion(nil, @"未找到该设备。");
        return;
    }
    if (!host.serverCert.length || host.pairState != PairStatePaired) {
        if (completion) completion(nil, @"请先完成电脑配对。");
        return;
    }
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        [self->_discoveryManager pauseDiscoveryForHost:host];
        AppListResponse *resp = [ConnectionHelper getAppListForHost:host];
        [self->_discoveryManager resumeDiscoveryForHost:host];

        if (![resp isStatusOk] || [resp getAppList] == nil) {
            NSString *message = resp.statusMessage.length ? resp.statusMessage : @"无法获取应用列表，请检查电脑是否在线。";
            dispatch_async(dispatch_get_main_queue(), ^{
                if (completion) completion(nil, message);
            });
            return;
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            [self mergeApps:[resp getAppList] intoHost:host];
            [self notifyHostsSnapshot];
            if (completion) completion([self sortedAppItemsForHost:host], nil);
        });
    });
}

- (StreamConfiguration *)buildStreamConfigForApp:(TemporaryApp *)app host:(TemporaryHost *)host {
    StreamConfiguration *config = [[StreamConfiguration alloc] init];
    config.host = host.activeAddress;
    config.httpsPort = host.httpsPort;
    config.appID = app.id;
    config.appName = app.name;
    config.serverCert = host.serverCert;

    TemporarySettings *settings = [[[DataManager alloc] init] getSettings];
    config.frameRate = [settings.framerate intValue];
    if (@available(iOS 10.3, *)) {
        if (config.frameRate > [UIScreen mainScreen].maximumFramesPerSecond) {
            config.frameRate = (int)[UIScreen mainScreen].maximumFramesPerSecond;
        }
    }
    config.width = [settings.width intValue];
    config.height = [settings.height intValue];
    config.bitRate = [settings.bitrate intValue];
    config.optimizeGameSettings = settings.optimizeGames;
    config.playAudioOnPC = settings.playAudioOnPC;
    config.useFramePacing = settings.useFramePacing;
    config.swapABXYButtons = settings.swapABXYButtons;
    config.multiController = settings.multiController;
    config.gamepadMask = [ControllerSupport getConnectedGamepadMask:config];

    int physicalOutputChannels = (int)[AVAudioSession sharedInstance].maximumOutputNumberOfChannels;
    int numberOfChannels = MIN([settings.audioConfig intValue], physicalOutputChannels);
    if (numberOfChannels >= 8) {
        config.audioConfiguration = AUDIO_CONFIGURATION_71_SURROUND;
    } else if (numberOfChannels >= 6) {
        config.audioConfiguration = AUDIO_CONFIGURATION_51_SURROUND;
    } else {
        config.audioConfiguration = AUDIO_CONFIGURATION_STEREO;
    }

    config.serverCodecModeSupport = host.serverCodecModeSupport;
    switch (settings.preferredCodec) {
        case CODEC_PREF_AV1:
#if defined(__IPHONE_16_0) || defined(__TVOS_16_0)
            if (VTIsHardwareDecodeSupported(kCMVideoCodecType_AV1)) {
                config.supportedVideoFormats |= VIDEO_FORMAT_AV1_MAIN8;
            }
#endif
            // fall through
        case CODEC_PREF_AUTO:
        case CODEC_PREF_HEVC:
            if (VTIsHardwareDecodeSupported(kCMVideoCodecType_HEVC)) {
                config.supportedVideoFormats |= VIDEO_FORMAT_H265;
            }
            // fall through
        case CODEC_PREF_H264:
            config.supportedVideoFormats |= VIDEO_FORMAT_H264;
            break;
    }

    if ((config.width > 4096 || config.height > 4096 || settings.enableHdr) &&
        VTIsHardwareDecodeSupported(kCMVideoCodecType_HEVC)) {
        config.supportedVideoFormats |= VIDEO_FORMAT_H265;
        if (settings.enableHdr && (AVPlayer.availableHDRModes & AVPlayerHDRModeHDR10) != 0) {
            config.supportedVideoFormats |= VIDEO_FORMAT_H265_MAIN10;
        }
    }
#if defined(__IPHONE_16_0) || defined(__TVOS_16_0)
    if ((config.supportedVideoFormats & VIDEO_FORMAT_MASK_AV1) && settings.enableHdr &&
        VTIsHardwareDecodeSupported(kCMVideoCodecType_AV1) &&
        (AVPlayer.availableHDRModes & AVPlayerHDRModeHDR10) != 0) {
        config.supportedVideoFormats |= VIDEO_FORMAT_AV1_MAIN10;
    }
#endif
    return config;
}

- (void)presentStreamForApp:(TemporaryApp *)app host:(TemporaryHost *)host completion:(void (^)(BOOL, NSString * _Nullable))completion {
    dispatch_async(dispatch_get_main_queue(), ^{
        UINavigationController *nav = self.navigationController;
        if (!nav) {
            if (completion) completion(NO, @"当前窗口尚未就绪，请重试。");
            return;
        }
        StreamConfiguration *config = [self buildStreamConfigForApp:app host:host];
        StreamFrameViewController *streamVC = [[StreamFrameViewController alloc] init];
        streamVC.streamConfig = config;
        [nav pushViewController:streamVC animated:YES];
        if (completion) completion(YES, nil);
    });
}

- (void)launchAppWithId:(NSString *)appId onHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL, NSString * _Nullable))completion {
    TemporaryHost *host = [self hostForUUID:hostUUID];
    if (!host) {
        if (completion) completion(NO, @"未找到该设备。");
        return;
    }
    TemporaryApp *target = nil;
    for (TemporaryApp *app in host.appList) {
        if ([app.id isEqualToString:appId]) {
            target = app;
            break;
        }
    }
    if (!target) {
        if (completion) completion(NO, @"未找到目标应用，请刷新应用列表。");
        return;
    }
    [self presentStreamForApp:target host:host completion:completion];
}

- (void)quickConnectDesktopOnHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL, NSString * _Nullable))completion {
    TemporaryHost *host = [self hostForUUID:hostUUID];
    if (!host) {
        if (completion) completion(NO, @"未找到该设备。");
        return;
    }
    if (!host.serverCert.length || host.pairState != PairStatePaired) {
        if (completion) completion(NO, @"请先完成配对再发起远程桌面连接。");
        return;
    }
    [self fetchAppsForHostUUID:hostUUID completion:^(NSArray<CRAppItem *> * _Nullable apps, NSString * _Nullable errorMessage) {
        if (!apps.count) {
            if (completion) completion(NO, errorMessage ?: @"电脑端未提供可串流的桌面入口。");
            return;
        }
        TemporaryApp *preferred = nil;
        for (TemporaryApp *app in host.appList) {
            if (app.hidden) continue;
            if (host.currentGame.length && [app.id isEqualToString:host.currentGame]) {
                preferred = app;
                break;
            }
            NSString *lower = app.name.lowercaseString;
            if (!preferred && ([lower containsString:@"desktop"] || [lower containsString:@"桌面"])) {
                preferred = app;
            }
        }
        if (!preferred) {
            NSArray<TemporaryApp *> *sorted = [host.appList.allObjects sortedArrayUsingSelector:@selector(compareName:)];
            for (TemporaryApp *app in sorted) {
                if (!app.hidden) { preferred = app; break; }
            }
        }
        if (!preferred) {
            if (completion) completion(NO, @"未找到可用的桌面应用。");
            return;
        }
        [self presentStreamForApp:preferred host:host completion:completion];
    }];
}

- (void)quitRunningAppOnHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL, NSString * _Nullable))completion {
    TemporaryHost *host = [self hostForUUID:hostUUID];
    if (!host || !host.serverCert.length) {
        if (completion) completion(NO, @"设备未配对或不可用。");
        return;
    }
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        HttpManager *hMan = [[HttpManager alloc] initWithHost:host];
        HttpResponse *quitResponse = [[HttpResponse alloc] init];
        HttpRequest *quitRequest = [HttpRequest requestForResponse:quitResponse withUrlRequest:[hMan newQuitAppRequest]];
        [self->_discoveryManager pauseDiscoveryForHost:host];
        [hMan executeRequestSynchronously:quitRequest];
        if (quitResponse.statusCode == 200) {
            ServerInfoResponse *serverInfoResp = [[ServerInfoResponse alloc] init];
            [hMan executeRequestSynchronously:[HttpRequest requestForResponse:serverInfoResp
                                                               withUrlRequest:[hMan newServerInfoRequest:false]
                                                                fallbackError:401
                                                              fallbackRequest:[hMan newHttpServerInfoRequest]]];
            if ([serverInfoResp isStatusOk]) {
                [serverInfoResp populateHost:host];
            }
            host.currentGame = @"0";
        }
        [self->_discoveryManager resumeDiscoveryForHost:host];

        dispatch_async(dispatch_get_main_queue(), ^{
            [self notifyHostsSnapshot];
            if (quitResponse.statusCode == 200) {
                if (completion) completion(YES, nil);
            } else {
                if (completion) completion(NO, quitResponse.statusMessage ?: @"结束远端应用失败。");
            }
        });
    });
}

#pragma mark - Clipboard Transport

- (void)cancelClipboardOperations {
    _clipboardToken = nil;
    [_clipboardHttpManager cancel];
    _clipboardHttpManager = nil;
}

- (void)runClipboardOnHostUUID:(NSString *)hostUUID
                          work:(NSDictionary * _Nullable (^)(CRTransport *transport, NSError **error))work
                    completion:(void (^)(NSDictionary * _Nullable result, NSString * _Nullable errorMessage))completion {
    TemporaryHost *host = [self hostForUUID:hostUUID];
    if (!host || !host.serverCert.length || !host.activeAddress.length) {
        if (completion) completion(nil, @"请先选择一台在线且已配对的电脑。");
        return;
    }
    [self cancelClipboardOperations];
    NSObject *token = [[NSObject alloc] init];
    _clipboardToken = token;
    HttpManager *manager = [[HttpManager alloc] initWithAddress:host.activeAddress httpsPort:0 serverCert:host.serverCert];
    _clipboardHttpManager = manager;
    CRTransport *transport = manager.transport;

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        NSError *error = nil;
        NSDictionary *result = transport ? work(transport, &error) : nil;
        dispatch_async(dispatch_get_main_queue(), ^{
            if (self->_clipboardToken != token) return;
            self->_clipboardToken = nil;
            [self->_clipboardHttpManager cancel];
            self->_clipboardHttpManager = nil;
            if (UIApplication.sharedApplication.applicationState != UIApplicationStateActive) return;
            if (!result) {
                if (completion) completion(nil, error.localizedDescription ?: @"无法完成剪贴板通信，请重试。");
            } else {
                if (completion) completion(result, nil);
            }
        });
    });
}

- (void)sendClipboardText:(NSString *)text toHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL, NSString * _Nullable))completion {
    if (![CRMoonlightBridge validateClipboardText:text]) {
        if (completion) completion(NO, @"请输入不超过 1 MB 的有效文本。");
        return;
    }
    NSDictionary *body = @{
        @"op": @"write",
        @"id": [[Utils bytesToHex:[Utils randomBytes:16]] lowercaseString],
        @"kind": @"text",
        @"text": text
    };
    [self runClipboardOnHostUUID:hostUUID work:^NSDictionary *(CRTransport *transport, NSError **error) {
        NSDictionary *value = [transport JSON:@"/v1/clipboard" offset:2 method:@"POST" body:body headers:@{} bootstrap:NO timeout:20 limit:2048 error:error];
        if (![value[@"ok"] isEqual:@YES] || value.count != 1) {
            if (error && !*error) *error = CRError(@"电脑未确认写入，请先检查电脑剪贴板。");
            return nil;
        }
        return value;
    } completion:^(NSDictionary * _Nullable result, NSString * _Nullable errorMessage) {
        if (completion) completion(result != nil, errorMessage);
    }];
}

- (void)sendClipboardPNGData:(NSData *)pngData toHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL, NSString * _Nullable))completion {
    if (![CRMoonlightBridge validatePNGData:pngData]) {
        if (completion) completion(NO, @"图片无效或超过限制（单边 ≤ 4096px、总像素 ≤ 600 万、大小 ≤ 8 MB）。");
        return;
    }
    NSDictionary *body = @{
        @"op": @"write",
        @"id": [[Utils bytesToHex:[Utils randomBytes:16]] lowercaseString],
        @"kind": @"png",
        @"data": [pngData base64EncodedStringWithOptions:0]
    };
    [self runClipboardOnHostUUID:hostUUID work:^NSDictionary *(CRTransport *transport, NSError **error) {
        NSDictionary *value = [transport JSON:@"/v1/clipboard" offset:2 method:@"POST" body:body headers:@{} bootstrap:NO timeout:20 limit:2048 error:error];
        if (![value[@"ok"] isEqual:@YES] || value.count != 1) {
            if (error && !*error) *error = CRError(@"电脑未确认写入，请先检查电脑剪贴板。");
            return nil;
        }
        return value;
    } completion:^(NSDictionary * _Nullable result, NSString * _Nullable errorMessage) {
        if (completion) completion(result != nil, errorMessage);
    }];
}

- (void)readClipboardFromHostUUID:(NSString *)hostUUID completion:(void (^)(CRClipboardPayload * _Nullable, NSString * _Nullable))completion {
    [self runClipboardOnHostUUID:hostUUID work:^NSDictionary *(CRTransport *transport, NSError **error) {
        NSDictionary *value = [transport JSON:@"/v1/clipboard" offset:2 method:@"POST" body:@{@"op": @"read"} headers:@{} bootstrap:NO timeout:20 limit:12 * 1024 * 1024 error:error];
        BOOL valid = [value[@"ok"] isEqual:@YES];
        if ([value[@"kind"] isEqual:@"text"]) {
            valid = valid && value.count == 3 && [CRMoonlightBridge validateClipboardText:value[@"text"]];
        } else if ([value[@"kind"] isEqual:@"png"] && [value[@"data"] isKindOfClass:NSString.class]) {
            NSData *png = [[NSData alloc] initWithBase64EncodedString:value[@"data"] options:0];
            valid = valid && value.count == 3 && [CRMoonlightBridge validatePNGData:png] &&
                [[png base64EncodedStringWithOptions:0] isEqual:value[@"data"]];
        } else {
            valid = NO;
        }
        if (!valid) {
            if (error && !*error) *error = CRError(@"电脑返回的剪贴板内容无效。");
            return nil;
        }
        return value;
    } completion:^(NSDictionary * _Nullable result, NSString * _Nullable errorMessage) {
        if (!result) {
            if (completion) completion(nil, errorMessage);
            return;
        }
        CRClipboardPayload *payload = [[CRClipboardPayload alloc] init];
        payload.kind = result[@"kind"];
        if ([payload.kind isEqualToString:@"png"]) {
            payload.imageData = [[NSData alloc] initWithBase64EncodedString:result[@"data"] options:0];
        } else {
            payload.text = result[@"text"];
        }
        if (completion) completion(payload, nil);
    }];
}

#pragma mark - Settings

- (CRStreamSettingsData *)loadSettings {
    TemporarySettings *raw = [[[DataManager alloc] init] getSettings];
    CRStreamSettingsData *data = [[CRStreamSettingsData alloc] init];
    data.width = raw.width ? raw.width.integerValue : 1920;
    data.height = raw.height ? raw.height.integerValue : 1080;
    data.framerate = raw.framerate ? raw.framerate.integerValue : 60;
    data.bitrate = raw.bitrate ? raw.bitrate.integerValue : 10000;
    data.audioConfig = raw.audioConfig ? raw.audioConfig.integerValue : 2;
    data.onscreenControls = raw.onscreenControls ? raw.onscreenControls.integerValue : 0;
    data.preferredCodec = (CRCodecPreference)raw.preferredCodec;
    data.useFramePacing = raw.useFramePacing;
    data.enableHdr = raw.enableHdr;
    data.playAudioOnPC = raw.playAudioOnPC;
    data.optimizeGames = raw.optimizeGames;
    data.multiController = raw.multiController;
    data.swapABXYButtons = raw.swapABXYButtons;
    data.btMouseSupport = raw.btMouseSupport;
    data.absoluteTouchMode = raw.absoluteTouchMode;
    data.statsOverlay = raw.statsOverlay;
    return data;
}

- (void)saveSettings:(CRStreamSettingsData *)settings {
    DataManager *dataMan = [[DataManager alloc] init];
    [dataMan saveSettingsWithBitrate:settings.bitrate
                           framerate:settings.framerate
                              height:settings.height
                               width:settings.width
                         audioConfig:settings.audioConfig
                    onscreenControls:settings.onscreenControls
                       optimizeGames:settings.optimizeGames
                     multiController:settings.multiController
                     swapABXYButtons:settings.swapABXYButtons
                           audioOnPC:settings.playAudioOnPC
                      preferredCodec:(uint32_t)settings.preferredCodec
                      useFramePacing:settings.useFramePacing
                           enableHdr:settings.enableHdr
                      btMouseSupport:settings.btMouseSupport
                   absoluteTouchMode:settings.absoluteTouchMode
                        statsOverlay:settings.statsOverlay];
}

@end
