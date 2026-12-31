import SwiftUI
import UIKit
import OpenMailKern

/// Farben wie in der Android- und Desktop-App: Material 3, Standard-Schema (hell und dunkel nach System).
enum Theme {
    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(UIColor { traits in UIColor(rgb: traits.userInterfaceStyle == .dark ? dark : light) })
    }

    static let primary = dynamic(0x6750A4, 0xD0BCFF)
    static let onPrimary = dynamic(0xFFFFFF, 0x381E72)
    static let primaryContainer = dynamic(0xEADDFF, 0x4F378B)
    static let onPrimaryContainer = dynamic(0x21005D, 0xEADDFF)
    static let secondaryContainer = dynamic(0xE8DEF8, 0x4A4458)
    static let onSecondaryContainer = dynamic(0x1D192B, 0xE8DEF8)
    static let surface = dynamic(0xFEF7FF, 0x141218)
    static let onSurface = dynamic(0x1D1B20, 0xE6E0E9)
    static let surfaceVariant = dynamic(0xE7E0EC, 0x49454F)
    static let onSurfaceVariant = dynamic(0x49454F, 0xCAC4D0)
    static let surfaceContainer = dynamic(0xF3EDF7, 0x211F26)
    static let surfaceContainerHigh = dynamic(0xECE6F0, 0x2B2930)
    static let outline = dynamic(0x79747E, 0x938F99)
    static let outlineVariant = dynamic(0xCAC4D0, 0x49454F)
    static let error = dynamic(0xB3261E, 0xF2B8B5)
    static let onError = dynamic(0xFFFFFF, 0x601410)
    static let inverseSurface = dynamic(0x322F35, 0xE6E0E9)
    static let inverseOnSurface = dynamic(0xF5EFF7, 0x322F35)
    static let inversePrimary = dynamic(0xD0BCFF, 0x6750A4)

    /// Kreisfarben der Absender, gleiche Palette und gleiche Reihenfolge wie in der Android-App.
    static let avatar: [Color] = [0x5C6BC0, 0x26A69A, 0xEF6C00, 0x8E24AA, 0x3949AB, 0x00897B, 0xC2185B, 0x6D4C41].map { Color(UIColor(rgb: $0)) }
}

extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(red: CGFloat((rgb >> 16) & 0xFF) / 255, green: CGFloat((rgb >> 8) & 0xFF) / 255, blue: CGFloat(rgb & 0xFF) / 255, alpha: 1)
    }
}

/// Kreis mit dem Anfangsbuchstaben des Absenders. In der Auswahl ein Haken.
struct SenderAvatar: View {
    let name: String
    var selected = false
    var size: CGFloat = 40

    var body: some View {
        ZStack {
            Circle().fill(selected ? Theme.primary : Theme.avatar[avatarColorIndex(name)])
            if selected {
                Image(systemName: "checkmark").font(.system(size: size * 0.42, weight: .bold)).foregroundStyle(Theme.onPrimary)
            } else {
                Text(initialOf(name)).font(.system(size: size * 0.45, weight: .medium)).foregroundStyle(.white)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// Hinweis für leere Listen: mittig, gedämpft.
struct EmptyHint: View {
    let text: String

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: "envelope").font(.system(size: 44)).foregroundStyle(Theme.outline)
            Text(text).foregroundStyle(Theme.onSurfaceVariant)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 64)
    }
}

/// Gefüllter Knopf wie `Button` in Material 3.
struct FilledButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.medium))
            .frame(maxWidth: .infinity, minHeight: 52)
            .foregroundStyle(enabled ? Theme.onPrimary : Theme.onSurface.opacity(0.38))
            .background(enabled ? Theme.primary.opacity(configuration.isPressed ? 0.85 : 1) : Theme.onSurface.opacity(0.12), in: Capsule())
    }
}

/// Knopf mit Rahmen wie `OutlinedButton` in Material 3.
struct OutlinedButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.medium))
            .frame(maxWidth: .infinity, minHeight: 48)
            .foregroundStyle(Theme.primary)
            .background(Theme.primary.opacity(configuration.isPressed ? 0.1 : 0), in: Capsule())
            .overlay(Capsule().stroke(Theme.outline, lineWidth: 1))
    }
}

/// Getönter Knopf wie `FilledTonalButton` in Material 3.
struct TonalButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.medium))
            .frame(maxWidth: .infinity, minHeight: 48)
            .foregroundStyle(Theme.onSecondaryContainer)
            .background(Theme.secondaryContainer.opacity(configuration.isPressed ? 0.8 : 1), in: Capsule())
    }
}
