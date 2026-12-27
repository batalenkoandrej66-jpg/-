import SwiftUI

enum PDTheme {
    // Obsidian & Graphite Base Surfaces
    static let obsidianBg = Color(hex: 0x0A0E14)
    static let obsidianBgElevated = Color(hex: 0x0F151E)
    static let graphiteSurface = Color(hex: 0x121821)
    static let graphiteSurfaceVariant = Color(hex: 0x1A2230)
    static let graphiteSurfaceBright = Color(hex: 0x222D3F)
    static let graphiteOutline = Color(hex: 0x283548)
    static let graphiteOutlineGlow = Color(hex: 0x1F4B57)

    // Neon Gaming Accents
    static let neonCyan = Color(hex: 0x00E5FF)
    static let neonCyanDim = Color(hex: 0x00B8D4)
    static let neonCyanContainer = Color(hex: 0x00363F)
    static let onNeonCyan = Color(hex: 0x002026)

    static let electricLime = Color(hex: 0x69F0AE)
    static let electricLimeContainer = Color(hex: 0x0E3A28)
    static let onElectricLime = Color(hex: 0x002114)

    static let neonPurple = Color(hex: 0xB388FF)
    static let neonPurpleContainer = Color(hex: 0x2D1E4D)

    static let neonAmber = Color(hex: 0xFFCA28)
    static let coralError = Color(hex: 0xFF5252)
    static let coralErrorContainer = Color(hex: 0x451214)

    // Text Hierarchy
    static let iceWhite = Color(hex: 0xF0F4F8)
    static let steelMuted = Color(hex: 0x8FA3B8)
    static let steelDim = Color(hex: 0x5D7188)

    // Gamepad Face Accents
    static let padFaceA = Color(hex: 0x69F0AE)
    static let padFaceB = Color(hex: 0xFF5252)
    static let padFaceX = Color(hex: 0x00E5FF)
    static let padFaceY = Color(hex: 0xFFCA28)
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}

struct StatusPill: View {
    let label: String
    let color: Color
    var isLoading: Bool = false

    var body: some View {
        HStack(spacing: 6) {
            if isLoading {
                ProgressView()
                    .scaleEffect(0.65)
                    .tint(color)
                    .frame(width: 10, height: 10)
            } else {
                Circle()
                    .fill(color)
                    .frame(width: 7, height: 7)
            }
            Text(label)
                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                .foregroundColor(color)
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(color.opacity(0.14))
        .overlay(
            Capsule()
                .stroke(color.opacity(0.45), lineWidth: 1)
        )
        .clipShape(Capsule())
    }
}

struct MetaChip: View {
    let text: String
    var color: Color = PDTheme.steelMuted

    var body: some View {
        Text(text)
            .font(.system(size: 10.5, weight: .medium, design: .monospaced))
            .foregroundColor(color)
            .lineLimit(1)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(PDTheme.graphiteSurfaceVariant)
            .overlay(
                RoundedRectangle(cornerRadius: 7)
                    .stroke(PDTheme.graphiteOutline, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 7))
    }
}
