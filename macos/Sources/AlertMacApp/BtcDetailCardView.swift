import AlertCore
import SwiftUI

struct BtcDetailCardView: View {
    let item: AlertHistoryItem
    let digest: AlertSummaryDigest
    let onCopyText: (String, String) -> Void
    let onOpenUrl: (String) -> Void

    private let btcOrange = Color(red: 0.96, green: 0.58, blue: 0.14)

    private var combinedText: String {
        "\(item.title)\n\(item.message)\n\(digest.reasonNote)"
    }

    private var isMempool: Bool {
        let lower = item.message.lowercased()
        if lower.contains("· mempool") { return true }
        if let state = item.walletEvent?.state, state == "final" { return false }
        return false
    }

    private var feeRateText: String? {
        firstMatch(#"([0-9]+(?:\.[0-9]+)?)\s*sat/vB"#)
    }

    private var postageText: String? {
        firstMatch(#"(?:邮资\s*|·\s*)([0-9]+)\s*(?:sats|邮资)"#)
            ?? firstMatch(#"([0-9]+)\s*邮资"#)
    }

    private var batchText: String? {
        if let split = firstMatch(#"(Split\s*1\s*拆\s*[0-9]+|1\s*拆\s*[0-9]+)"#) { return split }
        if let multi = firstMatch(#"(单笔\s*[0-9]+\s*连发)"#) { return multi }
        if let cnt = firstMatch(#"数量\s*×([0-9]+)"#) { return "×\(cnt)" }
        return nil
    }

    private var costProfileText: String? {
        if combinedText.contains("0平台费科学家") { return "0 平台费科学家" }
        if combinedText.contains("正价前端") { return "Ord Dropz 正价前端" }
        return nil
    }

    private var runeIdText: String? {
        if digest.tokenAddress.hasPrefix("rune:") {
            return String(digest.tokenAddress.dropFirst(5))
        }
        return firstMatch(#"\(([0-9]+:[0-9]+)\)"#)
    }

    private var parentCommitPrefix: String? {
        firstMatch(#"Commit\s+([0-9a-fA-F]{12,64})"#)
    }

    private func firstMatch(_ pattern: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return nil }
        let text = combinedText
        let range = NSRange(text.startIndex..., in: text)
        guard let match = regex.firstMatch(in: text, range: range) else { return nil }
        let idx = match.numberOfRanges > 1 ? 1 : 0
        guard let r = Range(match.range(at: idx), in: text) else { return nil }
        return String(text[r])
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Header
            HStack(spacing: 8) {
                Image(systemName: "bitcoinsign.circle.fill")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(btcOrange)

                Text("BTC 链上情报")
                    .font(.system(size: 14, weight: .bold))

                if !digest.protocolLabel.isEmpty {
                    Text(digest.protocolLabel)
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(btcOrange)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(btcOrange.opacity(0.14), in: Capsule())
                }

                Spacer()

                if isMempool {
                    HStack(spacing: 4) {
                        Circle().fill(btcOrange).frame(width: 6, height: 6)
                        Text("Mempool 未确认")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(btcOrange)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(btcOrange.opacity(0.14), in: Capsule())
                } else if let height = digest.blockHeight, height > 0 {
                    HStack(spacing: 4) {
                        Circle().fill(Color(red: 0.14, green: 0.72, blue: 0.40)).frame(width: 6, height: 6)
                        Text("区块 #\(height)")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                            .foregroundStyle(Color(red: 0.14, green: 0.72, blue: 0.40))
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color(red: 0.14, green: 0.72, blue: 0.40).opacity(0.14), in: Capsule())
                }
            }

            // Metrics Strip
            let pills = metricPills
            if !pills.isEmpty {
                HStack(spacing: 8) {
                    ForEach(pills, id: \.title) { pill in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(pill.title)
                                .font(.system(size: 10, weight: .medium))
                                .foregroundStyle(.secondary)
                            Text(pill.value)
                                .font(.system(size: 12, weight: .bold, design: .monospaced))
                                .foregroundStyle(pill.tint)
                                .lineLimit(1)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                    }
                }
            }

            // Full Action Description
            if !digest.reasonNote.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    Text("行为解析")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.secondary)
                    Text(digest.reasonNote)
                        .font(.system(size: 13, weight: .medium))
                        .lineSpacing(3)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(11)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            // Quick BTC Explorer Links
            HStack(spacing: 8) {
                if !digest.txHash.isEmpty {
                    btcLinkButton(title: "Mempool 交易", icon: "waveform.path.ecg", tint: btcOrange) {
                        onOpenUrl("https://mempool.space/tx/\(digest.txHash)")
                    }
                    btcLinkButton(title: "Ordiscan", icon: "sparkles", tint: .teal) {
                        onOpenUrl("https://ordiscan.com/tx/\(digest.txHash)")
                    }
                    btcLinkButton(title: "UniSat", icon: "cube.transparent", tint: .accentColor) {
                        onOpenUrl("https://unisat.io/tx/\(digest.txHash)")
                    }
                }
                if !digest.payerWallet.isEmpty {
                    btcLinkButton(title: "钱包地址", icon: "person.text.rectangle", tint: .secondary) {
                        onOpenUrl("https://mempool.space/address/\(digest.payerWallet)")
                    }
                    btcLinkButton(title: "钱包铭文/符文", icon: "tray.full", tint: .secondary) {
                        onOpenUrl("https://ordiscan.com/address/\(digest.payerWallet)")
                    }
                }
                if let runeId = runeIdText {
                    btcLinkButton(title: "复制 \(runeId)", icon: "doc.on.doc", tint: .secondary) {
                        onCopyText(runeId, "Rune ID")
                    }
                }
                Spacer(minLength: 0)
            }
        }
        .padding(15)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .stroke(btcOrange.opacity(0.28), lineWidth: 1)
        )
    }

    private struct MetricPill {
        let title: String
        let value: String
        let tint: Color
    }

    private var metricPills: [MetricPill] {
        var result: [MetricPill] = []
        if let fee = feeRateText {
            result.append(.init(title: "费率", value: "\(fee) sat/vB", tint: btcOrange))
        }
        if let postage = postageText {
            result.append(.init(title: "邮资", value: "\(postage) sats", tint: .primary))
        }
        if let batch = batchText {
            result.append(.init(title: "批量形态", value: batch, tint: .teal))
        }
        if let cost = costProfileText {
            result.append(.init(title: "成本标签", value: cost, tint: cost.contains("0") ? Color(red: 0.14, green: 0.72, blue: 0.40) : .primary))
        }
        if let runeId = runeIdText {
            result.append(.init(title: "Rune ID", value: runeId, tint: .accentColor))
        }
        if let commit = parentCommitPrefix {
            result.append(.init(title: "父 Commit", value: "\(commit.prefix(10))…", tint: .secondary))
        }
        return Array(result.prefix(4))
    }

    private func btcLinkButton(title: String, icon: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                Text(title)
                    .font(.system(size: 11.5, weight: .semibold))
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 9)
            .padding(.vertical, 5)
            .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
