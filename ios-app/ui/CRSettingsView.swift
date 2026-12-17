// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI

struct CRSettingsView: View {
    @ObservedObject var store: CRStore
    @State private var showLicenses = false

    private var bitrateIndexBinding: Binding<Double> {
        Binding<Double>(
            get: {
                let stops = CRStreamSettings.bitrateStops
                let current = store.streamSettings.bitrate
                if let idx = stops.firstIndex(where: { current <= $0 }) {
                    return Double(idx)
                }
                return Double(stops.count - 1)
            },
            set: { newValue in
                let stops = CRStreamSettings.bitrateStops
                let idx = min(max(Int(newValue.rounded()), 0), stops.count - 1)
                store.updateStreamSettings { $0.bitrate = stops[idx] }
            }
        )
    }

    private var selectedResolutionId: String {
        if let match = CRResolutionPreset.presets.first(where: {
            $0.width == store.streamSettings.width && $0.height == store.streamSettings.height
        }) {
            return match.id
        }
        return "custom"
    }

    var body: some View {
        NavigationStack {
            Form {
                streamingVideoSection
                inputAndAudioSection
                appearanceSection
                securityAndAboutSection
            }
            .scrollContentBackground(.hidden)
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationTitle("设置")
            .navigationBarTitleDisplayMode(.large)
            .sheet(isPresented: $showLicenses) {
                CROpenSourceNoticesSheet()
                    .preferredColorScheme(store.appearanceMode.colorScheme)
            }
        }
    }

    // MARK: - Streaming Video

    private var streamingVideoSection: some View {
        Section {
            Picker("串流分辨率", selection: Binding(
                get: { selectedResolutionId },
                set: { newId in
                    if let preset = CRResolutionPreset.presets.first(where: { $0.id == newId }) {
                        store.updateStreamSettings {
                            $0.width = preset.width
                            $0.height = preset.height
                        }
                    }
                }
            )) {
                ForEach(CRResolutionPreset.presets) { preset in
                    Text("\(preset.label) (\(String(preset.width))×\(String(preset.height)))").tag(preset.id)
                }
                if selectedResolutionId == "custom" {
                    Text("自定义 (\(String(store.streamSettings.width))×\(String(store.streamSettings.height)))").tag("custom")
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("帧率")
                    Spacer()
                    Text("\(store.streamSettings.framerate) FPS")
                        .font(.system(size: 13.5, weight: .semibold, design: .monospaced))
                        .foregroundColor(CRTheme.relayBlue)
                }
                Picker("帧率", selection: Binding(
                    get: { store.streamSettings.framerate },
                    set: { fps in store.updateStreamSettings { $0.framerate = fps } }
                )) {
                    Text("30 FPS").tag(30)
                    Text("60 FPS").tag(60)
                    Text("120 FPS").tag(120)
                }
                .pickerStyle(.segmented)
            }
            .padding(.vertical, 2)

            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("视频码率")
                    Spacer()
                    Text(store.streamSettings.bitrateLabel)
                        .font(.system(size: 13.5, weight: .semibold, design: .monospaced))
                        .foregroundColor(CRTheme.relayBlue)
                }
                Slider(
                    value: bitrateIndexBinding,
                    in: 0...Double(CRStreamSettings.bitrateStops.count - 1),
                    step: 1
                )
                .tint(CRTheme.relayBlue)
            }
            .padding(.vertical, 2)

            Picker("视频编码", selection: Binding(
                get: { store.streamSettings.preferredCodec },
                set: { codec in store.updateStreamSettings { $0.preferredCodec = codec } }
            )) {
                Text("自动选择").tag(CRCodecPreference.auto)
                Text("H.264").tag(CRCodecPreference.H264)
                Text("HEVC (H.265)").tag(CRCodecPreference.HEVC)
                Text("AV1").tag(CRCodecPreference.AV1)
            }

            Toggle("帧节奏优化 (Frame Pacing)", isOn: Binding(
                get: { store.streamSettings.useFramePacing },
                set: { val in store.updateStreamSettings { $0.useFramePacing = val } }
            ))
            .tint(CRTheme.relayBlue)

            Toggle("启用 HDR 画面", isOn: Binding(
                get: { store.streamSettings.enableHdr },
                set: { val in store.updateStreamSettings { $0.enableHdr = val } }
            ))
            .tint(CRTheme.relayBlue)
        } header: {
            Text("远程桌面画面")
        }
    }

    // MARK: - Input & Audio

    private var inputAndAudioSection: some View {
        Section {
            Picker("触控模式", selection: Binding(
                get: { store.streamSettings.absoluteTouchMode },
                set: { val in store.updateStreamSettings { $0.absoluteTouchMode = val } }
            )) {
                Text("直接触控（点哪按哪）").tag(true)
                Text("触控板模式（相对移动）").tag(false)
            }

            Picker("音频声道", selection: Binding(
                get: { store.streamSettings.audioConfig },
                set: { val in store.updateStreamSettings { $0.audioConfig = val } }
            )) {
                Text("立体声 (2.0)").tag(2)
                Text("5.1 环绕声").tag(6)
                Text("7.1 环绕声").tag(8)
            }

            Toggle("电脑端同时播放声音", isOn: Binding(
                get: { store.streamSettings.playAudioOnPC },
                set: { val in store.updateStreamSettings { $0.playAudioOnPC = val } }
            ))
            .tint(CRTheme.relayBlue)

            Toggle("蓝牙鼠标支持", isOn: Binding(
                get: { store.streamSettings.btMouseSupport },
                set: { val in store.updateStreamSettings { $0.btMouseSupport = val } }
            ))
            .tint(CRTheme.relayBlue)

            Toggle("串流性能浮窗", isOn: Binding(
                get: { store.streamSettings.statsOverlay },
                set: { val in store.updateStreamSettings { $0.statsOverlay = val } }
            ))
            .tint(CRTheme.relayBlue)
        } header: {
            Text("操控与声音")
        } footer: {
            Text("串流中可从屏幕左边缘向右滑动退出，三指轻点呼出系统软键盘。")
        }
    }

    // MARK: - Appearance & Reader

    private var appearanceSection: some View {
        Section {
            Picker("外观主题", selection: $store.appearanceMode) {
                ForEach(CRAppearanceMode.allCases) { mode in
                    Text(mode.label).tag(mode)
                }
            }

            Toggle("剪贴板默认 Markdown 预览", isOn: $store.defaultMarkdownPreview)
                .tint(CRTheme.relayBlue)

            Stepper(value: $store.readerFontSize, in: 12...28, step: 2) {
                HStack {
                    Text("阅读默认字号")
                    Spacer()
                    Text("\(store.readerFontSize) pt")
                        .font(.system(size: 13.5, weight: .semibold, design: .monospaced))
                        .foregroundColor(CRTheme.inkSecondary)
                }
            }
        } header: {
            Text("外观与阅读")
        }
    }

    // MARK: - Security & About

    private var securityAndAboutSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Label("本机密钥链身份", systemImage: "key.fill")
                        .font(.system(size: 14.5, weight: .medium))
                        .foregroundColor(CRTheme.inkPrimary)
                    Spacer()
                    CRStatusBadge(
                        text: store.identityFingerprint != nil ? "已保护" : "未就绪",
                        tint: store.identityFingerprint != nil ? CRTheme.signalGreen : CRTheme.dangerRed,
                        background: store.identityFingerprint != nil ? CRTheme.signalTint : CRTheme.dangerTint
                    )
                }
                if let fp = store.identityFingerprint {
                    Text(fp)
                        .font(.system(size: 12.5, weight: .medium, design: .monospaced))
                        .foregroundColor(CRTheme.inkSecondary)
                        .textSelection(.enabled)
                } else if let err = store.identityError {
                    Text(err)
                        .font(.system(size: 12.5))
                        .foregroundColor(CRTheme.dangerRed)
                }
            }
            .padding(.vertical, 2)

            HStack {
                Label("传输加密策略", systemImage: "lock.shield")
                    .foregroundColor(CRTheme.inkPrimary)
                Spacer()
                Text("RTSP + 音视频/控制全加密")
                    .font(.system(size: 12.5))
                    .foregroundColor(CRTheme.inkSecondary)
            }

            Button {
                showLicenses = true
            } label: {
                HStack {
                    Label("开源许可与说明", systemImage: "doc.text")
                        .foregroundColor(CRTheme.inkPrimary)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(CRTheme.inkSecondary)
                }
            }
        } header: {
            Text("安全与关于")
        } footer: {
            let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
            let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
            Text("ClipRelay iOS · 版本 \(version) (\(build)) · 局域网加密远控与剪贴板")
        }
    }
}

private struct CROpenSourceNoticesSheet: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("ClipRelay iOS 控制端")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(CRTheme.inkPrimary)

                    Text("本应用集成 Moonlight iOS 原生串流核心与 ClipRelay 双向证书固定配对、加密剪贴板模块，遵循 GPL-3.0-or-later 开源许可发布。")
                        .font(.system(size: 14))
                        .foregroundColor(CRTheme.inkSecondary)
                        .lineSpacing(4)

                    VStack(alignment: .leading, spacing: 8) {
                        Text("核心组件")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(CRTheme.inkPrimary)
                        Text("• Moonlight iOS / moonlight-common-c (GPL-3.0-or-later)")
                        Text("• OpenSSL (Apache-2.0)")
                        Text("• Opus / ENet / NanoRS (BSD / MIT)")
                    }
                    .font(.system(size: 13.5))
                    .foregroundColor(CRTheme.inkSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .crCard(radius: 16, padding: 16)
                }
                .padding(20)
            }
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationTitle("开源许可")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
