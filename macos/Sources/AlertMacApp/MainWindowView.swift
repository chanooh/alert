import AlertCore
import SwiftUI

struct MainWindowView: View {
    @ObservedObject var appState: AppState
    @FocusState private var searchFocused: Bool
    @State private var showMutePopover = false
    @State private var showBatchDeleteConfirm = false
    @State private var pendingCleanupPreset: CleanupPreset?

    var body: some View {
        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                if appState.isEffectivelySilent {
                    MutedBannerView(appState: appState)
                }

                if !appState.isConfigured {
                    UnconfiguredBannerView {
                        appState.showSettingsSheet = true
                    }
                }

                if appState.activeWorkspace == .alerts {
                    NavigationSplitView {
                        InboxSidebarView(
                            appState: appState,
                            searchFocused: $searchFocused,
                            showBatchDeleteConfirm: $showBatchDeleteConfirm
                        )
                        .navigationSplitViewColumnWidth(min: 330, ideal: 390, max: 520)
                    } detail: {
                        if let selected = appState.selectedAlert {
                            DetailView(appState: appState, item: selected)
                        } else {
                            EmptyDetailView(isConfigured: appState.isConfigured) {
                                appState.showSettingsSheet = true
                            }
                        }
                    }
                } else {
                    TradeDeskView(appState: appState)
                }
            }

            if let toast = appState.toast {
                ToastOverlayView(toast: toast) { items in
                    appState.undoDelete(items)
                }
                .padding(.bottom, 18)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: appState.toast?.id)
        .toolbar {
            ToolbarItem(placement: .navigation) {
                ConnectionStatusPill(status: appState.mqttStatus)
            }

            ToolbarItem(placement: .principal) {
                HStack(spacing: 4) {
                    ForEach(MainWorkspaceTab.allCases) { tab in
                        let active = appState.activeWorkspace == tab
                        Button {
                            appState.activeWorkspace = tab
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: tab.systemImage)
                                    .font(.system(size: 11.5, weight: .semibold))
                                Text(tab.label)
                                    .font(.system(size: 12, weight: active ? .bold : .medium))
                                if tab == .alerts && appState.unreadCount > 0 {
                                    Text("\(min(appState.unreadCount, 99))")
                                        .font(.system(size: 10, weight: .bold))
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(active ? Color.accentColor : Color.secondary.opacity(0.25), in: Capsule())
                                        .foregroundStyle(active ? .white : .primary)
                                }
                                if tab == .tradeDesk && !appState.portfolio.blocked.isEmpty {
                                    Circle()
                                        .fill(Color.red)
                                        .frame(width: 7, height: 7)
                                }
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 5)
                            .background(
                                active ? Color.accentColor.opacity(0.18) : Color.clear,
                                in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                            )
                            .foregroundStyle(active ? Color.accentColor : .secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(3)
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            ToolbarItemGroup(placement: .primaryAction) {
                if appState.unreadCount > 0 {
                    Text("\(appState.unreadCount) 未读")
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                }

                Button {
                    showMutePopover.toggle()
                } label: {
                    Label(
                        appState.isEffectivelySilent ? "已静音" : "通知中",
                        systemImage: appState.isEffectivelySilent ? "bell.slash.fill" : "bell.fill"
                    )
                }
                .foregroundStyle(appState.isEffectivelySilent ? Color.purple : Color.primary)
                .popover(isPresented: $showMutePopover, arrowEdge: .bottom) {
                    MutePopoverView(appState: appState) {
                        showMutePopover = false
                    }
                }

                Menu {
                    Button {
                        appState.markAllRead()
                    } label: {
                        Label("全部标为已读", systemImage: "checkmark.circle")
                    }
                    .disabled(appState.unreadCount == 0)

                    Button {
                        appState.selectionMode.toggle()
                        appState.selectedIds.removeAll()
                    } label: {
                        Label(appState.selectionMode ? "退出多选" : "多选批量删除", systemImage: "checklist")
                    }
                    .disabled(appState.filteredHistory.isEmpty)

                    Button {
                        appState.showCleanupSheet = true
                    } label: {
                        Label("快捷清理历史…", systemImage: "trash.slash")
                    }
                    .disabled(appState.history.isEmpty)

                    Divider()

                    Button {
                        appState.reconnectMqtt()
                    } label: {
                        Label("重新连接 MQTT", systemImage: "arrow.clockwise")
                    }
                    .disabled(!appState.isConfigured)
                } label: {
                    Label("更多", systemImage: "ellipsis.circle")
                }

                Button {
                    appState.openConnectionSettings()
                } label: {
                    Label("设置", systemImage: "gearshape")
                }
            }
        }
        .sheet(isPresented: $appState.showSettingsSheet) {
            SettingsSheetView(appState: appState)
        }
        .sheet(isPresented: $appState.showCleanupSheet) {
            CleanupSheetView(appState: appState) { preset in
                pendingCleanupPreset = preset
            }
        }
        .alert("删除已选中的 \(appState.selectedIds.count) 条通知？", isPresented: $showBatchDeleteConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认删除", role: .destructive) {
                appState.deleteSelected()
            }
        } message: {
            Text("删除后可在底部提示栏立即撤销恢复。")
        }
        .alert(
            pendingCleanupPreset.map { "确认\($0.title)？" } ?? "",
            isPresented: Binding(
                get: { pendingCleanupPreset != nil },
                set: { if !$0 { pendingCleanupPreset = nil } }
            )
        ) {
            Button("取消", role: .cancel) { pendingCleanupPreset = nil }
            Button("确认清理", role: .destructive) {
                if let preset = pendingCleanupPreset {
                    appState.cleanup(preset: preset)
                }
                pendingCleanupPreset = nil
            }
        } message: {
            if let preset = pendingCleanupPreset {
                Text("将清理 \(appState.countForCleanup(preset)) 条 Mac 本地记录。清理后可在底部提示栏立即撤销。")
            }
        }
    }
}

private struct InboxSidebarView: View {
    @ObservedObject var appState: AppState
    var searchFocused: FocusState<Bool>.Binding
    @Binding var showBatchDeleteConfirm: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)
                    .font(.system(size: 13))
                TextField("搜索标题、项目名或地址…", text: $appState.searchQuery)
                    .textFieldStyle(.plain)
                    .font(.system(size: 13))
                    .focused(searchFocused)
                if !appState.searchQuery.isEmpty {
                    Button {
                        appState.searchQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .stroke(Color.primary.opacity(0.08), lineWidth: 1)
            )
            .padding(.horizontal, 12)
            .padding(.top, 10)
            .padding(.bottom, 8)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(InboxFilter.allCases) { filter in
                        let count = appState.countForFilter(filter)
                        let active = appState.selectedFilter == filter
                        Button {
                            appState.selectedFilter = filter
                        } label: {
                            Text(count > 0 ? "\(filter.label) \(count)" : filter.label)
                                .font(.system(size: 11.5, weight: active ? .semibold : .medium))
                                .foregroundStyle(active ? Color.accentColor : Color.secondary)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(
                                    active ? Color.accentColor.opacity(0.16) : Color(nsColor: .controlBackgroundColor),
                                    in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        .stroke(active ? Color.accentColor.opacity(0.6) : Color.primary.opacity(0.08), lineWidth: 1)
                                )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 6)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(InboxCategoryFilter.allCases) { category in
                        let active = appState.selectedCategoryFilter == category
                        let isCustomActive = active && category != .all
                        Button {
                            appState.selectedCategoryFilter = (active && category != .all) ? .all : category
                        } label: {
                            HStack(spacing: 4) {
                                if category == .hideOuter {
                                    Image(systemName: active ? "eye.slash.fill" : "eye.slash")
                                        .font(.system(size: 10, weight: .semibold))
                                }
                                Text(category.label)
                                    .font(.system(size: 11, weight: active ? .semibold : .medium))
                            }
                            .foregroundStyle(isCustomActive ? Color.orange : (active ? Color.accentColor : Color.secondary))
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3.5)
                            .background(
                                isCustomActive ? Color.orange.opacity(0.16) : (active ? Color.accentColor.opacity(0.14) : Color(nsColor: .controlBackgroundColor)),
                                in: RoundedRectangle(cornerRadius: 7, style: .continuous)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                    .stroke(isCustomActive ? Color.orange.opacity(0.6) : (active ? Color.accentColor.opacity(0.5) : Color.primary.opacity(0.08)), lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 8)
            }

            if appState.selectionMode {
                HStack {
                    Button("取消") {
                        appState.selectionMode = false
                        appState.selectedIds.removeAll()
                    }
                    .buttonStyle(.borderless)
                    .font(.system(size: 12))

                    Button(allVisibleSelected ? "取消全选" : "全选") {
                        let visibleIds = Set(appState.filteredHistory.map(\.id))
                        if allVisibleSelected {
                            appState.selectedIds.removeAll()
                        } else {
                            appState.selectedIds = visibleIds
                        }
                    }
                    .buttonStyle(.borderless)
                    .font(.system(size: 12))

                    Spacer()

                    Button(role: .destructive) {
                        showBatchDeleteConfirm = true
                    } label: {
                        Text("删除 (\(appState.selectedIds.count))")
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.red)
                    .controlSize(.small)
                    .disabled(appState.selectedIds.isEmpty)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(Color(nsColor: .controlBackgroundColor))
            }

            Divider()

            let entries = appState.foldedFilteredHistory
            if entries.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: appState.history.isEmpty ? "bell.slash" : "magnifyingglass")
                        .font(.system(size: 28))
                        .foregroundStyle(.secondary)
                    Text(appState.history.isEmpty ? "暂无通知" : "没有匹配的告警")
                        .font(.system(size: 14, weight: .semibold))
                    Text(appState.history.isEmpty ? "收到推送后会实时出现在这里" : "试试切换筛选条件或清空搜索词")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                    if !appState.history.isEmpty {
                        Button("重置筛选") {
                            appState.selectedFilter = .all
                            appState.selectedCategoryFilter = .all
                            appState.searchQuery = ""
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        .padding(.top, 4)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(24)
            } else {
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(entries) { entry in
                            let groupIds = Set(entry.groupedItems.map(\.id))
                            let selectedInGroup = appState.selectedAlertId.map { groupIds.contains($0) } ?? false
                            let allChecked = !groupIds.isEmpty && groupIds.isSubset(of: appState.selectedIds)
                            let baseDigest = AlertSummaryDigest.parse(entry.primary, customChains: appState.config.trade.customChains)
                            let rowDigest = appState.enrichment(for: baseDigest).map { baseDigest.merged(with: $0) } ?? baseDigest
                            AlertRowCard(
                                entry: entry,
                                digest: rowDigest,
                                nowMillis: appState.nowMillis,
                                isSelected: selectedInGroup,
                                selectionMode: appState.selectionMode,
                                isChecked: allChecked
                            ) {
                                if appState.selectionMode {
                                    if allChecked {
                                        appState.selectedIds.subtract(groupIds)
                                    } else {
                                        appState.selectedIds.formUnion(groupIds)
                                    }
                                } else {
                                    appState.selectFoldedEntry(entry)
                                }
                            }
                        }
                    }
                    .padding(10)
                }
            }
        }
    }

    private var allVisibleSelected: Bool {
        let visible = Set(appState.filteredHistory.map(\.id))
        return !visible.isEmpty && visible.isSubset(of: appState.selectedIds)
    }
}

private struct AlertRowCard: View {
    let entry: InboxDisplayEntry
    let digest: AlertSummaryDigest
    let nowMillis: Int64
    let isSelected: Bool
    let selectionMode: Bool
    let isChecked: Bool
    let onTap: () -> Void

    private var item: AlertHistoryItem { entry.primary }

    private var entities: [ExtractedEntity] {
        AlertTextParser.extractEntities(from: item.message)
    }

    private var actionBadgeColor: Color {
        switch digest.actionKind {
        case .outerBuy: return Color(red: 0.14, green: 0.72, blue: 0.40)
        case .outerSell, .innerSell: return Color(red: 0.92, green: 0.36, blue: 0.24)
        case .outerSwap: return Color(red: 0.22, green: 0.58, blue: 0.96)
        case .launchBuy, .innerBuy, .curveCandidate: return .orange
        case .bridge: return .purple
        case .ido: return Color(red: 0.20, green: 0.62, blue: 0.96)
        case .paidCluster: return .red
        case .batchGas: return Color(red: 0.92, green: 0.48, blue: 0.12)
        case .mint, .mintAssisted: return .teal
        default: return .secondary
        }
    }

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottom) {
                if entry.isFolded {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(Color(nsColor: .controlBackgroundColor).opacity(0.45))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(Color.primary.opacity(0.08), lineWidth: 1)
                        )
                        .padding(.horizontal, 8)
                        .offset(y: 4)
                }

                HStack(spacing: 0) {
                    Rectangle()
                        .fill(digest.isWalletMonitorAlert ? actionBadgeColor : item.level.style.accent)
                        .frame(width: 4)

                    if selectionMode {
                        Image(systemName: isChecked ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(isChecked ? Color.accentColor : Color.secondary)
                            .font(.system(size: 16))
                            .padding(.leading, 10)
                    }

                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 5) {
                            if digest.isWalletMonitorAlert && digest.actionKind != .generic {
                                Text(digest.actionKind.label)
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 6.5)
                                    .padding(.vertical, 2)
                                    .background(actionBadgeColor, in: Capsule())
                                if !digest.chainDisplayName.isEmpty {
                                    Text(digest.chainDisplayName)
                                        .font(.system(size: 10.5, weight: .semibold))
                                        .foregroundStyle(Color.accentColor)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                                }
                            } else {
                                LevelBadgeView(level: item.level, compact: true)
                            }
                            if entry.isFolded {
                                HStack(spacing: 3) {
                                    if entry.hasUnread {
                                        Circle()
                                            .fill(Color.red)
                                            .frame(width: 6, height: 6)
                                    }
                                    Text("×\(entry.count)")
                                        .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                                }
                                .foregroundStyle(entry.hasUnread ? .red : .secondary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background((entry.hasUnread ? Color.red : Color.primary).opacity(0.13), in: Capsule())
                                .help("同钱包同合约已折叠 \(entry.count) 次 Mint" + (entry.unreadCount > 0 ? "（\(entry.unreadCount) 条未读）" : ""))
                            } else if !item.read {
                                Circle()
                                    .fill(item.level.style.accent)
                                    .frame(width: 7, height: 7)
                            }
                            Spacer()
                            Text(AlertTextParser.formatRelativeTime(item.createdAt, nowMillis: nowMillis))
                                .font(.system(size: 11))
                                .foregroundStyle(.secondary)
                        }

                    if digest.isWalletMonitorAlert {
                        if !digest.groups.isEmpty {
                            HStack(spacing: 4) {
                                Image(systemName: "person.2.fill")
                                    .font(.system(size: 9.5))
                                    .foregroundStyle(actionBadgeColor)
                                Text(digest.groups.joined(separator: " · "))
                                    .font(.system(size: 13, weight: item.read ? .semibold : .bold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                        } else {
                            Text(item.title)
                                .font(.system(size: 13, weight: item.read ? .medium : .bold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                        }

                        HStack(spacing: 6) {
                            if let outLeg = digest.outLeg, let inLeg = digest.inLeg {
                                Text("\(outLeg.displayText) → \(inLeg.displayText)")
                                    .font(.system(size: 11.5, weight: .medium, design: .monospaced))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            } else if !digest.tokenSymbol.isEmpty || !digest.tokenName.isEmpty {
                                HStack(spacing: 4) {
                                    Text(digest.tokenDisplayLabel)
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(actionBadgeColor)
                                        .lineLimit(1)
                                    if digest.isNftMint && !digest.nftTokenId.isEmpty {
                                        Text("#\(digest.nftTokenId)")
                                            .font(.system(size: 10.5, design: .monospaced))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }
                            } else if !digest.tokenAddress.isEmpty {
                                Text("CA \(AlertTextParser.abbreviate(digest.tokenAddress, head: 6, tail: 4))")
                                    .font(.system(size: 11.5, design: .monospaced))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            } else {
                                Text(item.message)
                                    .font(.system(size: 11.5))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            if !digest.protocolLabel.isEmpty {
                                Spacer(minLength: 4)
                                Text(digest.protocolLabel)
                                    .font(.system(size: 10))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                    } else {
                        Text(item.title)
                            .font(.system(size: 13.5, weight: item.read ? .medium : .bold))
                            .foregroundStyle(.primary)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)

                        Text(item.message)
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)

                        if !entities.isEmpty {
                            HStack(spacing: 5) {
                                ForEach(entities.prefix(2)) { ent in
                                    HStack(spacing: 3) {
                                        Image(systemName: ent.kind == .url ? "link" : "number")
                                            .font(.system(size: 9))
                                            .foregroundStyle(Color.accentColor)
                                        Text(ent.displayLabel)
                                            .font(ent.kind.isMonospace ? .system(size: 10.5, design: .monospaced) : .system(size: 10.5))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 5))
                                }
                                if entities.count > 2 {
                                    Text("+\(entities.count - 2)")
                                        .font(.system(size: 10.5))
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.top, 1)
                        }
                    }
                }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 10)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(backgroundColor)
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(borderColor, lineWidth: isSelected ? 1.5 : 1)
                )
            }
            .padding(.bottom, entry.isFolded ? 4 : 0)
        }
        .buttonStyle(.plain)
    }

    private var backgroundColor: Color {
        if isSelected {
            return Color.accentColor.opacity(0.12)
        }
        if entry.hasUnread {
            return Color(nsColor: .controlBackgroundColor)
        }
        return Color(nsColor: .controlBackgroundColor).opacity(0.55)
    }

    private var borderColor: Color {
        if isSelected { return Color.accentColor.opacity(0.75) }
        return Color.primary.opacity(0.08)
    }
}

private struct ConnectionStatusPill: View {
    let status: MqttRuntimeStatus

    private var tint: Color {
        switch status.phase {
        case .subscribed: return Color(red: 0.20, green: 0.78, blue: 0.42)
        case .connecting, .reconnecting: return Color(red: 0.92, green: 0.68, blue: 0.12)
        case .error: return Color(red: 0.94, green: 0.30, blue: 0.30)
        case .unconfigured: return .secondary
        }
    }

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(tint)
                .frame(width: 8, height: 8)
            Text(status.shortLabel)
                .font(.system(size: 11.5, weight: .semibold))
                .foregroundStyle(tint)
                .lineLimit(1)
        }
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(tint.opacity(0.14), in: Capsule())
    }
}

private struct MutedBannerView: View {
    @ObservedObject var appState: AppState

    var body: some View {
        let label = appState.config.silentMode
            ? "持续静音中 · 仅静默记录历史"
            : "临时静音中 · 剩余 \(AlertTextParser.formatRemainingMute(appState.config.remainingMuteMillis(nowMillis: appState.nowMillis)))"
        HStack {
            Label(label, systemImage: "bell.slash.fill")
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(Color.purple)
            Spacer()
            Button("恢复通知") {
                appState.setMuteNormal()
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 7)
        .background(Color.purple.opacity(0.14))
    }
}

private struct UnconfiguredBannerView: View {
    let onOpenSettings: () -> Void

    var body: some View {
        HStack {
            Label("尚未配置 MQTT / Device ID / HMAC 密钥（只读镜像订阅，不发 ACK，不影响手机）", systemImage: "exclamationmark.triangle.fill")
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(.orange)
            Spacer()
            Button("去设置") {
                onOpenSettings()
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.small)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 7)
        .background(Color.orange.opacity(0.14))
    }
}

private struct EmptyDetailView: View {
    let isConfigured: Bool
    let onOpenSettings: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: "bolt.shield.fill")
                .font(.system(size: 40))
                .foregroundStyle(Color.accentColor.opacity(0.75))
            Text("选择左侧告警查看详情")
                .font(.system(size: 17, weight: .bold))
            Text("Mac 端只读订阅 MQTT 签名告警，绝不发送 ACK，不干扰手机兜底响铃。")
                .font(.system(size: 13))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 380)
            if !isConfigured {
                Button("立即配置连接") {
                    onOpenSettings()
                }
                .buttonStyle(.borderedProminent)
                .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(32)
    }
}

struct MutePopoverView: View {
    @ObservedObject var appState: AppState
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("通知静音控制")
                .font(.system(size: 14, weight: .bold))
            Text(
                appState.isEffectivelySilent
                    ? (appState.config.silentMode
                        ? "当前已开启持续静音"
                        : "当前临时静音 · 剩余 \(AlertTextParser.formatRemainingMute(appState.config.remainingMuteMillis(nowMillis: appState.nowMillis)))")
                    : "当前正常接收桌面通知"
            )
            .font(.system(size: 12))
            .foregroundStyle(.secondary)

            if appState.isEffectivelySilent {
                Button {
                    appState.setMuteNormal()
                    onClose()
                } label: {
                    Label("恢复正常通知", systemImage: "bell.fill")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
            }

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                ForEach([15, 30, 60, 120], id: \.self) { mins in
                    Button {
                        appState.setMuteTemporary(minutes: mins)
                        onClose()
                    } label: {
                        Text(mins >= 60 ? "静音 \(mins / 60) 小时" : "静音 \(mins) 分钟")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                }
            }

            Button {
                appState.setMutePermanent()
                onClose()
            } label: {
                Label("持续静音（手动恢复）", systemImage: "bell.slash")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
        }
        .padding(14)
        .frame(width: 260)
    }
}

private struct CleanupSheetView: View {
    @ObservedObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let onSelectPreset: (CleanupPreset) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("快捷清理本地历史")
                    .font(.system(size: 16, weight: .bold))
                Spacer()
                Button("关闭") { dismiss() }
            }

            Text("仅清理 Mac 本地存储的历史记录，不影响服务端与手机。")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)

            VStack(spacing: 8) {
                ForEach(CleanupPreset.allCases) { preset in
                    let count = appState.countForCleanup(preset)
                    Button {
                        dismiss()
                        onSelectPreset(preset)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.title)
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundStyle(.primary)
                                Text(preset.subtitle)
                                    .font(.system(size: 11.5))
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text("\(count) 条")
                                .font(.system(size: 12.5, weight: .bold))
                                .foregroundStyle(count > 0 ? Color.accentColor : Color.secondary)
                        }
                        .padding(12)
                        .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)
                    .disabled(count == 0)
                }
            }
        }
        .padding(20)
        .frame(width: 420)
    }
}

private struct ToastOverlayView: View {
    let toast: ToastBanner
    let onUndo: ([AlertHistoryItem]) -> Void

    var body: some View {
        HStack(spacing: 12) {
            Text(toast.message)
                .font(.system(size: 13, weight: .medium))
            if let undoItems = toast.undoItems, !undoItems.isEmpty {
                Button("撤销") {
                    onUndo(undoItems)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(.regularMaterial, in: Capsule())
        .overlay(Capsule().stroke(Color.primary.opacity(0.12), lineWidth: 1))
        .shadow(color: .black.opacity(0.22), radius: 12, y: 6)
    }
}
