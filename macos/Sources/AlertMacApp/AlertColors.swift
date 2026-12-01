import AlertCore
import AppKit
import SwiftUI

struct AlertLevelStyle {
    let accent: Color
    let badgeBackground: Color
    let iconName: String
}

extension AlertLevel {
    var style: AlertLevelStyle {
        switch self {
        case .critical:
            return AlertLevelStyle(
                accent: Color(red: 0.94, green: 0.30, blue: 0.30),
                badgeBackground: Color(red: 0.94, green: 0.30, blue: 0.30).opacity(0.16),
                iconName: "exclamationmark.octagon.fill"
            )
        case .urgent:
            return AlertLevelStyle(
                accent: Color(red: 0.96, green: 0.50, blue: 0.14),
                badgeBackground: Color(red: 0.96, green: 0.50, blue: 0.14).opacity(0.16),
                iconName: "megaphone.fill"
            )
        case .warning:
            return AlertLevelStyle(
                accent: Color(red: 0.88, green: 0.65, blue: 0.08),
                badgeBackground: Color(red: 0.88, green: 0.65, blue: 0.08).opacity(0.16),
                iconName: "exclamationmark.triangle.fill"
            )
        case .info:
            return AlertLevelStyle(
                accent: Color(red: 0.16, green: 0.64, blue: 0.95),
                badgeBackground: Color(red: 0.16, green: 0.64, blue: 0.95).opacity(0.16),
                iconName: "info.circle.fill"
            )
        }
    }
}

struct LevelBadgeView: View {
    let level: AlertLevel
    var compact: Bool = false

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: level.style.iconName)
                .font(.system(size: compact ? 9 : 11, weight: .semibold))
            Text(level.shortLabel)
                .font(.system(size: compact ? 10 : 11, weight: .bold))
        }
        .foregroundStyle(level.style.accent)
        .padding(.horizontal, compact ? 6 : 8)
        .padding(.vertical, compact ? 2 : 3)
        .background(level.style.badgeBackground, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }
}

enum MacSystemActions {
    static func copyToPasteboard(_ text: String) {
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(text, forType: .string)
    }

    @discardableResult
    static func openUrl(_ raw: String) -> Bool {
        guard let url = URL(string: raw),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else { return false }
        return NSWorkspace.shared.open(url)
    }

    static func linkifiedAttributedString(_ text: String) -> AttributedString {
        var attributed = AttributedString(text)
        for match in AlertTextParser.findUrls(in: text) {
            guard let url = URL(string: match.url),
                  let attrRange = Range(match.range, in: attributed)
            else { continue }
            attributed[attrRange].link = url
            attributed[attrRange].foregroundColor = Color(red: 0.22, green: 0.68, blue: 0.98)
            attributed[attrRange].underlineStyle = .single
        }
        return attributed
    }
}
