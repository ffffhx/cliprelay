// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

enum CRTheme {
    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(
                red: CGFloat((hex >> 16) & 0xFF) / 255.0,
                green: CGFloat((hex >> 8) & 0xFF) / 255.0,
                blue: CGFloat(hex & 0xFF) / 255.0,
                alpha: 1.0
            )
        })
    }

    // Core brand & semantic palette aligned with ClipRelay Android Theme.kt
    static let relayBlue = dynamic(light: 0x3F5ED7, dark: 0x7AB7FF)
    static let onRelayBlue = dynamic(light: 0xFFFFFF, dark: 0x002D52)
    static let relayTint = dynamic(light: 0xE8EEFF, dark: 0x243B5E)
    static let signalGreen = dynamic(light: 0x338267, dark: 0x88C8AD)
    static let signalTint = dynamic(light: 0xE6F4EE, dark: 0x1D3930)
    static let warningAmber = dynamic(light: 0xC27803, dark: 0xFBBF24)
    static let warningTint = dynamic(light: 0xFEF3C7, dark: 0x3D2E14)
    static let dangerRed = dynamic(light: 0xB42318, dark: 0xFFB4AB)
    static let dangerTint = dynamic(light: 0xFEECEB, dark: 0x422123)

    static let deepRelay = Color(red: 11 / 255, green: 31 / 255, blue: 51 / 255)
    static let canvasBackground = dynamic(light: 0xF7F8FA, dark: 0x181C24)
    static let cardSurface = dynamic(light: 0xFFFFFF, dark: 0x20252F)
    static let surfaceSecondary = dynamic(light: 0xF1F3F7, dark: 0x2A303C)
    static let inkPrimary = dynamic(light: 0x202633, dark: 0xE8F1FA)
    static let inkSecondary = dynamic(light: 0x737C8B, dark: 0xB8C8D8)
    static let hairline = dynamic(light: 0xDDE2EA, dark: 0x394555)
}

struct CRPreviewPalette {
    let dark: Bool
    var background: Color { dark ? Color(red: 16/255, green: 18/255, blue: 20/255) : .white }
    var text: Color { dark ? Color(red: 242/255, green: 247/255, blue: 252/255) : Color(red: 23/255, green: 25/255, blue: 28/255) }
    var secondary: Color { dark ? Color(red: 175/255, green: 197/255, blue: 215/255) : Color(red: 83/255, green: 97/255, blue: 112/255) }
    var surface: Color { dark ? Color(red: 32/255, green: 48/255, blue: 61/255) : Color(red: 234/255, green: 240/255, blue: 245/255) }
    var codeBg: Color { dark ? Color(red: 25/255, green: 36/255, blue: 46/255) : Color(red: 240/255, green: 243/255, blue: 246/255) }
    var accent: Color { dark ? Color(red: 165/255, green: 138/255, blue: 255/255) : Color(red: 63/255, green: 94/255, blue: 215/255) }
    var link: Color { dark ? Color(red: 110/255, green: 219/255, blue: 235/255) : Color(red: 0/255, green: 107/255, blue: 122/255) }
    var divider: Color { dark ? Color(red: 69/255, green: 96/255, blue: 115/255) : Color(red: 181/255, green: 194/255, blue: 206/255) }
}

struct CRCardModifier: ViewModifier {
    var radius: CGFloat = 18
    var padding: CGFloat = 16
    var fill: Color = CRTheme.cardSurface

    func body(content: Content) -> some View {
        content
            .padding(padding)
            .background(
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .fill(fill)
            )
            .overlay(
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .strokeBorder(CRTheme.hairline.opacity(0.65), lineWidth: 0.75)
            )
    }
}

extension View {
    func crCard(radius: CGFloat = 18, padding: CGFloat = 16, fill: Color = CRTheme.cardSurface) -> some View {
        modifier(CRCardModifier(radius: radius, padding: padding, fill: fill))
    }
}

struct CRStatusBadge: View {
    let text: String
    let tint: Color
    let background: Color
    var icon: String? = nil

    var body: some View {
        HStack(spacing: 4) {
            if let icon {
                Image(systemName: icon)
                    .font(.system(size: 10, weight: .semibold))
            }
            Text(text)
                .font(.system(size: 11, weight: .semibold))
        }
        .foregroundColor(tint)
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(Capsule().fill(background))
    }
}
