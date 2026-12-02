import AlertCore
import SwiftUI

private enum PortfolioSubTab: String, CaseIterable, Identifiable {
    case holdings
    case orders

    var id: String { rawValue }
}

private enum OrderStatusFilter: String, CaseIterable, Identifiable {
    case all
    case pending
    case confirmed
    case issue

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return "全部"
        case .pending: return "待处理"
        case .confirmed: return "已确认"
        case .issue: return "异常/已替换"
        }
    }
}

struct TradeDeskView: View {
    @ObservedObject var appState: AppState

    @State private var subTab: PortfolioSubTab = .holdings
    @State private var orderFilter: OrderStatusFilter = .all
    @State private var showUnpricedHoldings = false
    @State private var showWalletCoverage = false
    @State private var chainFilterId: Int? = nil
    @State private var busyTxHash: String?
    @State private var inspectionTarget: (chainId: Int, txHash: String, result: UnresolvedInspection)?
    @State private var pendingCancelTarget: PortfolioOrder?
    @State private var showAddWatchBar = false
    @State private var watchChainId: Int = 56
    @State private var watchTokenInput = ""
    @State private var watchNoteInput = ""
    @State private var watchError = ""
    @State private var valuationHints: [String: String] = [:]
    @State private var watchedBalances: [String: String] = [:]

    private var evmChainChoices: [(id: Int, name: String)] {
        var rows: [(Int, String)] = TradeChain.allCases.filter { $0 != .custom }.compactMap { c in
            guard let id = c.chainId else { return nil }
            return (id, c.displayName)
        }
        for custom in appState.config.trade.customChains ?? [] {
            rows.append((custom.chainId, custom.name))
        }
        return rows
    }

    private var watchedOnlyItems: [WatchedTokenItem] {
        guard showUnpricedHoldings else { return [] }
        let existingKeys = Set(appState.portfolio.holdings.map(\.id))
        return (appState.config.trade.watchedHoldings ?? []).filter { item in
            if existingKeys.contains(item.id) { return false }
            if let cid = chainFilterId, item.chainId != cid { return false }
            return true
        }
    }

    private var filteredHoldings: [PortfolioHolding] {
        appState.portfolio.holdings.filter { item in
            if let cid = chainFilterId, item.chainId != cid { return false }
            return item.meetsWalletValueFloor ||
                (showUnpricedHoldings && item.hasPositiveBalance && item.valueUsdCents == nil)
        }.sorted { lhs, rhs in
            let a = lhs.valueUsdCents ?? "", b = rhs.valueUsdCents ?? ""
            if a.count != b.count { return a.count > b.count }
            if a != b { return a > b }
            return lhs.id < rhs.id
        }
    }

    private var unpricedCount: Int {
        appState.portfolio.holdings.filter {
            (chainFilterId == nil || $0.chainId == chainFilterId) && $0.hasPositiveBalance && $0.valueUsdCents == nil
        }.count
    }

    private var filteredOrders: [PortfolioOrder] {
        appState.portfolio.orders.filter { order in
            if let cid = chainFilterId, order.chainId != cid { return false }
            switch orderFilter {
            case .all: return true
            case .pending: return order.isUnresolved
            case .confirmed: return order.status == "confirmed"
            case .issue: return ["reverted", "abandoned", "replaced", "expired"].contains(order.status)
            }
        }
    }

    private var availableChainIds: [Int] {
        let ids = Set(appState.portfolio.holdings.map(\.chainId) + appState.portfolio.orders.map(\.chainId))
        return ids.sorted()
    }

    var body: some View {
        HSplitView {
            // Left: Quick Trade Desk
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if !appState.portfolio.blocked.isEmpty {
                        blockedBanner
                    }

                    QuickTradeCardView(appState: appState, standaloneSeed: appState.tradeDeskSeed)

                    if let error = appState.portfolio.error, !error.isEmpty {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(.orange)
                            Text("持仓同步提示：\(error)")
                                .font(.system(size: 12))
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button("重试") {
                                Task { await appState.refreshPortfolio(discoverHoldings: true) }
                            }
                            .controlSize(.small)
                        }
                        .padding(10)
                        .background(Color.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: 10))
                    }
                }
                .padding(18)
            }
            .frame(minWidth: 440, idealWidth: 520, maxWidth: .infinity)

            // Right: Holdings & Orders
            VStack(spacing: 0) {
                portfolioHeader
                Divider()
                if subTab == .holdings {
                    holdingsListView
                } else {
                    ordersListView
                }
            }
            .frame(minWidth: 400, idealWidth: 500, maxWidth: .infinity)
            .background(Color(nsColor: .windowBackgroundColor))
        }
        .onAppear {
            Task { await appState.refreshWalletPortfolioIfNeeded() }
        }
        .alert(
            "确认取消此待确认交易？",
            isPresented: Binding(
                get: { pendingCancelTarget != nil },
                set: { if !$0 { pendingCancelTarget = nil } }
            )
        ) {
            Button("返回", role: .cancel) { pendingCancelTarget = nil }
            Button("提 Gas 取消", role: .destructive) {
                if let target = pendingCancelTarget {
                    pendingCancelTarget = nil
                    runCancel(chainId: target.chainId, txHash: target.txHash)
                }
            }
        } message: {
            if let target = pendingCancelTarget {
                Text("将使用相同 Nonce (#\(target.nonce)) 向主钱包发送 0 值自转交易，并提高至少 35% Gas 费以尝试覆盖原交易 \(AlertTextParser.abbreviate(target.txHash, head: 10, tail: 8))。")
            }
        }
        .alert(
            inspectionTarget?.result.canRelease == true ? "确认解除本地阻塞？" : "未决交易核查结果",
            isPresented: Binding(
                get: { inspectionTarget != nil },
                set: { if !$0 { inspectionTarget = nil } }
            )
        ) {
            if let target = inspectionTarget, target.result.canRelease {
                Button("取消", role: .cancel) { inspectionTarget = nil }
                Button("确认解除阻塞", role: .destructive) {
                    inspectionTarget = nil
                    Task {
                        let msg = await appState.releaseUnresolved(chainId: target.chainId, hash: target.txHash)
                        appState.showToast(msg)
                        await appState.refreshPortfolio()
                    }
                }
            } else {
                Button("知道了", role: .cancel) { inspectionTarget = nil }
            }
        } message: {
            if let target = inspectionTarget {
                Text("\(target.result.summary)\n\n" + (target.result.canRelease
                    ? "节点查不到不代表原交易永久失效，原交易仍可能稍后上链与新交易竞争同一个 nonce。确认后仅解除本地阻塞，不会取消原交易。"
                    : "建议先点击「查回执」或使用「提 Gas 加速 / 取消」。"))
            }
        }
    }

    // MARK: - Blocked Banner

    private var blockedBanner: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "hand.raised.fill")
                    .foregroundStyle(.red)
                Text("当前有 \(appState.portfolio.blocked.count) 条链存在未决交易阻塞")
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundStyle(.red)
                Spacer()
            }
            ForEach(appState.portfolio.blocked) { item in
                HStack(spacing: 8) {
                    Text(appState.config.trade.chainDisplayName(chainId: item.chainId))
                        .font(.system(size: 11, weight: .bold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(Color.red.opacity(0.14), in: Capsule())
                        .foregroundStyle(.red)
                    Text(AlertTextParser.abbreviate(item.txHash, head: 10, tail: 8))
                        .font(.system(size: 11.5, design: .monospaced))
                        .textSelection(.enabled)
                    Spacer()
                    Button("查回执") {
                        runRefreshReceipt(chainId: item.chainId, txHash: item.txHash)
                    }
                    .controlSize(.mini)
                    .buttonStyle(.bordered)
                    .disabled(busyTxHash == item.txHash)

                    Button("加速") {
                        runSpeedUp(chainId: item.chainId, txHash: item.txHash)
                    }
                    .controlSize(.mini)
                    .buttonStyle(.bordered)
                    .disabled(busyTxHash == item.txHash)

                    Button("核查/解除") {
                        runInspectUnresolved(chainId: item.chainId, txHash: item.txHash)
                    }
                    .controlSize(.mini)
                    .buttonStyle(.borderedProminent)
                    .tint(.red)
                    .disabled(busyTxHash == item.txHash)
                }
            }
        }
        .padding(12)
        .background(Color.red.opacity(0.09), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(Color.red.opacity(0.28), lineWidth: 1)
        )
    }

    // MARK: - Portfolio Header

    private var portfolioHeader: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Picker("", selection: $subTab) {
                    Text("持仓代币 (\(filteredHoldings.count))").tag(PortfolioSubTab.holdings)
                    Text("最近订单 (\(appState.portfolio.orders.count))").tag(PortfolioSubTab.orders)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 260)

                Spacer()

                if !appState.portfolio.account.isEmpty {
                    Button {
                        MacSystemActions.copyToPasteboard(appState.portfolio.account)
                        appState.showToast("已复制主钱包地址")
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "wallet.pass")
                                .font(.system(size: 10.5))
                            Text(AlertTextParser.abbreviate(appState.portfolio.account, head: 6, tail: 4))
                                .font(.system(size: 11, design: .monospaced))
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color.primary.opacity(0.06), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .help(appState.portfolio.account)
                }

                Button {
                    Task { await appState.refreshPortfolio(discoverHoldings: true) }
                } label: {
                    if appState.isLoadingPortfolio {
                        ProgressView().controlSize(.small)
                    } else {
                        Label("刷新", systemImage: "arrow.clockwise")
                            .font(.system(size: 11.5))
                    }
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(appState.isLoadingPortfolio)
                .help("刷新钱包代币余额")
            }

            HStack(spacing: 8) {
                if !availableChainIds.isEmpty {
                    Menu {
                        Button {
                            chainFilterId = nil
                        } label: {
                            HStack {
                                Text("全部链")
                                if chainFilterId == nil { Image(systemName: "checkmark") }
                            }
                        }
                        Divider()
                        ForEach(availableChainIds, id: \.self) { cid in
                            Button {
                                chainFilterId = cid
                            } label: {
                                HStack {
                                    Text(appState.config.trade.chainDisplayName(chainId: cid))
                                    if chainFilterId == cid { Image(systemName: "checkmark") }
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "line.3.horizontal.decrease.circle")
                                .font(.system(size: 11))
                            Text(chainFilterId.map { appState.config.trade.chainDisplayName(chainId: $0) } ?? "全部链")
                                .font(.system(size: 11.5, weight: .medium))
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 7))
                    }
                    .menuStyle(.borderlessButton)
                    .fixedSize()
                }

                if subTab == .holdings {
                    Text("≥ $0.10")
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(.secondary)
                        .fixedSize()

                    Toggle(unpricedCount > 0 ? "未估值 (\(unpricedCount))" : "未估值", isOn: $showUnpricedHoldings)
                        .toggleStyle(.checkbox)
                        .font(.system(size: 11.5))
                        .help("显示没有可靠美元报价的持仓和手动关注的未估值代币；仍隐藏低于 $0.10 的代币")

                    Spacer()

                    Button {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            showAddWatchBar.toggle()
                            watchError = ""
                        }
                    } label: {
                        Label(showAddWatchBar ? "收起" : "添加持仓", systemImage: showAddWatchBar ? "chevron.up" : "plus.circle")
                            .font(.system(size: 11.5, weight: .medium))
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 5) {
                            ForEach(OrderStatusFilter.allCases) { f in
                                let active = orderFilter == f
                                Button {
                                    orderFilter = f
                                } label: {
                                    Text(f.label)
                                        .font(.system(size: 11, weight: active ? .semibold : .medium))
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 3)
                                        .background(active ? Color.accentColor.opacity(0.18) : Color.primary.opacity(0.05), in: Capsule())
                                        .foregroundStyle(active ? Color.accentColor : .secondary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    Spacer()
                }
            }

            if subTab == .holdings {
                walletCoverageRow
                if showAddWatchBar { addWatchBarView }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    @ViewBuilder
    private var walletCoverageRow: some View {
        let coverage = appState.portfolio.walletCoverage
        if let updated = appState.walletRefreshDate {
            let incomplete = coverage.filter { !$0.isComplete }
            HStack(spacing: 8) {
                Label(updated.formatted(date: .omitted, time: .shortened), systemImage: "clock")
                    .help("最近一次钱包持仓扫描")
                Spacer()
                if !coverage.isEmpty {
                    Button {
                        showWalletCoverage.toggle()
                    } label: {
                        Label(incomplete.isEmpty ? "已扫描 \(coverage.count) 条链" : "\(incomplete.count) 条链未查全",
                              systemImage: incomplete.isEmpty ? "checkmark.circle" : "exclamationmark.triangle")
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(incomplete.isEmpty ? Color.secondary : Color.orange)
                    .popover(isPresented: $showWalletCoverage, arrowEdge: .bottom) {
                        ScrollView {
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(coverage) { item in
                                    HStack {
                                        Text(appState.config.trade.chainDisplayName(chainId: item.chainId))
                                        Spacer()
                                        Text(item.isComplete ? item.source : item.status == "unsupported" ? "无资产索引" :
                                            item.status == "partial" ? "只读到部分资产" : "暂未查到")
                                            .foregroundStyle(item.isComplete ? Color.secondary : Color.orange)
                                    }
                                }
                            }
                            .padding(12)
                        }
                        .frame(width: 250, height: min(300, CGFloat(coverage.count * 24 + 24)))
                    }
                }
            }
            .font(.system(size: 10.5))
            .foregroundStyle(.secondary)
        }
    }

    private var addWatchBarView: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 6) {
                Picker("", selection: $watchChainId) {
                    ForEach(evmChainChoices, id: \.id) { c in
                        Text(c.name).tag(c.id)
                    }
                }
                .labelsHidden()
                .frame(width: 105)

                TextField("粘贴代币 CA 或 Mint", text: $watchTokenInput)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5, design: .monospaced))

                TextField("备注（可选）", text: $watchNoteInput)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5))
                    .frame(width: 96)

                Button("加入") {
                    let ca = watchTokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard TradeManualInput.validToken(ca, chainId: watchChainId) else {
                        watchError = "请输入有效的代币合约地址或 Mint"
                        return
                    }
                    appState.addWatchedHolding(chainId: watchChainId, token: ca, note: watchNoteInput)
                    showUnpricedHoldings = true
                    watchTokenInput = ""
                    watchNoteInput = ""
                    watchError = ""
                    showAddWatchBar = false
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
            if !watchError.isEmpty {
                Text(watchError)
                    .font(.system(size: 11))
                    .foregroundStyle(.red)
            }
        }
        .padding(8)
        .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 9))
    }

    // MARK: - Holdings List

    private var holdingsListView: some View {
        Group {
            if filteredHoldings.isEmpty && watchedOnlyItems.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "tray")
                        .font(.system(size: 28))
                        .foregroundStyle(.secondary)
                    Text(appState.isLoadingPortfolio ? "正在查询余额和估值…" : "当前没有估值 ≥ $0.10 的持仓")
                        .font(.system(size: 14, weight: .semibold))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(24)
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(filteredHoldings) { holding in
                            HoldingRowCard(
                                holding: holding,
                                chainName: appState.config.trade.chainDisplayName(chainId: holding.chainId),
                                valuationText: valuationHints[holding.id],
                                onQueryValuation: {
                                    valuationHints[holding.id] = "查询中…"
                                    Task { valuationHints[holding.id] = await appState.holdingQuote(chainId: holding.chainId, token: holding.token) }
                                },
                                onCopyToken: {
                                    MacSystemActions.copyToPasteboard(holding.token)
                                    appState.showToast("已复制代币 CA")
                                },
                                onSellOuter: {
                                    appState.openTradeDesk(chainId: holding.chainId, route: .outerDex, side: .sell, token: holding.token)
                                },
                                onSellInner: holding.lastSourceTxHash.isEmpty ? nil : {
                                    appState.openTradeDesk(chainId: holding.chainId, route: .innerCurve, side: .sell, token: holding.token, txHash: holding.lastSourceTxHash)
                                },
                                onBuyMore: {
                                    let route: TradeRouteMode = holding.lastRoute == "inner" && !holding.lastSourceTxHash.isEmpty ? .innerCurve : .outerDex
                                    appState.openTradeDesk(chainId: holding.chainId, route: route, side: .buy, token: holding.token, txHash: holding.lastSourceTxHash)
                                }
                            )
                        }

                        if !watchedOnlyItems.isEmpty {
                            HStack {
                                Text("手动关注的持仓（外部脚本 / 自选）")
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                            }
                            .padding(.top, filteredHoldings.isEmpty ? 0 : 6)

                            ForEach(watchedOnlyItems) { item in
                                WatchedHoldingRowCard(
                                    item: item,
                                    chainName: appState.config.trade.chainDisplayName(chainId: item.chainId),
                                    balanceText: watchedBalances[item.id],
                                    valuationText: valuationHints[item.id],
                                    onQueryValuation: {
                                        valuationHints[item.id] = "查询中…"
                                        Task { valuationHints[item.id] = await appState.holdingQuote(chainId: item.chainId, token: item.token) }
                                    },
                                    onCopyToken: {
                                        MacSystemActions.copyToPasteboard(item.token)
                                        appState.showToast("已复制代币 CA")
                                    },
                                    onSellOuter: {
                                        appState.openTradeDesk(chainId: item.chainId, route: .outerDex, side: .sell, token: item.token)
                                    },
                                    onBuyMore: {
                                        appState.openTradeDesk(chainId: item.chainId, route: .outerDex, side: .buy, token: item.token)
                                    },
                                    onRemove: {
                                        appState.removeWatchedHolding(chainId: item.chainId, token: item.token)
                                    }
                                )
                                .task(id: item.id) {
                                    let chain = TradeChain.from(chainId: item.chainId) ?? .custom
                                    watchedBalances[item.id] = await appState.walletBalance(chain: chain, chainId: item.chainId, paymentToken: item.token, paymentSymbol: AlertTextParser.abbreviate(item.token))
                                }
                            }
                        }
                    }
                    .padding(14)
                }
            }
        }
    }

    // MARK: - Orders List

    private var ordersListView: some View {
        Group {
            if filteredOrders.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "clock.arrow.circlepath")
                        .font(.system(size: 28))
                        .foregroundStyle(.secondary)
                    Text("暂无匹配的交易记录")
                        .font(.system(size: 14, weight: .semibold))
                    Text("所有本地广播的买入、卖出、授权与取消记录都会按时间倒序汇总在这里。")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: 300)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(24)
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(filteredOrders) { order in
                            OrderRowCard(
                                order: order,
                                chainName: appState.config.trade.chainDisplayName(chainId: order.chainId),
                                isBusy: busyTxHash == order.txHash,
                                onRefreshReceipt: {
                                    runRefreshReceipt(chainId: order.chainId, txHash: order.txHash)
                                },
                                onSpeedUp: {
                                    runSpeedUp(chainId: order.chainId, txHash: order.txHash)
                                },
                                onCancel: {
                                    pendingCancelTarget = order
                                },
                                onInspectUnresolved: {
                                    runInspectUnresolved(chainId: order.chainId, txHash: order.txHash)
                                },
                                onOpenInDesk: order.token.isEmpty ? nil : {
                                    appState.openTradeDesk(chainId: order.chainId, route: .outerDex, side: .sell, token: order.token)
                                },
                                onCopyHash: {
                                    MacSystemActions.copyToPasteboard(order.txHash)
                                    appState.showToast("已复制 TxHash")
                                }
                            )
                        }
                    }
                    .padding(14)
                }
            }
        }
    }

    // MARK: - Actions

    private func runRefreshReceipt(chainId: Int, txHash: String) {
        busyTxHash = txHash
        Task {
            let result = await appState.tradeStatus(chainId: chainId, txHash: txHash, settings: appState.config.trade)
            await appState.refreshPortfolio()
            busyTxHash = nil
            if let result {
                switch result {
                case .confirmed: appState.showToast("交易已上链确认")
                case .submitted: appState.showToast("交易仍在内存池等待打包")
                case .failed(let reason): appState.showToast(reason)
                default: appState.showToast("回执状态已刷新")
                }
            } else {
                appState.showToast("状态已同步")
            }
        }
    }

    private func runSpeedUp(chainId: Int, txHash: String) {
        busyTxHash = txHash
        Task {
            _ = await appState.speedUpTransaction(chainId: chainId, txHash: txHash, gasBumpBps: 13000)
            busyTxHash = nil
        }
    }

    private func runCancel(chainId: Int, txHash: String) {
        busyTxHash = txHash
        Task {
            _ = await appState.cancelTransaction(chainId: chainId, txHash: txHash, gasBumpBps: 13500)
            busyTxHash = nil
        }
    }

    private func runInspectUnresolved(chainId: Int, txHash: String) {
        busyTxHash = txHash
        Task {
            let inspection = await appState.inspectUnresolved(chainId: chainId, hash: txHash)
            busyTxHash = nil
            inspectionTarget = (chainId: chainId, txHash: txHash, result: inspection)
        }
    }
}

private struct HoldingRowCard: View {
    let holding: PortfolioHolding
    let chainName: String
    let valuationText: String?
    let onQueryValuation: () -> Void
    let onCopyToken: () -> Void
    let onSellOuter: () -> Void
    let onSellInner: (() -> Void)?
    let onBuyMore: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(holding.symbol.isEmpty ? AlertTextParser.abbreviate(holding.token, head: 6, tail: 4) : holding.symbol)
                            .font(.system(size: 14, weight: .bold))
                        Text(chainName)
                            .font(.system(size: 10.5, weight: .semibold))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.accentColor.opacity(0.14), in: Capsule())
                            .foregroundStyle(Color.accentColor)
                        if holding.pendingCount > 0 {
                            Text("\(holding.pendingCount) 待确认")
                                .font(.system(size: 10.5, weight: .semibold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.orange.opacity(0.16), in: Capsule())
                                .foregroundStyle(.orange)
                        }
                    }

                    Button(action: onCopyToken) {
                        HStack(spacing: 4) {
                            Text(AlertTextParser.abbreviate(holding.token, head: 10, tail: 8))
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(.secondary)
                            Image(systemName: "doc.on.doc")
                                .font(.system(size: 9.5))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                    .help(holding.token)
                }

                Spacer()

                VStack(alignment: .trailing, spacing: 2) {
                    if let estimate = holding.estimatedUSDDisplay {
                        Text("≈ \(estimate)")
                            .font(.system(size: 13.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.primary)
                            .lineLimit(1)
                            .help("参考市值 · \(holding.priceSource)")
                    } else {
                        Text("未估值").font(.system(size: 11.5)).foregroundStyle(.secondary)
                    }
                    if let balance = holding.balance {
                        Text(formatBalance(balance))
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .help(balance)
                    } else if let raw = holding.balanceRaw {
                        Text("\(raw) 原始单位").font(.system(size: 11, design: .monospaced)).lineLimit(1)
                    } else {
                        Text(holding.balanceError == "CHAIN_NOT_CONFIGURED" ? "链未配置 RPC" : "余额查询失败")
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                    }
                    if let sellable = holding.sellableBalance, holding.sellableRaw != holding.balanceRaw {
                        Text("可卖 \(formatBalance(sellable))").font(.system(size: 10.5)).foregroundStyle(.secondary)
                    }
                    if holding.inventoryStale || holding.priceStale || holding.risky {
                        Text(holding.risky ? "索引标记风险" : holding.inventoryStale ? "上次余额" : "上次价格")
                            .font(.system(size: 10.5)).foregroundStyle(.orange)
                    }
                    if let valuationText {
                        Text(valuationText)
                            .font(.system(size: 10.5))
                            .foregroundStyle(.orange)
                    }
                    Text(holding.buyCount == 0 && holding.sellCount == 0 && !holding.inventorySource.isEmpty ?
                        holding.inventorySource : "买 \(holding.buyCount) · 卖 \(holding.sellCount)")
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                }
            }

            HStack(spacing: 8) {
                Button {
                    onSellOuter()
                } label: {
                    Label("外盘卖出", systemImage: "arrow.down.right.circle")
                        .font(.system(size: 11.5, weight: .semibold))
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.90, green: 0.36, blue: 0.22))
                .controlSize(.small)
                .disabled(!holding.canSellFromWallet)

                if let onSellInner {
                    Button {
                        onSellInner()
                    } label: {
                        Text("内盘卖出")
                            .font(.system(size: 11.5, weight: .medium))
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .disabled(!holding.canSellFromWallet)
                }

                Button {
                    onBuyMore()
                } label: {
                    Text("加仓买入")
                        .font(.system(size: 11.5, weight: .medium))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                if holding.hasPositiveBalance && holding.canSellFromWallet {
                    Button("查卖出报价", action: onQueryValuation)
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                }

                Spacer()

                if !holding.lastActivityAt.isEmpty {
                    Text(shortIsoTime(holding.lastActivityAt))
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(12)
        .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(holding.hasPositiveBalance ? Color.green.opacity(0.24) : Color.primary.opacity(0.08), lineWidth: 1)
        )
    }

    private func formatBalance(_ raw: String) -> String {
        guard let dot = raw.firstIndex(of: ".") else { return raw }
        if raw[..<dot] == "0", let first = raw[raw.index(after: dot)...].firstIndex(where: { $0 != "0" }),
           raw.distance(from: dot, to: first) > 6 {
            let end = raw.index(first, offsetBy: 5, limitedBy: raw.endIndex) ?? raw.endIndex
            return String(raw[..<end])
        }
        let fracEnd = raw.index(dot, offsetBy: min(7, raw.distance(from: dot, to: raw.endIndex)))
        return String(raw[..<fracEnd])
    }
}

private struct WatchedHoldingRowCard: View {
    let item: WatchedTokenItem
    let chainName: String
    let balanceText: String?
    let valuationText: String?
    let onQueryValuation: () -> Void
    let onCopyToken: () -> Void
    let onSellOuter: () -> Void
    let onBuyMore: () -> Void
    let onRemove: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text(item.note.isEmpty ? AlertTextParser.abbreviate(item.token, head: 6, tail: 4) : item.note)
                    .font(.system(size: 13.5, weight: .bold))
                Text(chainName)
                    .font(.system(size: 10.5, weight: .semibold))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.accentColor.opacity(0.14), in: Capsule())
                    .foregroundStyle(Color.accentColor)
                Text("手动关注")
                    .font(.system(size: 10, weight: .medium))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.primary.opacity(0.07), in: Capsule())
                    .foregroundStyle(.secondary)
                Spacer()
                Button(action: onRemove) {
                    Image(systemName: "xmark")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .help("移出自选持仓")
            }

            Button(action: onCopyToken) {
                HStack(spacing: 4) {
                    Text(item.token)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 9.5))
                        .foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)
            Text(balanceText ?? "余额查询中…").font(.system(size: 10.5)).foregroundStyle(.secondary)

            HStack(spacing: 8) {
                Button {
                    onSellOuter()
                } label: {
                    Label("外盘卖出", systemImage: "arrow.down.right.circle")
                        .font(.system(size: 11.5, weight: .semibold))
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.90, green: 0.36, blue: 0.22))
                .controlSize(.small)

                Button("加仓买入", action: onBuyMore)
                    .buttonStyle(.bordered)
                    .controlSize(.small)

                Spacer()

                Button("查估值", action: onQueryValuation)
                    .buttonStyle(.bordered).controlSize(.small)
            }
            if let valuationText { Text(valuationText).font(.system(size: 10.5)).foregroundStyle(.secondary) }
        }
        .padding(11)
        .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(Color.primary.opacity(0.09), lineWidth: 1)
        )
    }
}

private struct OrderRowCard: View {
    let order: PortfolioOrder
    let chainName: String
    let isBusy: Bool
    let onRefreshReceipt: () -> Void
    let onSpeedUp: () -> Void
    let onCancel: () -> Void
    let onInspectUnresolved: () -> Void
    let onOpenInDesk: (() -> Void)?
    let onCopyHash: () -> Void

    private var statusColor: Color {
        switch order.status {
        case "confirmed": return Color(red: 0.16, green: 0.72, blue: 0.38)
        case "pending": return .orange
        case "signed", "broadcast_unknown", "reverted": return .red
        default: return .secondary
        }
    }

    private var kindColor: Color {
        switch order.kind {
        case "buy": return Color(red: 0.14, green: 0.68, blue: 0.38)
        case "sell": return Color(red: 0.90, green: 0.36, blue: 0.22)
        case "approval": return .blue
        case "cancel": return .purple
        default: return .secondary
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text(order.kindLabel)
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(kindColor)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(kindColor.opacity(0.14), in: Capsule())

                Text(order.statusLabel)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(statusColor)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(statusColor.opacity(0.14), in: Capsule())

                Text(order.chainId == TradeChain.solanaTradeId ? chainName : "\(chainName) · #\(order.nonce)")
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(.secondary)

                Spacer()

                if !order.createdAt.isEmpty {
                    Text(shortIsoTime(order.createdAt))
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                }
            }

            HStack(spacing: 10) {
                if !order.amount.isEmpty && order.kind != "cancel" {
                    Text("数量 \(order.amount)")
                        .font(.system(size: 12, weight: .semibold, design: .monospaced))
                }
                if !order.token.isEmpty {
                    Text("CA \(AlertTextParser.abbreviate(order.token, head: 8, tail: 6))")
                        .font(.system(size: 11.5, design: .monospaced))
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button(action: onCopyHash) {
                    HStack(spacing: 3) {
                        Text(AlertTextParser.abbreviate(order.txHash, head: 8, tail: 6))
                            .font(.system(size: 11, design: .monospaced))
                        Image(systemName: "doc.on.doc")
                            .font(.system(size: 9))
                    }
                    .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .help(order.txHash)
            }

            HStack(spacing: 6) {
                Button("查回执", action: onRefreshReceipt)
                    .buttonStyle(.bordered)
                    .controlSize(.mini)
                    .disabled(isBusy)

                if order.canSpeedUpOrCancel {
                    Button("提 Gas 加速", action: onSpeedUp)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        .disabled(isBusy)

                    Button("取消交易", action: onCancel)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        .tint(.red)
                        .disabled(isBusy)
                }

                if order.isUnresolved && order.chainId != TradeChain.solanaTradeId {
                    Button("解除阻塞", action: onInspectUnresolved)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        .tint(.orange)
                        .disabled(isBusy)
                }

                if let onOpenInDesk, order.status == "confirmed", order.kind == "buy" {
                    Button("去卖出", action: onOpenInDesk)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                }

                Spacer()

                if !order.explorerUrl.isEmpty {
                    Button {
                        _ = MacSystemActions.openUrl(order.explorerUrl)
                    } label: {
                        Image(systemName: "arrow.up.right.square")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.mini)
                    .help("在区块浏览器中查看")
                }
            }
        }
        .padding(11)
        .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(order.isUnresolved ? Color.orange.opacity(0.35) : Color.primary.opacity(0.08), lineWidth: 1)
        )
    }
}

private func shortIsoTime(_ iso: String) -> String {
    let parser = ISO8601DateFormatter()
    parser.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    let date = parser.date(from: iso) ?? ISO8601DateFormatter().date(from: iso)
    guard let date else { return String(iso.prefix(16)) }
    let fmt = DateFormatter()
    fmt.dateFormat = "MM-dd HH:mm:ss"
    return fmt.string(from: date)
}
