import AlertCore
import SwiftUI

struct DetailView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem

    @State private var showDeleteConfirm = false

    private var entities: [ExtractedEntity] {
        AlertTextParser.extractEntities(from: item.message)
    }

    private var firstUrl: ExtractedEntity? {
        entities.first { $0.kind == .url }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 10) {
                    LevelBadgeView(level: item.level)
                    Text("\(AlertTextParser.formatFullTime(item.createdAt))  ·  \(AlertTextParser.formatRelativeTime(item.createdAt, nowMillis: appState.nowMillis))")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                    Spacer()
                    if item.localTest {
                        Text("本地测试")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(.quaternary, in: Capsule())
                    }
                }

                Text(item.title)
                    .font(.system(size: 22, weight: .bold))
                    .textSelection(.enabled)

                VStack(alignment: .leading, spacing: 8) {
                    Text(MacSystemActions.linkifiedAttributedString(item.message))
                        .font(.system(size: 14))
                        .lineSpacing(5)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(16)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(Color(nsColor: .controlBackgroundColor))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(Color.primary.opacity(0.08), lineWidth: 1)
                )

                if appState.config.trade.enabled {
                    QuickTradeCardView(appState: appState, item: item)
                }

                if !entities.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("识别到的链接与链上地址")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundStyle(.secondary)

                        ForEach(entities) { entity in
                            EntityRowView(
                                entity: entity,
                                onOpenTradeDesk: entity.kind != .url ? {
                                    let intent = TradeNoticeIntent.resolve(item)
                                    let isSolana = entity.kind == .solanaAddress || entity.kind == .solanaTx
                                    let inferredId = isSolana ? TradeChain.solanaTradeId : (intent?.chainId ?? item.trade?.chainId)
                                        ?? TradeChain.infer(from: "\(item.title)\n\(item.message)")?.chainId
                                        ?? 56
                                    if entity.kind == .evmTx || entity.kind == .solanaTx {
                                        let reference = intent?.sourceHash(in: item)
                                        let matches = intent?.chainId == inferredId && reference.map {
                                            TradeChain.normalizedIdentifier($0, chainId: inferredId)
                                        } == TradeChain.normalizedIdentifier(entity.value, chainId: inferredId)
                                        appState.openTradeDesk(chainId: inferredId, route: matches ? (intent?.route ?? .innerCurve) : .innerCurve,
                                            side: matches ? (intent?.side ?? .buy) : .buy,
                                            token: matches ? (intent?.token(in: item) ?? "") : "", txHash: entity.value)
                                    } else {
                                        appState.openTradeDesk(chainId: inferredId, route: .outerDex, side: .buy, token: entity.value)
                                    }
                                } : nil
                            ) { message in
                                appState.showToast(message)
                            }
                        }
                    }
                }

                Divider()

                HStack(spacing: 10) {
                    Button {
                        MacSystemActions.copyToPasteboard("\(item.title)\n\n\(item.message)")
                        appState.showToast("已复制完整内容")
                    } label: {
                        Label("复制全文", systemImage: "doc.on.doc")
                    }
                    .buttonStyle(.bordered)

                    if let urlEntity = firstUrl {
                        Button {
                            if !MacSystemActions.openUrl(urlEntity.value) {
                                appState.showToast("无法打开链接")
                            }
                        } label: {
                            Label("打开首个链接", systemImage: "arrow.up.right.square")
                        }
                        .buttonStyle(.borderedProminent)
                    }

                    Spacer()

                    Button(role: .destructive) {
                        showDeleteConfirm = true
                    } label: {
                        Label("删除此条", systemImage: "trash")
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(24)
            .frame(maxWidth: 820, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .alert("删除这条通知？", isPresented: $showDeleteConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认删除", role: .destructive) {
                appState.deleteOne(item)
            }
        } message: {
            Text("将从 Mac 本地历史中移除「\(item.title.prefix(48))」。删除后可在底部提示栏立即撤销。")
        }
    }
}

private struct EntityRowView: View {
    let entity: ExtractedEntity
    var onOpenTradeDesk: (() -> Void)? = nil
    let onFeedback: (String) -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(entity.kind.label)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Color.accentColor)
                Text(entity.value)
                    .font(entity.kind.isMonospace ? .system(size: 12.5, design: .monospaced) : .system(size: 12.5))
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .textSelection(.enabled)
            }
            Spacer(minLength: 8)
            if let onOpenTradeDesk {
                Button {
                    onOpenTradeDesk()
                } label: {
                    Label("去交易台", systemImage: "bolt")
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
            if entity.kind == .url {
                Button {
                    if !MacSystemActions.openUrl(entity.value) {
                        onFeedback("无法打开链接")
                    }
                } label: {
                    Label("打开", systemImage: "safari")
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
            Button {
                MacSystemActions.copyToPasteboard(entity.value)
                onFeedback("已复制\(entity.kind.label)")
            } label: {
                Label("复制", systemImage: "doc.on.doc")
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(Color.primary.opacity(0.08), lineWidth: 1)
        )
    }
}
