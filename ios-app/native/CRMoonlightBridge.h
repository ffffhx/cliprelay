// SPDX-License-Identifier: GPL-3.0-or-later
#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>

NS_ASSUME_NONNULL_BEGIN

typedef NS_ENUM(NSInteger, CRHostState) {
    CRHostStateUnknown = 0,
    CRHostStateOffline = 1,
    CRHostStateOnline = 2
};

typedef NS_ENUM(NSInteger, CRPairState) {
    CRPairStateUnknown = 0,
    CRPairStateUnpaired = 1,
    CRPairStatePaired = 2
};

typedef NS_ENUM(NSInteger, CRCodecPreference) {
    CRCodecPreferenceAuto = 0,
    CRCodecPreferenceH264 = 1,
    CRCodecPreferenceHEVC = 2,
    CRCodecPreferenceAV1 = 3
};

@interface CRHostItem : NSObject
@property (nonatomic, copy) NSString *uuid;
@property (nonatomic, copy) NSString *name;
@property (nonatomic, copy, nullable) NSString *activeAddress;
@property (nonatomic, copy, nullable) NSString *localAddress;
@property (nonatomic, copy, nullable) NSString *macAddress;
@property (nonatomic, copy, nullable) NSString *currentGameId;
@property (nonatomic, assign) CRHostState state;
@property (nonatomic, assign) CRPairState pairState;
@property (nonatomic, assign) BOOL hasCertificate;
@property (nonatomic, assign) NSInteger appCount;
@end

@interface CRAppItem : NSObject
@property (nonatomic, copy) NSString *appId;
@property (nonatomic, copy) NSString *name;
@property (nonatomic, assign) BOOL hdrSupported;
@property (nonatomic, assign) BOOL hidden;
@property (nonatomic, assign) BOOL isRunning;
@end

@interface CRStreamSettingsData : NSObject
@property (nonatomic, assign) NSInteger width;
@property (nonatomic, assign) NSInteger height;
@property (nonatomic, assign) NSInteger framerate;
@property (nonatomic, assign) NSInteger bitrate;
@property (nonatomic, assign) NSInteger audioConfig;
@property (nonatomic, assign) NSInteger onscreenControls;
@property (nonatomic, assign) CRCodecPreference preferredCodec;
@property (nonatomic, assign) BOOL useFramePacing;
@property (nonatomic, assign) BOOL enableHdr;
@property (nonatomic, assign) BOOL playAudioOnPC;
@property (nonatomic, assign) BOOL optimizeGames;
@property (nonatomic, assign) BOOL multiController;
@property (nonatomic, assign) BOOL swapABXYButtons;
@property (nonatomic, assign) BOOL btMouseSupport;
@property (nonatomic, assign) BOOL absoluteTouchMode;
@property (nonatomic, assign) BOOL statsOverlay;
@end

@interface CRClipboardPayload : NSObject
@property (nonatomic, copy) NSString *kind; // "text" or "png"
@property (nonatomic, copy, nullable) NSString *text;
@property (nonatomic, copy, nullable) NSData *imageData;
@end

@protocol CRMoonlightBridgeDelegate <NSObject>
- (void)bridgeDidUpdateHosts:(NSArray<CRHostItem *> *)hosts;
- (void)bridgeDidUpdateIdentityFingerprint:(nullable NSString *)fingerprint error:(nullable NSString *)errorMessage;
- (void)bridgePairingDidStartForHostUUID:(NSString *)hostUUID message:(NSString *)message;
- (void)bridgePairingDidUpdateCode:(NSString *)code forHostUUID:(NSString *)hostUUID;
- (void)bridgePairingDidSucceedForHostUUID:(NSString *)hostUUID;
- (void)bridgePairingDidFailForHostUUID:(NSString *)hostUUID message:(NSString *)message;
@end

@interface CRMoonlightBridge : NSObject

@property (nonatomic, weak, nullable) id<CRMoonlightBridgeDelegate> delegate;
@property (nonatomic, weak, nullable) UINavigationController *navigationController;
@property (nonatomic, assign, readonly) BOOL isPairing;
@property (nonatomic, assign, readonly) BOOL isDemoMode;

+ (instancetype)shared;

- (void)startDiscoveryIfNeeded;
- (void)handleForeground;
- (void)handleBackground;
- (void)rescanHosts;

- (void)addHostWithAddress:(NSString *)address completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;
- (void)removeHostWithUUID:(NSString *)uuid;
- (void)wakeHostWithUUID:(NSString *)uuid completion:(void (^)(BOOL success, NSString * _Nullable message))completion;

- (void)startPairingHostWithUUID:(NSString *)uuid;
- (void)cancelPairing;

- (void)fetchAppsForHostUUID:(NSString *)uuid completion:(void (^)(NSArray<CRAppItem *> * _Nullable apps, NSString * _Nullable errorMessage))completion;
- (void)launchAppWithId:(NSString *)appId onHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;
- (void)quitRunningAppOnHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;
- (void)quickConnectDesktopOnHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;

- (void)sendClipboardText:(NSString *)text toHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;
- (void)sendClipboardPNGData:(NSData *)pngData toHostUUID:(NSString *)hostUUID completion:(void (^)(BOOL success, NSString * _Nullable errorMessage))completion;
- (void)readClipboardFromHostUUID:(NSString *)hostUUID completion:(void (^)(CRClipboardPayload * _Nullable payload, NSString * _Nullable errorMessage))completion;
- (void)cancelClipboardOperations;

- (CRStreamSettingsData *)loadSettings;
- (void)saveSettings:(CRStreamSettingsData *)settings;

+ (BOOL)validatePNGData:(NSData *)data;
+ (BOOL)validateClipboardText:(NSString *)text;

@end

NS_ASSUME_NONNULL_END
