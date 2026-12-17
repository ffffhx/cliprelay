// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

@objc(CRAppRootFactory)
public final class CRAppRootFactory: NSObject {
    @MainActor
    @objc(makeRootViewControllerWithNavigationController:)
    public static func makeRootViewController(navigationController: UINavigationController) -> UIViewController {
        CRMoonlightBridge.shared().navigationController = navigationController
        let store = CRStore()
        let rootView = CRRootView(store: store)
        let host = UIHostingController(rootView: rootView)
        host.view.backgroundColor = .clear
        return host
    }
}

struct CRRootView: View {
    @ObservedObject var store: CRStore

    var body: some View {
        ZStack(alignment: .top) {
            TabView(selection: $store.selectedTab) {
                CRDevicesView(store: store)
                    .tabItem {
                        Label("远程设备", systemImage: "desktopcomputer")
                    }
                    .tag(CRTab.devices)

                CRClipboardView(store: store)
                    .tabItem {
                        Label("剪贴板", systemImage: "doc.on.clipboard")
                    }
                    .tag(CRTab.clipboard)

                CRSettingsView(store: store)
                    .tabItem {
                        Label("设置", systemImage: "gearshape")
                    }
                    .tag(CRTab.settings)
            }
            .tint(CRTheme.relayBlue)

            if let toast = store.toast {
                CRToastBanner(toast: toast)
                    .padding(.horizontal, 20)
                    .padding(.top, 10)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .zIndex(10)
            }
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.86), value: store.toast)
        .preferredColorScheme(store.appearanceMode.colorScheme)
        .sheet(item: $store.pairingSession) { session in
            CRPairingSheet(
                session: session,
                onCancel: { store.cancelPairing() },
                onRetry: {
                    if let device = store.hosts.first(where: { $0.id == session.id }) {
                        store.startPairing(device)
                    } else {
                        store.cancelPairing()
                    }
                }
            )
            .preferredColorScheme(store.appearanceMode.colorScheme)
        }
        .sheet(item: $store.appListHost) { host in
            CRAppListSheet(store: store, host: host)
                .preferredColorScheme(store.appearanceMode.colorScheme)
        }
    }
}

private struct CRToastBanner: View {
    let toast: CRToastMessage

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: toast.isError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(toast.isError ? CRTheme.dangerRed : CRTheme.signalGreen)
            Text(toast.text)
                .font(.system(size: 13.5, weight: .medium))
                .foregroundColor(CRTheme.inkPrimary)
                .multilineTextAlignment(.leading)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(
            Capsule(style: .continuous)
                .fill(CRTheme.cardSurface)
                .shadow(color: Color.black.opacity(0.14), radius: 12, x: 0, y: 4)
        )
        .overlay(
            Capsule(style: .continuous)
                .strokeBorder(
                    (toast.isError ? CRTheme.dangerRed : CRTheme.hairline).opacity(0.55),
                    lineWidth: 0.8
                )
        )
    }
}
