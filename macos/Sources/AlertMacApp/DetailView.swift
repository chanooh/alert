import AlertCore
import SwiftUI

struct DetailView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem

    @State private var showDeleteConfirm = false
    @State private var showRawDetails = false
    @State private var showFoldedMints = false
    @State private var isEnriching = false

    private var foldedMints: [AlertHistoryItem] {
        appState.foldedSiblings(for: item)
    }

    private var baseDigest: AlertSummaryDigest {
        AlertSummaryDigest.parse(item, customChains: appState.config.trade.customChains)
    }

    private var digest: AlertSummaryDigest {
        if let enrichment = appState.enrichment(for: baseDigest) {
            return baseDigest.merged(with: enrichment)
        }
        return baseDigest
    }

    private var entities: [ExtractedEntity] {
        AlertTextParser.extractEntities(from: item.message)
    }

    private var firstUrl: ExtractedEntity? {
        entities.first { $0.kind == .url }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if digest.isWalletMonitorAlert || digest.actionKind != .generic {
                    AlertHeroSummaryCard(
                        item: item,
                        digest: digest,
                        nowMillis: appState.nowMillis,
                        isEnriching: isEnriching,
                        onRefreshDigest: {
                            Task {
                                isEnriching = true
                                await appState.loadTxEnrichmentIfNeeded(for: baseDigest, force: true)
                                isEnriching = false
                            }
                        },
                        onOpenTradeDeskWithToken: {
                            guard let cid = digest.chainId, !digest.tokenAddress.isEmpty else { return }
                            let side: TradeSide = digest.actionKind == .outerSell ? .sell : .buy
                            appState.openTradeDesk(chainId: cid, route: .outerDex, side: side, token: digest.tokenAddress, txHash: digest.txHash)
                        },
                        onCopyText: { value, label in
                            MacSystemActions.copyToPasteboard(value)
                            appState.showToast("已复制\(label)")
                        },
                        onOpenUrl: { raw in
                            if !MacSystemActions.openUrl(raw) {
                                appState.showToast("无法打开链接")
                            }
                        },
                        onDelete: {
                            showDeleteConfirm = true
                        }
                    )
                } else {
                    plainAlertHeaderCard
                }

                if foldedMints.count > 1 {
                    foldedMintsCard
                }

                if digest.isBtc {
                    BtcDetailCardView(
                        appState: appState,
                        item: item,
                        digest: digest,
                        onCopyText: { value, label in
                            MacSystemActions.copyToPasteboard(value)
                            appState.showToast("已复制\(label)")
                        },
                        onOpenUrl: { raw in
                            if !MacSystemActions.openUrl(raw) {
                                appState.showToast("无法打开链接")
                            }
                        }
                    )
                } else if appState.config.trade.enabled {
                    if (digest.actionKind == .mint || digest.actionKind == .paidContract || digest.actionKind == .paidCluster),
                       digest.chain?.isEvm == true, !digest.txHash.isEmpty {
                        QuickMintCardView(appState: appState, item: item, digest: digest)
                    }
                    QuickTradeCardView(appState: appState, item: item)
                }

                if digest.isWalletMonitorAlert || digest.actionKind != .generic {
                    DisclosureGroup(isExpanded: $showRawDetails) {
                        VStack(alignment: .leading, spacing: 10) {
                            Text(MacSystemActions.linkifiedAttributedString(item.message))
                                .font(.system(size: 12.5, design: .monospaced))
                                .lineSpacing(4)
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10))

                            if !entities.isEmpty {
                                compactEntitiesStrip
                            }
                        }
                        .padding(.top, 8)
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "doc.plaintext")
                                .font(.system(size: 11))
                            Text("原始通知正文与全部提取地址 (\(entities.count))")
                                .font(.system(size: 12, weight: .medium))
                        }
                        .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(Color(nsColor: .controlBackgroundColor).opacity(0.7))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(Color.primary.opacity(0.06), lineWidth: 1)
                    )
                } else if !entities.isEmpty {
                    compactEntitiesStrip
                }
            }
            .padding(20)
            .frame(maxWidth: 880, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .task(id: item.id) {
            showRawDetails = false
            showFoldedMints = false
            let d = baseDigest
            guard d.canEnrichOnChain else { return }
            isEnriching = appState.enrichment(for: d) == nil
            await appState.loadTxEnrichmentIfNeeded(for: d)
            isEnriching = false
        }
        .alert("删除这条通知？", isPresented: $showDeleteConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认删除", role: .destructive) {
                appState.deleteOne(item)
            }
        } message: {
            Text("将从 Mac 本地历史中移除「\(item.title.prefix(48))」。删除后可在底部提示栏立即撤销。")
        }
    }

    private var foldedMintsCard: some View {
        DisclosureGroup(isExpanded: $showFoldedMints) {
            VStack(spacing: 6) {
                ForEach(foldedMints) { mintItem in
                    let sub = AlertSummaryDigest.parse(mintItem, customChains: appState.config.trade.customChains)
                    HStack(spacing: 8) {
                        Text(sub.nftTokenId.isEmpty ? "NFT Mint" : "NFT #\(sub.nftTokenId)")
                            .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                            .foregroundStyle(.teal)
                        if !sub.txHash.isEmpty {
                            Text(AlertTextParser.abbreviate(sub.txHash, head: 8, tail: 6))
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(AlertTextParser.formatRelativeTime(mintItem.createdAt, nowMillis: appState.nowMillis))
                            .font(.system(size: 11))
                            .foregroundStyle(.secondary)
                        if !sub.txHash.isEmpty {
                            MiniIconButton(systemImage: "doc.on.doc", help: "复制 TxHash") {
                                MacSystemActions.copyToPasteboard(sub.txHash)
                                appState.showToast("已复制 TxHash")
                            }
                        }
                        if !sub.txExplorerUrl.isEmpty {
                            MiniIconButton(systemImage: "arrow.up.right.square", help: "浏览器查看") {
                                _ = MacSystemActions.openUrl(sub.txExplorerUrl)
                            }
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .padding(.top, 8)
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "square.stack.3d.up.fill")
                    .font(.system(size: 12))
                    .foregroundStyle(.teal)
                Text("同钱包同合约已折叠 \(foldedMints.count) 次 Mint（后续静默入库，不重复弹系统通知）")
                    .font(.system(size: 12, weight: .semibold))
                Spacer()
                Button(role: .destructive) {
                    appState.deleteFoldedGroup(foldedMints)
                } label: {
                    Text("删除整组")
                        .font(.system(size: 11))
                }
                .buttonStyle(.bordered)
                .controlSize(.mini)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Color.teal.opacity(0.07), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(Color.teal.opacity(0.24), lineWidth: 1)
        )
    }

    private var plainAlertHeaderCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                LevelBadgeView(level: item.level)
                Text("\(AlertTextParser.formatFullTime(item.createdAt)) · \(AlertTextParser.formatRelativeTime(item.createdAt, nowMillis: appState.nowMillis))")
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                if item.localTest {
                    Text("本地测试")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(.quaternary, in: Capsule())
                }
                Spacer()
                IconActionButton(systemImage: "doc.on.doc", help: "复制全文") {
                    MacSystemActions.copyToPasteboard("\(item.title)\n\n\(item.message)")
                    appState.showToast("已复制完整内容")
                }
                if let urlEntity = firstUrl {
                    IconActionButton(systemImage: "safari", help: "打开首个链接") {
                        if !MacSystemActions.openUrl(urlEntity.value) {
                            appState.showToast("无法打开链接")
                        }
                    }
                }
                IconActionButton(systemImage: "trash", help: "删除此条", tint: .red) {
                    showDeleteConfirm = true
                }
            }

            Text(item.title)
                .font(.system(size: 19, weight: .bold))
                .textSelection(.enabled)

            Text(MacSystemActions.linkifiedAttributedString(item.message))
                .font(.system(size: 13.5))
                .lineSpacing(5)
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .stroke(Color.primary.opacity(0.08), lineWidth: 1)
        )
    }

    private var compactEntitiesStrip: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(entities) { entity in
                CompactEntityRow(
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
                            appState.openTradeDesk(
                                chainId: inferredId,
                                route: matches ? (intent?.route ?? .innerCurve) : .innerCurve,
                                side: matches ? (intent?.side ?? .buy) : .buy,
                                token: matches ? (intent?.token(in: item) ?? "") : "",
                                txHash: entity.value
                            )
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
}

// MARK: - High-Signal Trading Hero Summary Card

private struct AlertHeroSummaryCard: View {
    let item: AlertHistoryItem
    let digest: AlertSummaryDigest
    let nowMillis: Int64
    let isEnriching: Bool
    let onRefreshDigest: () -> Void
    let onOpenTradeDeskWithToken: () -> Void
    let onCopyText: (String, String) -> Void
    let onOpenUrl: (String) -> Void
    let onDelete: () -> Void

    private var actionTint: Color {
        switch digest.actionKind {
        case .outerBuy: return Color(red: 0.14, green: 0.72, blue: 0.40)
        case .outerSell, .innerSell: return Color(red: 0.92, green: 0.36, blue: 0.24)
        case .outerSwap: return Color(red: 0.22, green: 0.58, blue: 0.96)
        case .launchBuy, .innerBuy: return Color(red: 0.96, green: 0.56, blue: 0.14)
        case .curveCandidate: return .orange
        case .bridge: return .purple
        case .ido: return Color(red: 0.20, green: 0.62, blue: 0.96)
        case .paidCluster: return .red
        case .paidContract: return .secondary
        case .batchGas: return Color(red: 0.92, green: 0.48, blue: 0.12)
        case .mint, .mintAssisted: return .teal
        case .generic: return .accentColor
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Row 1: Action Badge + Chain + Protocol + Time + Compact Icon Bar
            HStack(spacing: 8) {
                HStack(spacing: 5) {
                    Image(systemName: digest.actionKind.systemImage)
                        .font(.system(size: 12.5, weight: .bold))
                    Text(digest.actionKind.label)
                        .font(.system(size: 13, weight: .bold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(actionTint, in: Capsule())

                if !digest.chainDisplayName.isEmpty {
                    Text(digest.chainDisplayName)
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3.5)
                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                }

                if !digest.tokenSymbol.isEmpty || !digest.tokenName.isEmpty {
                    HStack(spacing: 5) {
                        if !digest.tokenSymbol.isEmpty {
                            Text(digest.tokenSymbol)
                                .font(.system(size: 13, weight: .heavy))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                        }
                        if !digest.tokenName.isEmpty && digest.tokenName.lowercased() != digest.tokenSymbol.lowercased() {
                            Text(digest.tokenName)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                                .truncationMode(.tail)
                        }
                        if digest.isNftMint && !digest.nftTokenId.isEmpty {
                            Text("#\(digest.nftTokenId)")
                                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                                .foregroundStyle(actionTint)
                                .lineLimit(1)
                        }
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 3.5)
                    .background(actionTint.opacity(0.14), in: Capsule())
                    .overlay(
                        Capsule()
                            .stroke(actionTint.opacity(0.32), lineWidth: 1)
                    )
                    .layoutPriority(1)
                    .help(digest.tokenAddress.isEmpty ? digest.tokenDisplayLabel : "\(digest.tokenDisplayLabel)\n\(digest.tokenAddress)")
                }

                if !digest.compactCallBadge.isEmpty {
                    Text(digest.compactCallBadge)
                        .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                        .foregroundStyle(Color.accentColor)
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3.5)
                        .background(Color.accentColor.opacity(0.11), in: Capsule())
                        .help(digest.methodArgsSummary.isEmpty
                              ? "\(digest.methodSignature) (\(digest.methodSelector))"
                              : "\(digest.methodSignature)\n参数：\(digest.methodArgsSummary)\nSelector：\(digest.methodSelector)")
                }

                if !digest.protocolLabel.isEmpty {
                    Text(digest.protocolLabel)
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3.5)
                        .background(Color.primary.opacity(0.07), in: Capsule())
                }

                Text(AlertTextParser.formatRelativeTime(item.createdAt, nowMillis: nowMillis))
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .help(AlertTextParser.formatFullTime(item.createdAt))

                Spacer(minLength: 4)

                // Pure icon action group
                HStack(spacing: 4) {
                    if digest.canEnrichOnChain {
                        IconActionButton(
                            systemImage: "arrow.clockwise",
                            help: "刷新链上代币名、流向与余额",
                            spinning: isEnriching,
                            action: onRefreshDigest
                        )
                    }
                    if !digest.txExplorerUrl.isEmpty {
                        IconActionButton(systemImage: "safari", help: "在区块浏览器中查看交易") {
                            onOpenUrl(digest.txExplorerUrl)
                        }
                    }
                    if !digest.txHash.isEmpty {
                        IconActionButton(systemImage: "number", help: "复制 TxHash：\(digest.txHash)") {
                            onCopyText(digest.txHash, "TxHash")
                        }
                    }
                    IconActionButton(systemImage: "doc.on.doc", help: "复制通知原文") {
                        onCopyText("\(item.title)\n\n\(item.message)", "通知原文")
                    }
                    IconActionButton(systemImage: "trash", help: "删除此条通知", tint: .red.opacity(0.85), action: onDelete)
                }
            }

            // Row 2: Who & Which Group (Prominent)
            if !digest.groups.isEmpty || !digest.payerWallet.isEmpty {
                HStack(spacing: 8) {
                    Image(systemName: "person.2.fill")
                        .font(.system(size: 11.5))
                        .foregroundStyle(actionTint)

                    if !digest.groups.isEmpty {
                        HStack(spacing: 5) {
                            ForEach(digest.groups, id: \.self) { group in
                                Text(group)
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundStyle(actionTint)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 3)
                                    .background(actionTint.opacity(0.14), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            }
                        }
                    } else {
                        Text("监控钱包")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.secondary)
                    }

                    if !digest.payerWallet.isEmpty {
                        HStack(spacing: 4) {
                            Text(AlertTextParser.abbreviate(digest.payerWallet, head: 6, tail: 4))
                                .font(.system(size: 12, weight: .semibold, design: .monospaced))
                                .foregroundStyle(.primary)
                                .help(digest.payerWallet)
                            MiniIconButton(systemImage: "doc.on.doc", help: "复制付款钱包") {
                                onCopyText(digest.payerWallet, "付款钱包")
                            }
                            if !digest.walletExplorerUrl.isEmpty {
                                MiniIconButton(systemImage: "arrow.up.right.square", help: "浏览器查看钱包") {
                                    onOpenUrl(digest.walletExplorerUrl)
                                }
                            }
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    }

                    Spacer()
                }
            }

            // Row 3: Prominent Asset Flow Hero Banner (e.g. 0.5 BNB → 12.83M GUGUGAGA + Balances)
            if digest.outLeg != nil || digest.inLeg != nil || isEnriching || digest.walletTokenBalance != nil || digest.myTokenBalance != nil {
                HStack(alignment: .center, spacing: 12) {
                    if digest.outLeg != nil || digest.inLeg != nil {
                        HStack(spacing: 10) {
                            flowPill(
                                leg: digest.outLeg,
                                fallback: "流出",
                                accent: digest.actionKind == .outerSell ? Color(red: 0.92, green: 0.36, blue: 0.24) : .primary
                            )

                            Image(systemName: "arrow.right")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(actionTint)

                            flowPill(
                                leg: digest.inLeg,
                                fallback: !digest.tokenSymbol.isEmpty
                                    ? digest.tokenSymbol
                                    : (digest.destinationChain.isEmpty ? "目标资产" : "跨链 → \(digest.destinationChain)"),
                                accent: digest.actionKind == .outerBuy || digest.actionKind == .innerBuy || digest.actionKind == .launchBuy
                                    ? Color(red: 0.14, green: 0.72, blue: 0.40)
                                    : actionTint
                            )
                        }
                    } else if !digest.tokenSymbol.isEmpty || !digest.tokenName.isEmpty {
                        HStack(spacing: 6) {
                            if !digest.tokenSymbol.isEmpty {
                                Text(digest.tokenSymbol)
                                    .font(.system(size: 17, weight: .heavy))
                                    .foregroundStyle(actionTint)
                            }
                            if !digest.tokenName.isEmpty && digest.tokenName.lowercased() != digest.tokenSymbol.lowercased() {
                                Text(digest.tokenName)
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                            if digest.isNftMint && !digest.nftTokenId.isEmpty {
                                Text("#\(digest.nftTokenId)")
                                    .font(.system(size: 12, weight: .semibold, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }

                    Spacer(minLength: 8)

                    if isEnriching {
                        HStack(spacing: 5) {
                            ProgressView().controlSize(.mini)
                            Text("解析币名与余额…")
                                .font(.system(size: 11))
                                .foregroundStyle(.secondary)
                        }
                    } else if digest.walletTokenBalance != nil || digest.myTokenBalance != nil {
                        VStack(alignment: .trailing, spacing: 3) {
                            if let wBal = digest.walletTokenBalance {
                                HStack(spacing: 4) {
                                    Text("该钱包余额")
                                        .font(.system(size: 10.5))
                                        .foregroundStyle(.secondary)
                                    Text("\(wBal) \(digest.tokenSymbol)")
                                        .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                        .foregroundStyle(.primary)
                                }
                            }
                            if let mBal = digest.myTokenBalance {
                                let positive = mBal != "0"
                                HStack(spacing: 4) {
                                    Text("我的持仓")
                                        .font(.system(size: 10.5))
                                        .foregroundStyle(.secondary)
                                    Text("\(mBal) \(digest.tokenSymbol)")
                                        .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                        .foregroundStyle(positive ? Color(red: 0.14, green: 0.72, blue: 0.40) : .secondary)
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(actionTint.opacity(0.085), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(actionTint.opacity(0.28), lineWidth: 1)
                )
            }

            // Row 4: Three Critical Identities (Token CA / BTC Asset | Payer Wallet | Target)
            HStack(spacing: 8) {
                IdentityChipCard(
                    title: digest.isBtc
                        ? "资产 / 协议"
                        : (digest.tokenSymbol.isEmpty ? "代币 CA" : "代币 CA · \(digest.tokenSymbol)"),
                    subtitle: digest.tokenName.isEmpty || digest.tokenName.lowercased() == digest.tokenSymbol.lowercased() ? nil : digest.tokenName,
                    address: digest.tokenAddress,
                    highlighted: !digest.tokenAddress.isEmpty,
                    accent: actionTint,
                    copyHelp: digest.isBtc ? "复制资产标识" : "复制代币 CA",
                    explorerUrl: digest.tokenExplorerUrl,
                    dexScreenerUrl: digest.dexScreenerUrl,
                    onCopy: { onCopyText(digest.tokenAddress, digest.isBtc ? "资产标识" : "代币 CA") },
                    onOpenUrl: onOpenUrl,
                    onOpenTradeDesk: (digest.isBtc || digest.tokenAddress.isEmpty) ? nil : onOpenTradeDeskWithToken
                )

                IdentityChipCard(
                    title: digest.isBtc ? "发起钱包" : "付款钱包",
                    subtitle: nil,
                    address: digest.payerWallet,
                    highlighted: false,
                    accent: .accentColor,
                    copyHelp: digest.isBtc ? "复制发起钱包" : "复制付款钱包",
                    explorerUrl: digest.walletExplorerUrl,
                    dexScreenerUrl: "",
                    onCopy: { onCopyText(digest.payerWallet, digest.isBtc ? "发起钱包" : "付款钱包") },
                    onOpenUrl: onOpenUrl,
                    onOpenTradeDesk: nil
                )

                IdentityChipCard(
                    title: digest.isBtc
                        ? "目标地址"
                        : (digest.methodDisplayTitle.isEmpty ? "交互合约" : "交互合约 · \(digest.methodDisplayTitle)"),
                    subtitle: digest.methodArgsSummary.isEmpty ? nil : digest.methodArgsSummary,
                    address: digest.targetContract,
                    highlighted: false,
                    accent: .secondary,
                    copyHelp: digest.isBtc ? "复制目标地址" : "复制交互合约",
                    explorerUrl: digest.targetExplorerUrl,
                    dexScreenerUrl: "",
                    onCopy: { onCopyText(digest.targetContract, digest.isBtc ? "目标地址" : "交互合约") },
                    onOpenUrl: onOpenUrl,
                    onOpenTradeDesk: nil
                )
            }

            if !digest.reasonNote.isEmpty {
                HStack(spacing: 5) {
                    Image(systemName: "info.circle")
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                    Text(digest.reasonNote)
                        .font(.system(size: 11.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(actionTint.opacity(0.32), lineWidth: 1.2)
        )
    }

    @ViewBuilder
    private func flowPill(leg: AlertFlowLeg?, fallback: String, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            if let leg {
                HStack(spacing: 4) {
                    if !leg.amountText.isEmpty {
                        Text(leg.isEstimated ? "~\(leg.amountText)" : leg.amountText)
                            .font(.system(size: 18, weight: .heavy, design: .monospaced))
                            .foregroundStyle(accent)
                    }
                    Text(leg.symbol.isEmpty ? fallback : leg.symbol)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(leg.amountText.isEmpty ? accent : .primary)
                        .lineLimit(1)
                }
            } else {
                Text(fallback)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(.secondary)
            }
        }
    }
}

private struct IdentityChipCard: View {
    let title: String
    let subtitle: String?
    let address: String
    let highlighted: Bool
    let accent: Color
    let copyHelp: String
    let explorerUrl: String
    let dexScreenerUrl: String
    let onCopy: () -> Void
    let onOpenUrl: (String) -> Void
    let onOpenTradeDesk: (() -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 4) {
                Text(title)
                    .font(.system(size: 10.5, weight: highlighted ? .bold : .medium))
                    .foregroundStyle(highlighted ? accent : .secondary)
                    .lineLimit(1)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.system(size: 10))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            HStack(spacing: 5) {
                if address.isEmpty {
                    Text("—")
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundStyle(.secondary)
                } else {
                    Text(AlertTextParser.abbreviate(address, head: 6, tail: 4))
                        .font(.system(size: 12, weight: .semibold, design: .monospaced))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .help(address)

                    Spacer(minLength: 2)

                    MiniIconButton(systemImage: "doc.on.doc", help: "\(copyHelp)：\(address)", action: onCopy)

                    if !explorerUrl.isEmpty {
                        MiniIconButton(systemImage: "arrow.up.right.square", help: "在区块浏览器查看") {
                            onOpenUrl(explorerUrl)
                        }
                    }
                    if !dexScreenerUrl.isEmpty {
                        MiniIconButton(systemImage: "chart.xyaxis.line", help: "在 DexScreener 查看行情") {
                            onOpenUrl(dexScreenerUrl)
                        }
                    }
                    if let onOpenTradeDesk {
                        MiniIconButton(systemImage: "bolt.fill", help: "发送到独立交易台", tint: .orange, action: onOpenTradeDesk)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(
            highlighted ? accent.opacity(0.08) : Color.primary.opacity(0.04),
            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .stroke(highlighted ? accent.opacity(0.32) : Color.primary.opacity(0.06), lineWidth: 1)
        )
    }
}

private struct IconActionButton: View {
    let systemImage: String
    let help: String
    var tint: Color = .secondary
    var spinning: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if spinning {
                    ProgressView().controlSize(.mini)
                } else {
                    Image(systemName: systemImage)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(tint)
                }
            }
            .frame(width: 26, height: 26)
            .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
        }
        .buttonStyle(.plain)
        .help(help)
    }
}

private struct MiniIconButton: View {
    let systemImage: String
    let help: String
    var tint: Color = .secondary
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 20, height: 20)
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 5, style: .continuous))
        }
        .buttonStyle(.plain)
        .help(help)
    }
}

private struct CompactEntityRow: View {
    let entity: ExtractedEntity
    var onOpenTradeDesk: (() -> Void)? = nil
    let onFeedback: (String) -> Void

    var body: some View {
        HStack(spacing: 8) {
            Text(entity.kind.label)
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(Color.accentColor)
                .frame(width: 58, alignment: .leading)
            Text(entity.value)
                .font(entity.kind.isMonospace ? .system(size: 11.5, design: .monospaced) : .system(size: 11.5))
                .lineLimit(1)
                .truncationMode(.middle)
                .textSelection(.enabled)
            Spacer(minLength: 4)
            if let onOpenTradeDesk {
                MiniIconButton(systemImage: "bolt.fill", help: "去交易台", tint: .orange, action: onOpenTradeDesk)
            }
            if entity.kind == .url {
                MiniIconButton(systemImage: "safari", help: "打开链接", tint: .accentColor) {
                    if !MacSystemActions.openUrl(entity.value) {
                        onFeedback("无法打开链接")
                    }
                }
            }
            MiniIconButton(systemImage: "doc.on.doc", help: "复制\(entity.kind.label)") {
                MacSystemActions.copyToPasteboard(entity.value)
                onFeedback("已复制\(entity.kind.label)")
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 8))
    }
}
