// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI

struct CRDevicesView: View {
    @ObservedObject var store: CRStore
    @State private var showAddSheet = false
    @State private var actionsDevice: CRDevice?
    @State private var readerEntry: CRClipEntry?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    statusStrip

                    if let identityError = store.identityError {
                        identityAlertCard(identityError)
                    }

                    if store.hosts.isEmpty {
                        emptyDevicesCard
                    } else {
                        VStack(spacing: 12) {
                            ForEach(store.hosts) { device in
                                CRDeviceCard(
                                    device: device,
                                    isConnecting: store.connectingHostId == device.id,
                                    anyBusy: store.connectingHostId != nil,
                                    onPrimaryAction: {
                                        if device.canStream {
                                            store.quickConnectDesktop(device)
                                        } else if device.isOnline && !device.isPaired {
                                            store.startPairing(device)
                                        } else if device.isOffline {
                                            store.wakeHost(device)
                                        } else {
                                            store.rescanHosts()
                                        }
                                    },
                                    onApps: { store.openAppList(for: device) },
                                    onClipboard: { store.openClipboard(for: device) },
                                    onMore: { actionsDevice = device }
                                )
                            }
                        }
                    }

                    recentClipboardSection
                }
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, 28)
            }
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .refreshable {
                store.rescanHosts()
            }
            .navigationTitle("我的设备")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    HStack(spacing: 10) {
                        Button {
                            store.rescanHosts()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 15, weight: .semibold))
                        }
                        .accessibilityLabel("重新扫描局域网")

                        Button {
                            showAddSheet = true
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "plus")
                                    .font(.system(size: 13, weight: .bold))
                                Text("添加")
                                    .font(.system(size: 14, weight: .semibold))
                            }
                            .foregroundColor(CRTheme.onRelayBlue)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(CRTheme.relayBlue))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .sheet(isPresented: $showAddSheet) {
                CRAddDeviceSheet(store: store)
                    .preferredColorScheme(store.appearanceMode.colorScheme)
            }
            .sheet(item: $actionsDevice) { device in
                CRDeviceActionsSheet(
                    device: device,
                    onConnect: {
                        actionsDevice = nil
                        store.quickConnectDesktop(device)
                    },
                    onOpenApps: {
                        actionsDevice = nil
                        store.openAppList(for: device)
                    },
                    onOpenClipboard: {
                        actionsDevice = nil
                        store.openClipboard(for: device)
                    },
                    onPair: {
                        actionsDevice = nil
                        store.startPairing(device)
                    },
                    onWake: {
                        actionsDevice = nil
                        store.wakeHost(device)
                    },
                    onRemove: {
                        actionsDevice = nil
                        store.removeHost(device)
                    }
                )
                .preferredColorScheme(store.appearanceMode.colorScheme)
            }
            .sheet(item: $readerEntry) { entry in
                CRClipboardReaderSheet(store: store, entry: entry)
                    .preferredColorScheme(store.appearanceMode.colorScheme)
            }
        }
    }

    private var statusStrip: some View {
        HStack(spacing: 8) {
            Circle()
                .fill(store.onlineHostCount > 0 ? CRTheme.signalGreen : CRTheme.inkSecondary.opacity(0.6))
                .frame(width: 7, height: 7)
            Text(store.onlineHostCount > 0
                 ? "局域网已发现 \(store.onlineHostCount) 台在线电脑"
                 : "局域网发现运行中 · 下拉可刷新")
                .font(.system(size: 13, weight: .medium))
                .foregroundColor(CRTheme.inkSecondary)
            Spacer()
            CRStatusBadge(
                text: "mTLS 加密",
                tint: CRTheme.signalGreen,
                background: CRTheme.signalTint,
                icon: "lock.shield.fill"
            )
        }
        .padding(.horizontal, 2)
    }

    private func identityAlertCard(_ message: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "key.slash.fill")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(CRTheme.dangerRed)
            VStack(alignment: .leading, spacing: 4) {
                Text("安全配对身份不可用")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(CRTheme.dangerRed)
                Text(message)
                    .font(.system(size: 13))
                    .foregroundColor(CRTheme.inkSecondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .crCard(radius: 16, padding: 14, fill: CRTheme.dangerTint)
    }

    private var emptyDevicesCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(CRTheme.relayTint)
                    .frame(width: 52, height: 52)
                Image(systemName: "desktopcomputer")
                    .font(.system(size: 24, weight: .medium))
                    .foregroundColor(CRTheme.relayBlue)
            }
            VStack(alignment: .leading, spacing: 6) {
                Text("连接你的第一台电脑")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(CRTheme.inkPrimary)
                Text("确保电脑与手机在同一局域网并在 ClipRelay 开启远程访问，或手动输入电脑 IP 地址。")
                    .font(.system(size: 14))
                    .foregroundColor(CRTheme.inkSecondary)
                    .lineSpacing(3)
            }
            Button {
                showAddSheet = true
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "plus.circle.fill")
                    Text("添加电脑")
                        .font(.system(size: 15, weight: .semibold))
                }
                .foregroundColor(CRTheme.onRelayBlue)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 13)
                .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(CRTheme.relayBlue))
            }
            .buttonStyle(.plain)
        }
        .crCard(radius: 20, padding: 20)
    }

    private var recentClipboardSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("最近剪贴板")
                    .font(.system(size: 17, weight: .bold))
                    .foregroundColor(CRTheme.inkPrimary)
                Spacer()
                Button {
                    store.selectedTab = .clipboard
                } label: {
                    HStack(spacing: 3) {
                        Text("全部")
                            .font(.system(size: 14, weight: .semibold))
                        Image(systemName: "chevron.right")
                            .font(.system(size: 12, weight: .semibold))
                    }
                    .foregroundColor(CRTheme.relayBlue)
                }
                .buttonStyle(.plain)
            }
            .padding(.top, 6)

            if let latest = store.clipboardHistory.first {
                CRClipHistoryCard(
                    entry: latest,
                    imageData: store.imageData(for: latest),
                    isCopied: store.copiedEntryIds.contains(latest.id),
                    onOpen: { readerEntry = latest },
                    onCopy: { store.copyHistoryEntry(latest) }
                )
            } else {
                HStack(spacing: 12) {
                    Image(systemName: "doc.on.clipboard")
                        .font(.system(size: 20))
                        .foregroundColor(CRTheme.inkSecondary)
                    Text("读取或发送到电脑的文本与截图将显示在这里。")
                        .font(.system(size: 14))
                        .foregroundColor(CRTheme.inkSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .crCard(radius: 18, padding: 18)
            }
        }
    }
}

// MARK: - Device Card

private struct CRDeviceCard: View {
    let device: CRDevice
    let isConnecting: Bool
    let anyBusy: Bool
    let onPrimaryAction: () -> Void
    let onApps: () -> Void
    let onClipboard: () -> Void
    let onMore: () -> Void

    private var iconTint: Color {
        if device.canStream { return CRTheme.relayBlue }
        if device.isOnline && !device.isPaired { return CRTheme.warningAmber }
        return CRTheme.inkSecondary
    }

    private var iconBackground: Color {
        if device.canStream { return CRTheme.relayTint }
        if device.isOnline && !device.isPaired { return CRTheme.warningTint }
        return CRTheme.surfaceSecondary
    }

    private var statusColor: Color {
        if device.canStream { return CRTheme.signalGreen }
        if device.isOnline && !device.isPaired { return CRTheme.warningAmber }
        return CRTheme.inkSecondary
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .fill(iconBackground)
                        .frame(width: 44, height: 44)
                    Image(systemName: device.symbolName)
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(iconTint)
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text(device.displayName)
                        .font(.system(size: 15.5, weight: .bold))
                        .foregroundColor(CRTheme.inkPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)

                    HStack(spacing: 5) {
                        if isConnecting {
                            ProgressView()
                                .scaleEffect(0.7)
                                .frame(width: 10, height: 10)
                        } else {
                            Circle()
                                .fill(statusColor)
                                .frame(width: 7, height: 7)
                        }
                        Text(isConnecting ? "正在连接…" : device.statusLabel)
                            .font(.system(size: 12.5, weight: .medium))
                            .foregroundColor(statusColor)
                    }

                    Text(device.preferredAddress)
                        .font(.system(size: 11.5, design: .monospaced))
                        .foregroundColor(CRTheme.inkSecondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 4)

                HStack(spacing: 6) {
                    primaryButton
                    Button(action: onMore) {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(CRTheme.inkSecondary)
                            .frame(width: 30, height: 30)
                            .background(Circle().fill(CRTheme.surfaceSecondary))
                    }
                    .buttonStyle(.plain)
                    .disabled(anyBusy)
                    .accessibilityLabel("\(device.displayName) 更多操作")
                }
            }

            if device.canStream {
                Divider()
                    .overlay(CRTheme.hairline.opacity(0.5))

                HStack(spacing: 8) {
                    CRCardQuickChip(title: "应用列表", icon: "square.grid.2x2", action: onApps)
                    CRCardQuickChip(title: "剪贴板收发", icon: "doc.on.clipboard", action: onClipboard)
                    Spacer()
                    if let running = device.currentGameId, !running.isEmpty, running != "0" {
                        CRStatusBadge(
                            text: "会话中",
                            tint: CRTheme.signalGreen,
                            background: CRTheme.signalTint,
                            icon: "play.fill"
                        )
                    }
                }
            }
        }
        .crCard(radius: 20, padding: 15)
    }

    @ViewBuilder
    private var primaryButton: some View {
        if device.canStream {
            Button(action: onPrimaryAction) {
                Text(isConnecting ? "连接中" : "连接桌面")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(CRTheme.onRelayBlue)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 7.5)
                    .background(Capsule().fill(CRTheme.relayBlue))
            }
            .buttonStyle(.plain)
            .disabled(anyBusy)
        } else if device.isOnline && !device.isPaired {
            Button(action: onPrimaryAction) {
                Text("配对")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(CRTheme.relayBlue)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 7.5)
                    .background(Capsule().fill(CRTheme.relayTint))
            }
            .buttonStyle(.plain)
            .disabled(anyBusy)
        } else {
            Button(action: onPrimaryAction) {
                Text(device.isOffline ? "唤醒" : "刷新")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(CRTheme.inkSecondary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 7.5)
                    .background(Capsule().fill(CRTheme.surfaceSecondary))
            }
            .buttonStyle(.plain)
            .disabled(anyBusy)
        }
    }
}

private struct CRCardQuickChip: View {
    let title: String
    let icon: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 12, weight: .medium))
                Text(title)
                    .font(.system(size: 12.5, weight: .medium))
            }
            .foregroundColor(CRTheme.inkPrimary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(CRTheme.surfaceSecondary)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Add Device Sheet

struct CRAddDeviceSheet: View {
    @ObservedObject var store: CRStore
    @Environment(\.dismiss) private var dismiss
    @State private var addressText: String = ""
    @State private var isSubmitting: Bool = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("手动添加局域网电脑")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(CRTheme.inkPrimary)
                        Text("输入电脑的局域网 IP 或主机名（默认端口 48789，可填 IP:端口）。请先在电脑端 ClipRelay 中开启远程访问。")
                            .font(.system(size: 13.5))
                            .foregroundColor(CRTheme.inkSecondary)
                            .lineSpacing(3)
                    }

                    VStack(alignment: .leading, spacing: 10) {
                        TextField("例如 192.168.1.10 或 192.168.1.10:48789", text: $addressText)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .font(.system(size: 15, design: .monospaced))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 13)
                            .background(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(CRTheme.surfaceSecondary)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .strokeBorder(CRTheme.hairline, lineWidth: 0.75)
                            )

                        if let errorMessage {
                            Text(errorMessage)
                                .font(.system(size: 13))
                                .foregroundColor(CRTheme.dangerRed)
                        }

                        Button {
                            submit()
                        } label: {
                            HStack(spacing: 8) {
                                if isSubmitting {
                                    ProgressView()
                                        .tint(CRTheme.onRelayBlue)
                                }
                                Text(isSubmitting ? "正在连接电脑…" : "添加设备")
                                    .font(.system(size: 15, weight: .semibold))
                            }
                            .foregroundColor(CRTheme.onRelayBlue)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(
                                RoundedRectangle(cornerRadius: 13, style: .continuous)
                                    .fill(addressText.trimmingCharacters(in: .whitespaces).isEmpty || isSubmitting
                                          ? CRTheme.relayBlue.opacity(0.45)
                                          : CRTheme.relayBlue)
                            )
                        }
                        .buttonStyle(.plain)
                        .disabled(addressText.trimmingCharacters(in: .whitespaces).isEmpty || isSubmitting)
                    }
                    .crCard(radius: 18, padding: 16)

                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Image(systemName: "bonjour")
                                .foregroundColor(CRTheme.relayBlue)
                            Text("局域网自动发现")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(CRTheme.inkPrimary)
                            Spacer()
                            Button("重新扫描") {
                                store.rescanHosts()
                            }
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(CRTheme.relayBlue)
                        }
                        Text("ClipRelay 同时通过 Bonjour（_nvstream._tcp）发现同一 Wi-Fi 下的电脑，发现后会自动出现在「我的设备」列表。")
                            .font(.system(size: 13))
                            .foregroundColor(CRTheme.inkSecondary)
                            .lineSpacing(3)
                    }
                    .crCard(radius: 18, padding: 16)
                }
                .padding(20)
            }
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationTitle("添加设备")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func submit() {
        isSubmitting = true
        errorMessage = nil
        store.addHost(address: addressText) { success, err in
            isSubmitting = false
            if success {
                dismiss()
            } else {
                errorMessage = err ?? "无法添加电脑，请检查地址和网络。"
            }
        }
    }
}

// MARK: - Pairing Sheet

struct CRPairingSheet: View {
    let session: CRPairingSession
    let onCancel: () -> Void
    let onRetry: () -> Void

    var body: some View {
        NavigationStack {
            VStack(spacing: 22) {
                Spacer(minLength: 8)

                ZStack {
                    Circle()
                        .fill(session.errorMessage == nil ? CRTheme.relayTint : CRTheme.dangerTint)
                        .frame(width: 72, height: 72)
                    Image(systemName: session.errorMessage == nil ? "lock.shield.fill" : "exclamationmark.shield.fill")
                        .font(.system(size: 32, weight: .semibold))
                        .foregroundColor(session.errorMessage == nil ? CRTheme.relayBlue : CRTheme.dangerRed)
                }

                VStack(spacing: 6) {
                    Text(session.errorMessage == nil ? "配对「\(session.hostName)」" : "配对未完成")
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(CRTheme.inkPrimary)
                    Text(session.errorMessage ?? session.message)
                        .font(.system(size: 14))
                        .foregroundColor(CRTheme.inkSecondary)
                        .multilineTextAlignment(.center)
                        .lineSpacing(4)
                        .padding(.horizontal, 12)
                }

                if session.errorMessage == nil {
                    if let code = session.verificationCode, !code.isEmpty {
                        VStack(spacing: 8) {
                            Text("两端核对标识")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(CRTheme.inkSecondary)
                            Text(code)
                                .font(.system(size: 28, weight: .bold, design: .monospaced))
                                .tracking(2.5)
                                .foregroundColor(CRTheme.relayBlue)
                                .padding(.horizontal, 24)
                                .padding(.vertical, 16)
                                .background(
                                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                                        .fill(CRTheme.relayTint.opacity(0.85))
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                                        .strokeBorder(CRTheme.relayBlue.opacity(0.25), lineWidth: 1)
                                )
                        }
                    } else {
                        ProgressView()
                            .scaleEffect(1.1)
                            .padding(.vertical, 18)
                    }
                }

                Spacer()

                VStack(spacing: 10) {
                    if session.errorMessage != nil {
                        Button(action: onRetry) {
                            Text("重新发起配对")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(CRTheme.onRelayBlue)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(CRTheme.relayBlue))
                        }
                        .buttonStyle(.plain)
                    }
                    Button(action: onCancel) {
                        Text(session.errorMessage == nil ? "取消配对" : "关闭")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(CRTheme.inkPrimary)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(CRTheme.surfaceSecondary))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(24)
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
        }
        .interactiveDismissDisabled(session.errorMessage == nil)
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - Device Actions Sheet (Aligned with Android ComputerActionsSheet.kt)

struct CRDeviceActionsSheet: View {
    let device: CRDevice
    let onConnect: () -> Void
    let onOpenApps: () -> Void
    let onOpenClipboard: () -> Void
    let onPair: () -> Void
    let onWake: () -> Void
    let onRemove: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var showRemoveConfirm = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    // Header
                    HStack(spacing: 12) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .fill(CRTheme.relayTint)
                                .frame(width: 48, height: 48)
                            Image(systemName: device.symbolName)
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundColor(CRTheme.relayBlue)
                        }
                        VStack(alignment: .leading, spacing: 4) {
                            Text(device.displayName)
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(CRTheme.inkPrimary)
                            HStack(spacing: 6) {
                                Circle()
                                    .fill(device.isOnline ? CRTheme.signalGreen : CRTheme.inkSecondary)
                                    .frame(width: 6, height: 6)
                                Text("\(device.shortStatusLabel) · \(device.connectionLabel)")
                                    .font(.system(size: 13))
                                    .foregroundColor(CRTheme.inkSecondary)
                            }
                        }
                        Spacer()
                    }

                    // Quick Actions 3-up tiles
                    VStack(alignment: .leading, spacing: 10) {
                        Text("快捷操作")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(CRTheme.inkSecondary)
                        HStack(spacing: 10) {
                            actionTile(title: "连接桌面", icon: "play.display", enabled: device.canStream, action: onConnect)
                            actionTile(title: "应用列表", icon: "square.grid.2x2", enabled: device.canStream, action: onOpenApps)
                            actionTile(title: "剪贴板", icon: "doc.on.clipboard", enabled: device.canUseClipboard, action: onOpenClipboard)
                        }
                    }

                    // Connection & Details group
                    VStack(alignment: .leading, spacing: 10) {
                        Text("连接与设备")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(CRTheme.inkSecondary)

                        VStack(spacing: 0) {
                            detailRow(label: "当前地址", value: device.preferredAddress, monospaced: true)
                            Divider().padding(.leading, 16)
                            detailRow(label: "配对状态", value: device.isPaired ? "已固定证书" : "未配对", monospaced: false)
                            if let mac = device.macAddress, !mac.isEmpty {
                                Divider().padding(.leading, 16)
                                detailRow(label: "MAC 地址", value: mac, monospaced: true)
                            }
                            if device.isOnline && !device.isPaired {
                                Divider().padding(.leading, 16)
                                Button(action: onPair) {
                                    HStack {
                                        Image(systemName: "lock.open.rotation")
                                            .foregroundColor(CRTheme.relayBlue)
                                        Text("立即配对")
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundColor(CRTheme.relayBlue)
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundColor(CRTheme.inkSecondary)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 14)
                                }
                                .buttonStyle(.plain)
                            }
                            Divider().padding(.leading, 16)
                            Button(action: onWake) {
                                HStack {
                                    Image(systemName: "power")
                                        .foregroundColor(device.isOffline ? CRTheme.relayBlue : CRTheme.inkSecondary)
                                    Text("唤醒电脑 (Wake-on-LAN)")
                                        .font(.system(size: 15, weight: .medium))
                                        .foregroundColor(device.isOffline ? CRTheme.relayBlue : CRTheme.inkPrimary)
                                    Spacer()
                                    if device.isOnline {
                                        Text("已在线")
                                            .font(.system(size: 12))
                                            .foregroundColor(CRTheme.inkSecondary)
                                    }
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 14)
                            }
                            .buttonStyle(.plain)
                        }
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(CRTheme.surfaceSecondary))
                    }

                    // Destructive Remove
                    Button {
                        showRemoveConfirm = true
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "trash")
                                .font(.system(size: 15, weight: .semibold))
                            Text("移除设备")
                                .font(.system(size: 15, weight: .semibold))
                            Spacer()
                        }
                        .foregroundColor(CRTheme.dangerRed)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(CRTheme.dangerTint))
                    }
                    .buttonStyle(.plain)
                }
                .padding(20)
            }
            .background(CRTheme.cardSurface.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .confirmationDialog("移除「\(device.displayName)」？", isPresented: $showRemoveConfirm, titleVisibility: .visible) {
                Button("移除设备", role: .destructive, action: onRemove)
                Button("保留设备", role: .cancel) {}
            } message: {
                Text("移除后，这台电脑将不再显示在「我的设备」中，需要时可重新添加并配对。")
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func actionTile(title: String, icon: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 9) {
                Image(systemName: icon)
                    .font(.system(size: 21, weight: .semibold))
                    .foregroundColor(CRTheme.relayBlue)
                Text(title)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundColor(CRTheme.inkPrimary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
            .background(RoundedRectangle(cornerRadius: 15, style: .continuous).fill(CRTheme.surfaceSecondary))
            .opacity(enabled ? 1.0 : 0.42)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }

    private func detailRow(label: String, value: String, monospaced: Bool) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 14))
                .foregroundColor(CRTheme.inkSecondary)
            Spacer()
            Text(value)
                .font(monospaced ? .system(size: 13, design: .monospaced) : .system(size: 14, weight: .medium))
                .foregroundColor(CRTheme.inkPrimary)
                .textSelection(.enabled)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 13)
    }
}

// MARK: - App List Sheet

struct CRAppListSheet: View {
    @ObservedObject var store: CRStore
    let host: CRDevice
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if store.loadingApps {
                    VStack(spacing: 12) {
                        ProgressView()
                        Text("正在获取 \(host.displayName) 的可用桌面与应用…")
                            .font(.system(size: 14))
                            .foregroundColor(CRTheme.inkSecondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let error = store.appListError {
                    VStack(spacing: 14) {
                        Image(systemName: "wifi.exclamationmark")
                            .font(.system(size: 32))
                            .foregroundColor(CRTheme.dangerRed)
                        Text(error)
                            .font(.system(size: 14))
                            .foregroundColor(CRTheme.inkSecondary)
                            .multilineTextAlignment(.center)
                        Button("重试") {
                            store.openAppList(for: host)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(CRTheme.relayBlue)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        VStack(spacing: 10) {
                            ForEach(store.loadedApps) { app in
                                HStack(spacing: 12) {
                                    ZStack {
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .fill(app.isRunning ? CRTheme.signalTint : CRTheme.relayTint)
                                            .frame(width: 44, height: 44)
                                        Image(systemName: app.symbolName)
                                            .font(.system(size: 19, weight: .semibold))
                                            .foregroundColor(app.isRunning ? CRTheme.signalGreen : CRTheme.relayBlue)
                                    }

                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(app.name)
                                            .font(.system(size: 15.5, weight: .semibold))
                                            .foregroundColor(CRTheme.inkPrimary)
                                        HStack(spacing: 6) {
                                            if app.isRunning {
                                                Text("正在运行")
                                                    .font(.system(size: 12, weight: .semibold))
                                                    .foregroundColor(CRTheme.signalGreen)
                                            }
                                            if app.hdrSupported {
                                                Text("HDR")
                                                    .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                                                    .foregroundColor(CRTheme.relayBlue)
                                                    .padding(.horizontal, 6)
                                                    .padding(.vertical, 2)
                                                    .background(Capsule().fill(CRTheme.relayTint))
                                            }
                                        }
                                    }

                                    Spacer()

                                    if app.isRunning {
                                        Button("结束") {
                                            store.quitRunningApp(on: host)
                                        }
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundColor(CRTheme.dangerRed)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 7)
                                        .background(Capsule().fill(CRTheme.dangerTint))
                                        .buttonStyle(.plain)
                                    }

                                    Button(app.isRunning ? "继续" : "启动") {
                                        store.launchApp(app, on: host)
                                    }
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundColor(CRTheme.onRelayBlue)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(Capsule().fill(CRTheme.relayBlue))
                                    .buttonStyle(.plain)
                                }
                                .crCard(radius: 16, padding: 14)
                            }
                        }
                        .padding(18)
                    }
                }
            }
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationTitle("\(host.displayName) · 应用")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
