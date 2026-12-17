// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import SwiftUI

enum CRTab: String, CaseIterable {
    case devices
    case clipboard
    case settings
}

enum CRAppearanceMode: String, CaseIterable, Identifiable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var label: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色"
        case .dark: return "深色"
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

struct CRDevice: Identifiable, Equatable {
    let id: String
    let rawName: String
    let activeAddress: String?
    let localAddress: String?
    let macAddress: String?
    let currentGameId: String?
    let state: CRHostState
    let pairState: CRPairState
    let hasCertificate: Bool
    let appCount: Int

    var displayName: String {
        let prefixes = ["ClipRelay - ", "ClipRelay – ", "ClipRelay — ", "ClipRelay-"]
        for prefix in prefixes {
            if rawName.lowercased().hasPrefix(prefix.lowercased()) {
                let stripped = String(rawName.dropFirst(prefix.count)).trimmingCharacters(in: .whitespaces)
                if !stripped.isEmpty { return stripped }
            }
        }
        return rawName.isEmpty ? "未命名电脑" : rawName
    }

    var isOnline: Bool { state == .online }
    var isOffline: Bool { state == .offline }
    var isPaired: Bool { pairState == .paired && hasCertificate }
    var canStream: Bool { isOnline && isPaired }
    var canUseClipboard: Bool { isOnline && isPaired && !(activeAddress ?? "").isEmpty }

    var preferredAddress: String {
        if let active = activeAddress, !active.isEmpty { return active }
        if let local = localAddress, !local.isEmpty { return local }
        return "暂不可用"
    }

    var statusLabel: String {
        if isOnline {
            return isPaired ? "在线 · 已配对" : "在线 · 待配对"
        }
        if isOffline { return "离线" }
        return "检测中…"
    }

    var shortStatusLabel: String {
        if isOnline { return "在线" }
        if isOffline { return "离线" }
        return "检测中…"
    }

    var connectionLabel: String {
        guard isOnline, !(activeAddress ?? "").isEmpty else { return "暂未连接" }
        return "局域网直连"
    }

    var symbolName: String {
        let lower = displayName.lowercased()
        if lower.contains("macbook") || lower.contains("laptop") || lower.contains("book") {
            return "laptopcomputer"
        }
        if lower.contains("mac mini") || lower.contains("mac studio") {
            return "macstudio"
        }
        return "desktopcomputer"
    }

    init(from item: CRHostItem) {
        self.id = item.uuid
        self.rawName = item.name
        self.activeAddress = item.activeAddress
        self.localAddress = item.localAddress
        self.macAddress = item.macAddress
        self.currentGameId = item.currentGameId
        self.state = item.state
        self.pairState = item.pairState
        self.hasCertificate = item.hasCertificate
        self.appCount = item.appCount
    }

    init(
        id: String,
        rawName: String,
        activeAddress: String?,
        localAddress: String?,
        macAddress: String?,
        currentGameId: String?,
        state: CRHostState,
        pairState: CRPairState,
        hasCertificate: Bool,
        appCount: Int
    ) {
        self.id = id
        self.rawName = rawName
        self.activeAddress = activeAddress
        self.localAddress = localAddress
        self.macAddress = macAddress
        self.currentGameId = currentGameId
        self.state = state
        self.pairState = pairState
        self.hasCertificate = hasCertificate
        self.appCount = appCount
    }
}

struct CRRemoteApp: Identifiable, Equatable {
    let id: String
    let name: String
    let hdrSupported: Bool
    let isRunning: Bool

    init(from item: CRAppItem) {
        self.id = item.appId
        self.name = item.name
        self.hdrSupported = item.hdrSupported
        self.isRunning = item.isRunning
    }

    init(id: String, name: String, hdrSupported: Bool, isRunning: Bool) {
        self.id = id
        self.name = name
        self.hdrSupported = hdrSupported
        self.isRunning = isRunning
    }

    var symbolName: String {
        let lower = name.lowercased()
        if lower.contains("desktop") || lower.contains("桌面") {
            return "macwindow"
        }
        if lower.contains("steam") || lower.contains("game") {
            return "gamecontroller.fill"
        }
        return "app.dashed"
    }
}

enum CRClipDirection: String, Codable {
    case received
    case sent

    var label: String {
        switch self {
        case .received: return "来自电脑"
        case .sent: return "已发送到电脑"
        }
    }
}

enum CRClipKind: String, Codable {
    case text
    case image
}

struct CRClipEntry: Identifiable, Codable, Equatable {
    let id: UUID
    let kind: CRClipKind
    let direction: CRClipDirection
    let deviceName: String
    let text: String?
    let imageFilename: String?
    let createdAt: Date

    var isImage: Bool { kind == .image }

    var previewText: String {
        if isImage { return "[PNG 图片]" }
        return text ?? ""
    }

    var formattedTime: String {
        CRClipEntry.timeFormatter.string(from: createdAt)
    }

    var formattedDateTime: String {
        CRClipEntry.dateTimeFormatter.string(from: createdAt)
    }

    private static let timeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    private static let dateTimeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MM-dd HH:mm"
        return f
    }()
}

struct CRPairingSession: Identifiable, Equatable {
    let id: String
    let hostName: String
    var message: String
    var verificationCode: String?
    var errorMessage: String?
}

struct CRToastMessage: Identifiable, Equatable {
    let id = UUID()
    let text: String
    let isError: Bool
}

struct CRResolutionPreset: Identifiable, Equatable {
    let id: String
    let label: String
    let width: Int
    let height: Int

    static let presets: [CRResolutionPreset] = [
        CRResolutionPreset(id: "720p", label: "720p", width: 1280, height: 720),
        CRResolutionPreset(id: "1080p", label: "1080p", width: 1920, height: 1080),
        CRResolutionPreset(id: "1440p", label: "2K", width: 2560, height: 1440),
        CRResolutionPreset(id: "4k", label: "4K", width: 3840, height: 2160),
    ]
}

struct CRStreamSettings: Equatable {
    var width: Int = 1920
    var height: Int = 1080
    var framerate: Int = 60
    var bitrate: Int = 10000
    var audioConfig: Int = 2
    var onscreenControls: Int = 0
    var preferredCodec: CRCodecPreference = .auto
    var useFramePacing: Bool = true
    var enableHdr: Bool = false
    var playAudioOnPC: Bool = false
    var optimizeGames: Bool = false
    var multiController: Bool = true
    var swapABXYButtons: Bool = false
    var btMouseSupport: Bool = false
    var absoluteTouchMode: Bool = true
    var statsOverlay: Bool = false

    static let bitrateStops: [Int] = [
        1000, 2000, 3000, 5000, 8000, 10000, 15000, 20000, 30000, 40000, 50000, 80000, 100000, 150000
    ]

    var bitrateLabel: String {
        if bitrate < 1000 {
            return "\(bitrate) Kbps"
        }
        let mbps = Double(bitrate) / 1000.0
        return mbps == floor(mbps) ? String(format: "%.0f Mbps", mbps) : String(format: "%.1f Mbps", mbps)
    }

    init() {}

    init(from data: CRStreamSettingsData) {
        self.width = data.width
        self.height = data.height
        self.framerate = data.framerate
        self.bitrate = data.bitrate
        self.audioConfig = data.audioConfig
        self.onscreenControls = data.onscreenControls
        self.preferredCodec = data.preferredCodec
        self.useFramePacing = data.useFramePacing
        self.enableHdr = data.enableHdr
        self.playAudioOnPC = data.playAudioOnPC
        self.optimizeGames = data.optimizeGames
        self.multiController = data.multiController
        self.swapABXYButtons = data.swapABXYButtons
        self.btMouseSupport = data.btMouseSupport
        self.absoluteTouchMode = data.absoluteTouchMode
        self.statsOverlay = data.statsOverlay
    }

    func toBridgeData() -> CRStreamSettingsData {
        let data = CRStreamSettingsData()
        data.width = width
        data.height = height
        data.framerate = framerate
        data.bitrate = bitrate
        data.audioConfig = audioConfig
        data.onscreenControls = onscreenControls
        data.preferredCodec = preferredCodec
        data.useFramePacing = useFramePacing
        data.enableHdr = enableHdr
        data.playAudioOnPC = playAudioOnPC
        data.optimizeGames = optimizeGames
        data.multiController = multiController
        data.swapABXYButtons = swapABXYButtons
        data.btMouseSupport = btMouseSupport
        data.absoluteTouchMode = absoluteTouchMode
        data.statsOverlay = statsOverlay
        return data
    }
}
