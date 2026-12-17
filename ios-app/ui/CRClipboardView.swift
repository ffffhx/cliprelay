// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

struct CRClipboardView: View {
    @ObservedObject var store: CRStore
    @State private var readerEntry: CRClipEntry?
    @State private var showClearConfirm = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    hostSelectorSection
                    composerCard
                    historySection
                }
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, 28)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(CRTheme.canvasBackground.ignoresSafeArea())
            .navigationTitle("剪贴板")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    if !store.clipboardHistory.isEmpty {
                        Button("清空历史") {
                            showClearConfirm = true
                        }
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(CRTheme.dangerRed)
                    }
                }
            }
            .confirmationDialog("清空剪贴板历史？", isPresented: $showClearConfirm, titleVisibility: .visible) {
                Button("全部清空", role: .destructive) { store.clearHistory() }
                Button("取消", role: .cancel) {}
            } message: {
                Text("仅删除保存在本机的最近 30 条记录，不会影响电脑端内容。")
            }
            .sheet(item: $readerEntry) { entry in
                CRClipboardReaderSheet(store: store, entry: entry)
                    .preferredColorScheme(store.appearanceMode.colorScheme)
            }
            .onAppear {
                if ProcessInfo.processInfo.arguments.contains("--cr-demo-sheet=reader"),
                   readerEntry == nil,
                   let first = store.clipboardHistory.first {
                    readerEntry = first
                }
            }
        }
    }

    // MARK: - Target Computer Selector

    @ViewBuilder
    private var hostSelectorSection: some View {
        let candidates = store.pairedOnlineHosts
        if candidates.isEmpty {
            HStack(spacing: 12) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(CRTheme.warningTint)
                        .frame(width: 40, height: 40)
                    Image(systemName: "wifi.exclamationmark")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundColor(CRTheme.warningAmber)
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text("暂无在线的已配对电脑")
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundColor(CRTheme.inkPrimary)
                    Text("请先在「远程设备」中添加并配对局域网电脑。")
                        .font(.system(size: 12.5))
                        .foregroundColor(CRTheme.inkSecondary)
                }
                Spacer()
                Button("去配对") {
                    store.selectedTab = .devices
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(CRTheme.relayBlue)
                .buttonStyle(.plain)
            }
            .crCard(radius: 16, padding: 14)
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(candidates) { host in
                        let selected = store.activeClipboardHost?.id == host.id
                        Button {
                            store.selectedClipboardHostId = host.id
                        } label: {
                            HStack(spacing: 7) {
                                Circle()
                                    .fill(selected ? CRTheme.onRelayBlue : CRTheme.signalGreen)
                                    .frame(width: 7, height: 7)
                                Image(systemName: host.symbolName)
                                    .font(.system(size: 12.5, weight: .semibold))
                                Text(host.displayName)
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .lineLimit(1)
                            }
                            .foregroundColor(selected ? CRTheme.onRelayBlue : CRTheme.inkPrimary)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 9)
                            .background(
                                Capsule(style: .continuous)
                                    .fill(selected ? CRTheme.relayBlue : CRTheme.cardSurface)
                            )
                            .overlay(
                                Capsule(style: .continuous)
                                    .strokeBorder(selected ? Color.clear : CRTheme.hairline.opacity(0.8), lineWidth: 0.75)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - Composer Card

    private var composerCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("双向收发")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(CRTheme.inkPrimary)
                    if let target = store.activeClipboardHost {
                        Text("目标：\(target.displayName) · \(target.preferredAddress)")
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(CRTheme.inkSecondary)
                            .lineLimit(1)
                    }
                }
                Spacer()
                if store.clipboardBusy {
                    ProgressView()
                        .scaleEffect(0.85)
                }
            }

            if let imageData = store.composerImageData, let image = UIImage(data: imageData) {
                VStack(spacing: 10) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .frame(maxHeight: 170)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    HStack {
                        Label("已就绪 PNG 图片 (\(ByteCountFormatter.string(fromByteCount: Int64(imageData.count), countStyle: .file)))", systemImage: "photo.fill")
                            .font(.system(size: 12.5, weight: .medium))
                            .foregroundColor(CRTheme.signalGreen)
                        Spacer()
                        Button("清除") {
                            store.clearComposer()
                        }
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(CRTheme.dangerRed)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(CRTheme.surfaceSecondary)
                )
            } else {
                ZStack(alignment: .topLeading) {
                    if store.composerText.isEmpty {
                        Text("输入要推送到电脑的文字，或点下方「粘贴本机」读取系统剪贴板…")
                            .font(.system(size: 14.5))
                            .foregroundColor(CRTheme.inkSecondary.opacity(0.8))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 12)
                            .allowsHitTesting(false)
                    }
                    TextEditor(text: $store.composerText)
                        .font(.system(size: 14.5))
                        .foregroundColor(CRTheme.inkPrimary)
                        .scrollContentBackground(.hidden)
                        .frame(minHeight: 96, maxHeight: 160)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 6)
                }
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(CRTheme.surfaceSecondary)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(CRTheme.hairline.opacity(0.65), lineWidth: 0.75)
                )
            }

            // Primary Send / Read Row
            HStack(spacing: 10) {
                Button {
                    store.sendComposerToActiveHost()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "paperplane.fill")
                            .font(.system(size: 13.5, weight: .semibold))
                        Text("发送到电脑")
                            .font(.system(size: 14.5, weight: .semibold))
                    }
                    .foregroundColor(CRTheme.onRelayBlue)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(store.activeClipboardHost == nil || store.clipboardBusy
                                  ? CRTheme.relayBlue.opacity(0.45)
                                  : CRTheme.relayBlue)
                    )
                }
                .buttonStyle(.plain)
                .disabled(store.activeClipboardHost == nil || store.clipboardBusy)

                Button {
                    store.readClipboardFromActiveHost()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.down.doc.fill")
                            .font(.system(size: 13.5, weight: .semibold))
                        Text("读取电脑")
                            .font(.system(size: 14.5, weight: .semibold))
                    }
                    .foregroundColor(CRTheme.relayBlue)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(CRTheme.relayTint)
                    )
                }
                .buttonStyle(.plain)
                .disabled(store.activeClipboardHost == nil || store.clipboardBusy)
            }

            // Secondary Pasteboard Helpers
            HStack(spacing: 8) {
                Button {
                    store.pasteFromSystemPasteboard()
                } label: {
                    Label("粘贴本机", systemImage: "doc.on.clipboard")
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundColor(CRTheme.inkPrimary)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 7)
                        .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(CRTheme.surfaceSecondary))
                }
                .buttonStyle(.plain)

                Button {
                    store.copyComposerToSystemPasteboard()
                } label: {
                    Label("复制到本机", systemImage: "doc.on.doc")
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundColor(CRTheme.inkPrimary)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 7)
                        .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(CRTheme.surfaceSecondary))
                }
                .buttonStyle(.plain)

                Spacer()

                if !store.composerText.isEmpty || store.composerImageData != nil {
                    Button("清空") {
                        store.clearComposer()
                    }
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundColor(CRTheme.inkSecondary)
                    .buttonStyle(.plain)
                }
            }

            HStack(spacing: 6) {
                Image(systemName: "hand.raised.fill")
                    .font(.system(size: 11))
                Text("隐私保护：仅在主动点击按钮时读写系统剪贴板，后台不监听。")
                    .font(.system(size: 11.5))
            }
            .foregroundColor(CRTheme.inkSecondary)
        }
        .crCard(radius: 20, padding: 16)
    }

    // MARK: - History Section

    private var historySection: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text("历史记录")
                    .font(.system(size: 17, weight: .bold))
                    .foregroundColor(CRTheme.inkPrimary)
                Spacer()
                Text("仅存本机 · 最多 30 条")
                    .font(.system(size: 12))
                    .foregroundColor(CRTheme.inkSecondary)
            }

            if store.clipboardHistory.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "tray")
                        .font(.system(size: 28))
                        .foregroundColor(CRTheme.inkSecondary.opacity(0.7))
                    Text("第一段收发的文本或截图会出现在这里。")
                        .font(.system(size: 14))
                        .foregroundColor(CRTheme.inkSecondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 32)
                .crCard(radius: 18, padding: 16)
            } else {
                VStack(spacing: 12) {
                    ForEach(store.clipboardHistory) { entry in
                        CRClipHistoryCard(
                            entry: entry,
                            imageData: store.imageData(for: entry),
                            isCopied: store.copiedEntryIds.contains(entry.id),
                            onOpen: { readerEntry = entry },
                            onCopy: { store.copyHistoryEntry(entry) },
                            onResend: store.activeClipboardHost != nil ? { store.sendHistoryEntry(entry) } : nil
                        )
                    }
                }
            }
        }
    }
}

// MARK: - Reusable History Item Card (Aligned with Android HistoryItem)

struct CRClipHistoryCard: View {
    let entry: CRClipEntry
    let imageData: Data?
    let isCopied: Bool
    let onOpen: () -> Void
    let onCopy: () -> Void
    var onResend: (() -> Void)? = nil

    private var accentColor: Color {
        entry.isImage ? CRTheme.signalGreen : CRTheme.relayBlue
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Capsule()
                    .fill(accentColor)
                    .frame(width: 22, height: 4)

                Text(entry.formattedTime)
                    .font(.system(size: 12, weight: .medium, design: .monospaced))
                    .foregroundColor(CRTheme.inkSecondary)

                Text("·")
                    .foregroundColor(CRTheme.inkSecondary)

                Text(entry.deviceName)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(CRTheme.inkSecondary)
                    .lineLimit(1)

                Spacer()

                Text(entry.isImage ? "IMAGE" : "TEXT")
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .tracking(0.8)
                    .foregroundColor(accentColor)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(entry.isImage ? CRTheme.signalTint : CRTheme.relayTint))
            }

            if entry.isImage, let imageData, let uiImage = UIImage(data: imageData) {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: .infinity, maxHeight: 180)
                    .background(CRTheme.deepRelay)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            } else {
                Text(entry.previewText)
                    .font(.system(size: 14.5))
                    .foregroundColor(CRTheme.inkPrimary)
                    .lineSpacing(4)
                    .lineLimit(4)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            HStack(spacing: 10) {
                HStack(spacing: 4) {
                    Image(systemName: entry.direction == .received ? "arrow.down.left" : "arrow.up.right")
                        .font(.system(size: 10, weight: .bold))
                    Text(entry.direction.label)
                        .font(.system(size: 11.5, weight: .medium))
                }
                .foregroundColor(CRTheme.inkSecondary)

                Spacer()

                if !entry.isImage {
                    Button(action: onOpen) {
                        HStack(spacing: 4) {
                            Image(systemName: "doc.richtext")
                                .font(.system(size: 11.5))
                            Text("预览")
                                .font(.system(size: 12.5, weight: .semibold))
                        }
                        .foregroundColor(CRTheme.inkSecondary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(CRTheme.surfaceSecondary))
                    }
                    .buttonStyle(.plain)
                }

                if let onResend {
                    Button(action: onResend) {
                        HStack(spacing: 4) {
                            Image(systemName: "paperplane")
                                .font(.system(size: 11))
                            Text("推送")
                                .font(.system(size: 12.5, weight: .semibold))
                        }
                        .foregroundColor(CRTheme.relayBlue)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(CRTheme.relayTint))
                    }
                    .buttonStyle(.plain)
                }

                Button(action: onCopy) {
                    HStack(spacing: 4) {
                        Image(systemName: isCopied ? "checkmark" : "doc.on.doc")
                            .font(.system(size: 11, weight: .semibold))
                        Text(isCopied ? "已复制" : "复制")
                            .font(.system(size: 12.5, weight: .semibold))
                    }
                    .foregroundColor(isCopied ? CRTheme.signalGreen : CRTheme.relayBlue)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Capsule().fill(isCopied ? CRTheme.signalTint : CRTheme.relayTint))
                }
                .buttonStyle(.plain)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpen)
        .crCard(radius: 18, padding: 15)
    }
}

// MARK: - Fullscreen Markdown & Image Reader Sheet

struct CRClipboardReaderSheet: View {
    @ObservedObject var store: CRStore
    let entry: CRClipEntry
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var systemScheme

    @State private var markdownMode: Bool = true
    @State private var readerDarkOverride: Bool? = nil

    private var effectiveDark: Bool {
        readerDarkOverride ?? (systemScheme == .dark)
    }

    private var palette: CRPreviewPalette {
        CRPreviewPalette(dark: effectiveDark)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                palette.background.ignoresSafeArea()

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        HStack(spacing: 8) {
                            Text(entry.deviceName)
                                .font(.system(size: 12.5, weight: .semibold))
                                .foregroundColor(palette.secondary)
                            Text("·")
                                .foregroundColor(palette.secondary)
                            Text(entry.formattedDateTime)
                                .font(.system(size: 12, design: .monospaced))
                                .foregroundColor(palette.secondary)
                            Spacer()
                            Text(entry.direction.label)
                                .font(.system(size: 11.5, weight: .medium))
                                .foregroundColor(palette.accent)
                        }

                        if entry.isImage, let data = store.imageData(for: entry), let image = UIImage(data: data) {
                            Image(uiImage: image)
                                .resizable()
                                .scaledToFit()
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                                .frame(maxWidth: .infinity)
                        } else if let text = entry.text {
                            if markdownMode {
                                CRMarkdownPreview(text: text, fontSize: CGFloat(store.readerFontSize), palette: palette)
                            } else {
                                Text(text)
                                    .font(.system(size: CGFloat(store.readerFontSize)))
                                    .foregroundColor(palette.text)
                                    .lineSpacing(6)
                                    .textSelection(.enabled)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    }
                    .padding(20)
                }
            }
            .navigationTitle(entry.isImage ? "截图预览" : (markdownMode ? "Markdown 预览" : "纯文本"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        store.copyHistoryEntry(entry)
                    } label: {
                        Text(store.copiedEntryIds.contains(entry.id) ? "已复制" : "复制")
                            .fontWeight(.semibold)
                    }
                }
                ToolbarItemGroup(placement: .bottomBar) {
                    if !entry.isImage {
                        Button {
                            markdownMode.toggle()
                        } label: {
                            Label(markdownMode ? "原文" : "Markdown", systemImage: markdownMode ? "doc.plaintext" : "doc.richtext")
                        }
                        Spacer()
                        HStack(spacing: 12) {
                            Button {
                                store.readerFontSize = max(12, store.readerFontSize - 2)
                            } label: {
                                Text("A−").fontWeight(.bold)
                            }
                            .disabled(store.readerFontSize <= 12)

                            Text("\(store.readerFontSize)pt")
                                .font(.system(size: 12, weight: .semibold, design: .monospaced))
                                .foregroundColor(CRTheme.inkSecondary)

                            Button {
                                store.readerFontSize = min(28, store.readerFontSize + 2)
                            } label: {
                                Text("A+").fontWeight(.bold)
                            }
                            .disabled(store.readerFontSize >= 28)
                        }
                        Spacer()
                        Button {
                            readerDarkOverride = !effectiveDark
                        } label: {
                            Image(systemName: effectiveDark ? "sun.max.fill" : "moon.fill")
                        }
                    } else if store.activeClipboardHost != nil {
                        Spacer()
                        Button {
                            store.sendHistoryEntry(entry)
                        } label: {
                            Label("推送到电脑", systemImage: "paperplane.fill")
                        }
                        Spacer()
                    }
                }
            }
            .onAppear {
                markdownMode = store.defaultMarkdownPreview
            }
        }
    }
}
