// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import SwiftUI
import UIKit

@MainActor
final class CRStore: NSObject, ObservableObject, CRMoonlightBridgeDelegate {
    @Published var selectedTab: CRTab = .devices
    @Published var hosts: [CRDevice] = []
    @Published var identityFingerprint: String?
    @Published var identityError: String?
    @Published var connectingHostId: String?
    @Published var pairingSession: CRPairingSession?
    @Published var toast: CRToastMessage?

    // Clipboard state
    @Published var selectedClipboardHostId: String?
    @Published var composerText: String = ""
    @Published var composerImageData: Data?
    @Published var clipboardBusy: Bool = false
    @Published var clipboardHistory: [CRClipEntry] = []
    @Published var copiedEntryIds: Set<UUID> = []

    // App list sheet state
    @Published var appListHost: CRDevice?
    @Published var loadedApps: [CRRemoteApp] = []
    @Published var loadingApps: Bool = false
    @Published var appListError: String?

    // Settings & Preferences
    @Published var streamSettings: CRStreamSettings = CRStreamSettings()
    @Published var appearanceMode: CRAppearanceMode = .system {
        didSet { UserDefaults.standard.set(appearanceMode.rawValue, forKey: Keys.appearanceMode) }
    }
    @Published var defaultMarkdownPreview: Bool = true {
        didSet { UserDefaults.standard.set(defaultMarkdownPreview, forKey: Keys.markdownPreview) }
    }
    @Published var readerFontSize: Int = 16 {
        didSet { UserDefaults.standard.set(readerFontSize, forKey: Keys.readerFontSize) }
    }

    private let bridge = CRMoonlightBridge.shared()
    private let maxHistoryCount = 30
    private var toastDismissTask: Task<Void, Never>?

    private enum Keys {
        static let appearanceMode = "cr.ios.appearanceMode"
        static let markdownPreview = "cr.ios.defaultMarkdownPreview"
        static let readerFontSize = "cr.ios.readerFontSize"
    }

    override init() {
        super.init()
        loadPreferences()
        loadHistoryFromDisk()
        streamSettings = CRStreamSettings(from: bridge.loadSettings())
        bridge.delegate = self

        if bridge.isDemoMode {
            configureDemoState()
        } else {
            bridge.startDiscoveryIfNeeded()
        }
    }

    var pairedOnlineHosts: [CRDevice] {
        hosts.filter { $0.canUseClipboard }
    }

    var activeClipboardHost: CRDevice? {
        if let id = selectedClipboardHostId, let match = pairedOnlineHosts.first(where: { $0.id == id }) {
            return match
        }
        return pairedOnlineHosts.first
    }

    var onlineHostCount: Int {
        hosts.filter(\.isOnline).count
    }

    // MARK: - Preferences

    private func loadPreferences() {
        let defaults = UserDefaults.standard
        if let raw = defaults.string(forKey: Keys.appearanceMode),
           let mode = CRAppearanceMode(rawValue: raw) {
            appearanceMode = mode
        }
        if defaults.object(forKey: Keys.markdownPreview) != nil {
            defaultMarkdownPreview = defaults.bool(forKey: Keys.markdownPreview)
        }
        let savedSize = defaults.integer(forKey: Keys.readerFontSize)
        if savedSize >= 12 && savedSize <= 32 {
            readerFontSize = savedSize
        }
    }

    func updateStreamSettings(_ transform: (inout CRStreamSettings) -> Void) {
        var next = streamSettings
        transform(&next)
        streamSettings = next
        bridge.saveSettings(next.toBridgeData())
    }

    // MARK: - Toast

    func showToast(_ message: String, isError: Bool = false) {
        toastDismissTask?.cancel()
        toast = CRToastMessage(text: message, isError: isError)
        toastDismissTask = Task {
            try? await Task.sleep(nanoseconds: isError ? 3_800_000_000 : 2_400_000_000)
            guard !Task.isCancelled else { return }
            self.toast = nil
        }
    }

    // MARK: - Devices & Discovery

    func rescanHosts() {
        if bridge.isDemoMode {
            showToast("局域网扫描已刷新")
            return
        }
        bridge.rescanHosts()
        showToast("正在扫描局域网电脑…")
    }

    func addHost(address: String, completion: @escaping (Bool, String?) -> Void) {
        if bridge.isDemoMode {
            let trimmed = address.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else {
                completion(false, "请输入电脑的局域网 IP 或主机名。")
                return
            }
            let added = CRDevice(
                id: UUID().uuidString,
                rawName: trimmed,
                activeAddress: trimmed.contains(":") ? trimmed : "\(trimmed):48789",
                localAddress: trimmed,
                macAddress: nil,
                currentGameId: nil,
                state: .online,
                pairState: .unpaired,
                hasCertificate: false,
                appCount: 0
            )
            hosts.append(added)
            showToast("已添加 \(added.displayName)")
            completion(true, nil)
            return
        }
        bridge.addHost(withAddress: address) { [weak self] success, errorMessage in
            Task { @MainActor in
                if success {
                    self?.showToast("已添加电脑，可开始配对或连接")
                }
                completion(success, errorMessage)
            }
        }
    }

    func removeHost(_ device: CRDevice) {
        if bridge.isDemoMode {
            hosts.removeAll { $0.id == device.id }
            syncSelectedClipboardHost()
            showToast("已移除「\(device.displayName)」")
            return
        }
        bridge.removeHost(withUUID: device.id)
        showToast("已移除「\(device.displayName)」")
    }

    func wakeHost(_ device: CRDevice) {
        if bridge.isDemoMode {
            showToast("已向 \(device.displayName) 发送唤醒包")
            return
        }
        bridge.wakeHost(withUUID: device.id) { [weak self] success, message in
            Task { @MainActor in
                self?.showToast(message ?? (success ? "已发送唤醒包" : "唤醒失败"), isError: !success)
            }
        }
    }

    // MARK: - Pairing

    func startPairing(_ device: CRDevice) {
        if bridge.isDemoMode {
            pairingSession = CRPairingSession(
                id: device.id,
                hostName: device.displayName,
                message: "请在电脑端允许这台 iPhone / iPad，并核对两端标识完全一致。",
                verificationCode: "A4F2 8B91 C03D",
                errorMessage: nil
            )
            return
        }
        pairingSession = CRPairingSession(
            id: device.id,
            hostName: device.displayName,
            message: "正在联系电脑…",
            verificationCode: nil,
            errorMessage: nil
        )
        bridge.startPairingHost(withUUID: device.id)
    }

    func cancelPairing() {
        if !bridge.isDemoMode {
            bridge.cancelPairing()
        }
        pairingSession = nil
    }

    // MARK: - Apps & Streaming

    func quickConnectDesktop(_ device: CRDevice) {
        guard device.canStream else {
            if device.isOnline && !device.isPaired {
                startPairing(device)
            } else {
                rescanHosts()
            }
            return
        }
        if bridge.isDemoMode {
            showToast("演示模式：已准备推入 Moonlight 串流视图")
            return
        }
        connectingHostId = device.id
        bridge.quickConnectDesktop(onHostUUID: device.id) { [weak self] success, errorMessage in
            Task { @MainActor in
                self?.connectingHostId = nil
                if !success, let errorMessage {
                    self?.showToast(errorMessage, isError: true)
                }
            }
        }
    }

    func openAppList(for device: CRDevice) {
        appListHost = device
        loadedApps = []
        appListError = nil
        if bridge.isDemoMode {
            loadingApps = false
            loadedApps = [
                CRRemoteApp(id: "1", name: "Desktop", hdrSupported: true, isRunning: device.currentGameId == "1"),
                CRRemoteApp(id: "2", name: "Xcode Workspace", hdrSupported: false, isRunning: false),
                CRRemoteApp(id: "3", name: "Terminal", hdrSupported: false, isRunning: false),
            ]
            return
        }
        loadingApps = true
        bridge.fetchApps(forHostUUID: device.id) { [weak self] apps, errorMessage in
            Task { @MainActor in
                guard let self, self.appListHost?.id == device.id else { return }
                self.loadingApps = false
                if let apps {
                    self.loadedApps = apps.map(CRRemoteApp.init(from:))
                } else {
                    self.appListError = errorMessage ?? "无法获取应用列表"
                }
            }
        }
    }

    func launchApp(_ app: CRRemoteApp, on device: CRDevice) {
        if bridge.isDemoMode {
            appListHost = nil
            showToast("演示模式：正在启动 \(app.name)")
            return
        }
        appListHost = nil
        connectingHostId = device.id
        bridge.launchApp(withId: app.id, onHostUUID: device.id) { [weak self] success, errorMessage in
            Task { @MainActor in
                self?.connectingHostId = nil
                if !success, let errorMessage {
                    self?.showToast(errorMessage, isError: true)
                }
            }
        }
    }

    func quitRunningApp(on device: CRDevice) {
        if bridge.isDemoMode {
            showToast("演示模式：已请求结束运行中的远端应用")
            return
        }
        bridge.quitRunningApp(onHostUUID: device.id) { [weak self] success, errorMessage in
            Task { @MainActor in
                if success {
                    self?.showToast("已结束远端运行的应用")
                    if let current = self?.appListHost, current.id == device.id {
                        self?.openAppList(for: current)
                    }
                } else {
                    self?.showToast(errorMessage ?? "结束远端应用失败", isError: true)
                }
            }
        }
    }

    func openClipboard(for device: CRDevice) {
        selectedClipboardHostId = device.id
        selectedTab = .clipboard
    }

    // MARK: - Clipboard Actions (Explicit User Action Only)

    func pasteFromSystemPasteboard() {
        let pasteboard = UIPasteboard.general
        if pasteboard.hasImages, let image = pasteboard.image {
            guard let png = image.pngData(), CRMoonlightBridge.validatePNGData(png) else {
                showToast("图片无效或超过限制（≤ 4096px / 600 万像素 / 8 MB）", isError: true)
                return
            }
            composerImageData = png
            composerText = ""
            showToast("已粘贴本机图片，点击「发送到电脑」即可传输")
            return
        }
        if let text = pasteboard.string, CRMoonlightBridge.validateClipboardText(text) {
            composerImageData = nil
            composerText = text
            showToast("已粘贴本机文本")
            return
        }
        showToast("本机剪贴板没有可发送的内容，或超过 1 MB 限制", isError: true)
    }

    func copyComposerToSystemPasteboard() {
        if let png = composerImageData {
            UIPasteboard.general.setData(png, forPasteboardType: "public.png")
            showToast("已将图片复制到本机剪贴板")
            return
        }
        if CRMoonlightBridge.validateClipboardText(composerText) {
            UIPasteboard.general.string = composerText
            showToast("已将文本复制到本机剪贴板")
            return
        }
        showToast("当前没有可复制的内容", isError: true)
    }

    func clearComposer() {
        composerText = ""
        composerImageData = nil
    }

    func sendComposerToActiveHost() {
        guard let host = activeClipboardHost else {
            showToast("请先选择一台在线且已配对的电脑", isError: true)
            return
        }
        if let png = composerImageData {
            if bridge.isDemoMode {
                recordClip(kind: .image, direction: .sent, deviceName: host.displayName, text: nil, imageData: png)
                showToast("已发送图片到 \(host.displayName)")
                return
            }
            clipboardBusy = true
            bridge.sendClipboardPNGData(png, toHostUUID: host.id) { [weak self] success, errorMessage in
                Task { @MainActor in
                    guard let self else { return }
                    self.clipboardBusy = false
                    if success {
                        self.recordClip(kind: .image, direction: .sent, deviceName: host.displayName, text: nil, imageData: png)
                        self.showToast("已发送到 \(host.displayName)，电脑端可直接粘贴")
                    } else {
                        self.showToast(errorMessage ?? "发送图片失败", isError: true)
                    }
                }
            }
            return
        }

        let payloadText = composerText
        guard CRMoonlightBridge.validateClipboardText(payloadText) else {
            showToast("请输入不超过 1 MB 的文本内容", isError: true)
            return
        }
        if bridge.isDemoMode {
            recordClip(kind: .text, direction: .sent, deviceName: host.displayName, text: payloadText, imageData: nil)
            showToast("已发送到 \(host.displayName)")
            return
        }
        clipboardBusy = true
        bridge.sendClipboardText(payloadText, toHostUUID: host.id) { [weak self] success, errorMessage in
            Task { @MainActor in
                guard let self else { return }
                self.clipboardBusy = false
                if success {
                    self.recordClip(kind: .text, direction: .sent, deviceName: host.displayName, text: payloadText, imageData: nil)
                    self.showToast("已发送到 \(host.displayName)，电脑端可直接粘贴")
                } else {
                    self.showToast(errorMessage ?? "发送失败", isError: true)
                }
            }
        }
    }

    func readClipboardFromActiveHost() {
        guard let host = activeClipboardHost else {
            showToast("请先选择一台在线且已配对的电脑", isError: true)
            return
        }
        if bridge.isDemoMode {
            let sample = "## 已从 \(host.displayName) 读取\n\n`curl -s https://192.168.1.10:48791/v1/clipboard`"
            composerImageData = nil
            composerText = sample
            recordClip(kind: .text, direction: .received, deviceName: host.displayName, text: sample, imageData: nil)
            showToast("已读取 \(host.displayName) 的剪贴板")
            return
        }
        clipboardBusy = true
        bridge.readClipboard(fromHostUUID: host.id) { [weak self] payload, errorMessage in
            Task { @MainActor in
                guard let self else { return }
                self.clipboardBusy = false
                guard let payload else {
                    self.showToast(errorMessage ?? "读取电脑剪贴板失败", isError: true)
                    return
                }
                if payload.kind == "png", let data = payload.imageData {
                    self.composerImageData = data
                    self.composerText = ""
                    self.recordClip(kind: .image, direction: .received, deviceName: host.displayName, text: nil, imageData: data)
                    self.showToast("已读取电脑图片，点击「复制」即可粘贴")
                } else if let text = payload.text {
                    self.composerImageData = nil
                    self.composerText = text
                    self.recordClip(kind: .text, direction: .received, deviceName: host.displayName, text: text, imageData: nil)
                    self.showToast("已读取电脑文本，点击「复制」即可粘贴")
                }
            }
        }
    }

    func copyHistoryEntry(_ entry: CRClipEntry) {
        if entry.isImage, let data = imageData(for: entry) {
            UIPasteboard.general.setData(data, forPasteboardType: "public.png")
        } else if let text = entry.text {
            UIPasteboard.general.string = text
        } else {
            return
        }
        copiedEntryIds.insert(entry.id)
        showToast("已复制到本机剪贴板")
    }

    func sendHistoryEntry(_ entry: CRClipEntry) {
        if entry.isImage, let data = imageData(for: entry) {
            composerImageData = data
            composerText = ""
        } else if let text = entry.text {
            composerImageData = nil
            composerText = text
        }
        sendComposerToActiveHost()
    }

    func clearHistory() {
        let dir = historyDirectoryURL()
        for entry in clipboardHistory {
            if let file = entry.imageFilename {
                try? FileManager.default.removeItem(at: dir.appendingPathComponent(file))
            }
        }
        clipboardHistory = []
        copiedEntryIds = []
        saveHistoryToDisk()
        showToast("已清空剪贴板历史")
    }

    func imageData(for entry: CRClipEntry) -> Data? {
        guard let filename = entry.imageFilename else { return nil }
        return try? Data(contentsOf: historyDirectoryURL().appendingPathComponent(filename))
    }

    // MARK: - Local History Persistence

    private func historyDirectoryURL() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("ClipRelayClipboard", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func historyIndexURL() -> URL {
        historyDirectoryURL().appendingPathComponent("history.json")
    }

    private func loadHistoryFromDisk() {
        guard let data = try? Data(contentsOf: historyIndexURL()),
              let decoded = try? JSONDecoder().decode([CRClipEntry].self, from: data) else {
            return
        }
        clipboardHistory = decoded
    }

    private func saveHistoryToDisk() {
        guard !bridge.isDemoMode else { return }
        if let data = try? JSONEncoder().encode(clipboardHistory) {
            try? data.write(to: historyIndexURL(), options: .atomic)
        }
    }

    private func recordClip(kind: CRClipKind, direction: CRClipDirection, deviceName: String, text: String?, imageData: Data?) {
        let id = UUID()
        var imageFilename: String? = nil
        if kind == .image, let imageData {
            let name = "\(id.uuidString).png"
            try? imageData.write(to: historyDirectoryURL().appendingPathComponent(name), options: .atomic)
            imageFilename = name
        }
        let entry = CRClipEntry(
            id: id,
            kind: kind,
            direction: direction,
            deviceName: deviceName,
            text: text,
            imageFilename: imageFilename,
            createdAt: Date()
        )
        clipboardHistory.insert(entry, at: 0)
        if clipboardHistory.count > maxHistoryCount {
            let overflow = clipboardHistory.dropFirst(maxHistoryCount)
            let dir = historyDirectoryURL()
            for old in overflow {
                if let file = old.imageFilename {
                    try? FileManager.default.removeItem(at: dir.appendingPathComponent(file))
                }
            }
            clipboardHistory = Array(clipboardHistory.prefix(maxHistoryCount))
        }
        saveHistoryToDisk()
    }

    private func syncSelectedClipboardHost() {
        if let id = selectedClipboardHostId, pairedOnlineHosts.contains(where: { $0.id == id }) {
            return
        }
        selectedClipboardHostId = pairedOnlineHosts.first?.id
    }

    // MARK: - CRMoonlightBridgeDelegate

    nonisolated func bridgeDidUpdateHosts(_ items: [CRHostItem]) {
        let mapped = items.map(CRDevice.init(from:))
        Task { @MainActor in
            self.hosts = mapped
            self.syncSelectedClipboardHost()
        }
    }

    nonisolated func bridgeDidUpdateIdentityFingerprint(_ fingerprint: String?, error errorMessage: String?) {
        Task { @MainActor in
            self.identityFingerprint = fingerprint
            self.identityError = errorMessage
        }
    }

    nonisolated func bridgePairingDidStart(forHostUUID hostUUID: String, message: String) {
        Task { @MainActor in
            let hostName = self.hosts.first(where: { $0.id == hostUUID })?.displayName ?? "电脑"
            self.pairingSession = CRPairingSession(
                id: hostUUID,
                hostName: hostName,
                message: message,
                verificationCode: self.pairingSession?.verificationCode,
                errorMessage: nil
            )
        }
    }

    nonisolated func bridgePairingDidUpdateCode(_ code: String, forHostUUID hostUUID: String) {
        Task { @MainActor in
            guard var current = self.pairingSession, current.id == hostUUID else { return }
            current.verificationCode = code
            current.message = "请在电脑端确认允许此设备，并核对两端标识完全一致。请求将在两分钟后失效。"
            self.pairingSession = current
        }
    }

    nonisolated func bridgePairingDidSucceed(forHostUUID hostUUID: String) {
        Task { @MainActor in
            let name = self.hosts.first(where: { $0.id == hostUUID })?.displayName ?? "电脑"
            self.pairingSession = nil
            self.showToast("已与「\(name)」完成加密配对")
        }
    }

    nonisolated func bridgePairingDidFail(forHostUUID hostUUID: String, message: String) {
        Task { @MainActor in
            if var current = self.pairingSession, current.id == hostUUID {
                current.errorMessage = message
                self.pairingSession = current
            } else {
                self.showToast(message, isError: true)
            }
        }
    }

    // MARK: - Optional Simulator Demo State (Only via --cr-ui-demo launch arg)

    private func configureDemoState() {
        let args = ProcessInfo.processInfo.arguments
        if let tabArg = args.first(where: { $0.hasPrefix("--cr-demo-tab=") }) {
            let val = String(tabArg.dropFirst("--cr-demo-tab=".count))
            if let tab = CRTab(rawValue: val) { selectedTab = tab }
        }
        if let appearanceArg = args.first(where: { $0.hasPrefix("--cr-demo-appearance=") }) {
            let val = String(appearanceArg.dropFirst("--cr-demo-appearance=".count))
            if let mode = CRAppearanceMode(rawValue: val) { appearanceMode = mode }
        }

        identityFingerprint = "A4F2 8B91 C03D 7E14"
        hosts = [
            CRDevice(
                id: "demo-macbook",
                rawName: "ClipRelay - MacBook Pro M4",
                activeAddress: "192.168.1.18:48789",
                localAddress: "192.168.1.18:48789",
                macAddress: "A4:83:E7:21:9C:04",
                currentGameId: "1",
                state: .online,
                pairState: .paired,
                hasCertificate: true,
                appCount: 3
            ),
            CRDevice(
                id: "demo-win-workstation",
                rawName: "ClipRelay - Studio-RTX4090",
                activeAddress: "192.168.1.42:48789",
                localAddress: "192.168.1.42:48789",
                macAddress: "D8:5E:D3:44:10:AB",
                currentGameId: "0",
                state: .online,
                pairState: .paired,
                hasCertificate: true,
                appCount: 2
            ),
            CRDevice(
                id: "demo-nearby-mini",
                rawName: "Mac mini 研发机",
                activeAddress: "192.168.1.65:48789",
                localAddress: "192.168.1.65:48789",
                macAddress: nil,
                currentGameId: nil,
                state: .online,
                pairState: .unpaired,
                hasCertificate: false,
                appCount: 0
            ),
            CRDevice(
                id: "demo-offline-pc",
                rawName: "家用主机 · DeskPC",
                activeAddress: nil,
                localAddress: "192.168.1.90:48789",
                macAddress: "70:85:C2:AA:51:09",
                currentGameId: nil,
                state: .offline,
                pairState: .paired,
                hasCertificate: true,
                appCount: 1
            ),
        ]
        selectedClipboardHostId = "demo-macbook"
        let now = Date()
        clipboardHistory = [
            CRClipEntry(
                id: UUID(),
                kind: .text,
                direction: .received,
                deviceName: "MacBook Pro M4",
                text: """
                # ClipRelay 发布检查清单

                - **mTLS 证书固定**：首次配对核对 12 位验证码
                - **全链路加密**：RTSP、视频、音频、控制通道强制加密

                ```bash
                python3 scripts/build_ios_client.py --sdk iphonesimulator
                ```
                """,
                imageFilename: nil,
                createdAt: now.addingTimeInterval(-120)
            ),
            CRClipEntry(
                id: UUID(),
                kind: .text,
                direction: .sent,
                deviceName: "Studio-RTX4090",
                text: "ssh dev@192.168.1.42 -p 2222 'git status --short'",
                imageFilename: nil,
                createdAt: now.addingTimeInterval(-900)
            ),
            CRClipEntry(
                id: UUID(),
                kind: .text,
                direction: .received,
                deviceName: "MacBook Pro M4",
                text: "会议纪要：本周五前完成 iOS 端 SwiftUI 改版验收，确认 1080p/60fps 串流与剪贴板双向同步正常。",
                imageFilename: nil,
                createdAt: now.addingTimeInterval(-3600)
            ),
        ]
    }
}
