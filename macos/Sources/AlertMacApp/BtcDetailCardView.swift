import AlertCore
import AppKit
import SwiftUI

struct BtcDetailCardView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem
    let digest: AlertSummaryDigest
    let onCopyText: (String, String) -> Void
    let onOpenUrl: (String) -> Void

    @State private var drillTxHash: String? = nil
    @State private var isLoading = false
    @State private var showUtxoFlow = false
    @State private var showRawOpReturn = false

    private let btcOrange = Color(red: 0.96, green: 0.58, blue: 0.14)
    private let greenTint = Color(red: 0.14, green: 0.72, blue: 0.40)

    private var activeTxHash: String {
        (drillTxHash ?? digest.txHash).trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private var inspection: BtcTxInspection? {
        appState.btcInspection(for: activeTxHash)
    }

    private var inspectError: String? {
        appState.btcInspectionErrors[activeTxHash]
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            headerBar

            if let info = inspection {
                headlineBanner(info)
                metricsGrid(info)
                if !info.alkanesSteps.isEmpty {
                    alkanesCallstackSection(info.alkanesSteps)
                }
                if let rs = info.runestone {
                    runestoneSection(rs)
                }
                if !info.inscriptions.isEmpty {
                    inscriptionsSection(info.inscriptions)
                }
                if let transferred = info.transferredAssets, !transferred.isEmpty {
                    transferredAssetsSection(transferred)
                }
                if !info.opReturns.isEmpty, info.alkanesSteps.isEmpty, info.runestone == nil {
                    opReturnSection(info.opReturns)
                }
                if let lineage = info.lineage {
                    lineageSection(lineage)
                }
                utxoFlowSection(info)
            } else if isLoading {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("正在本地多源 Esplora 深度解析（Alkanes / Runes / Ordinals / Commit-Reveal / UTXO）…")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            } else {
                fallbackSummary
            }

            explorerToolbar
        }
        .padding(15)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .stroke(btcOrange.opacity(0.32), lineWidth: 1.1)
        )
        .task(id: "\(item.id):\(activeTxHash)") {
            guard activeTxHash.count == 64 else { return }
            if appState.btcInspection(for: activeTxHash) == nil {
                isLoading = true
                await appState.loadBtcInspectionIfNeeded(txHash: activeTxHash, wallet: digest.payerWallet)
                isLoading = false
            }
        }
        .onChange(of: item.id) { _, _ in
            drillTxHash = nil
            showUtxoFlow = false
            showRawOpReturn = false
        }
    }

    // MARK: - Header

    private var headerBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "bitcoinsign.circle.fill")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(btcOrange)

            Text(drillTxHash == nil ? "BTC 本地深度解析" : "BTC 穿透解析")
                .font(.system(size: 14, weight: .bold))

            if drillTxHash != nil {
                Button {
                    drillTxHash = nil
                } label: {
                    HStack(spacing: 3) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 10, weight: .bold))
                        Text("返回主交易")
                            .font(.system(size: 11, weight: .semibold))
                    }
                    .foregroundStyle(Color.accentColor)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(Color.accentColor.opacity(0.12), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            let proto = inspection?.protocol ?? digest.protocolLabel
            if !proto.isEmpty {
                Text(proto)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(btcOrange)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(btcOrange.opacity(0.14), in: Capsule())
            }

            Spacer()

            if let info = inspection {
                if info.confirmed, let h = info.blockHeight {
                    HStack(spacing: 4) {
                        Circle().fill(greenTint).frame(width: 6, height: 6)
                        Text("#\(h)\(info.confirmations > 0 ? " · \(info.confirmations) 确认" : "")")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                            .foregroundStyle(greenTint)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(greenTint.opacity(0.13), in: Capsule())
                } else {
                    HStack(spacing: 4) {
                        Circle().fill(btcOrange).frame(width: 6, height: 6)
                        Text(info.rbfEnabled ? "Mempool · RBF" : "Mempool 未确认")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(btcOrange)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(btcOrange.opacity(0.14), in: Capsule())
                }
                if !info.sourceMirror.isEmpty {
                    Text(info.sourceMirror)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(.tertiary)
                }
            }

            Button {
                Task {
                    isLoading = true
                    await appState.loadBtcInspectionIfNeeded(txHash: activeTxHash, wallet: digest.payerWallet, force: true)
                    isLoading = false
                }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .rotationEffect(.degrees(isLoading ? 360 : 0))
            }
            .buttonStyle(.plain)
            .help("本地重新拉取链上最新状态与深度解析")
        }
    }

    // MARK: - Headline & Tags

    private func headlineBanner(_ info: BtcTxInspection) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(info.headline)
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(.primary)
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)

            if !info.tags.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(info.tags, id: \.self) { tag in
                            Text(tag)
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(tagColor(tag))
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2.5)
                                .background(tagColor(tag).opacity(0.13), in: Capsule())
                        }
                    }
                }
            }
        }
        .padding(11)
        .background(btcOrange.opacity(0.07), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(btcOrange.opacity(0.22), lineWidth: 1)
        )
    }

    private func tagColor(_ tag: String) -> Color {
        if tag.contains("0 平台费") || tag.contains("Wrap") || tag.contains("Mint") { return greenTint }
        if tag.contains("Split") || tag.contains("批量") || tag.contains("Swap") { return btcOrange }
        if tag.contains("RBF") { return .red }
        return .secondary
    }

    // MARK: - Key Metrics Grid

    private func metricsGrid(_ info: BtcTxInspection) -> some View {
        HStack(spacing: 8) {
            metricBox(
                title: "矿工费 / 费率",
                value: info.feeRateSatVb.map { "\(String(format: "%g", $0)) sat/vB" } ?? "—",
                sub: "\(info.feeSats) sats · \(info.vsize) vB",
                tint: btcOrange
            )
            metricBox(
                title: "该钱包净流向",
                value: "\(info.walletSummary.netBtc) BTC",
                sub: "\(info.totalInputs) 进 → \(info.totalOutputs) 出",
                tint: info.walletSummary.netBtc.hasPrefix("-") ? .primary : greenTint
            )
            if let bal = info.walletSummary.balanceBtc {
                metricBox(
                    title: "钱包实时余额",
                    value: "\(bal) BTC",
                    sub: info.walletSummary.txCount.map { "\($0) 笔历史\(info.walletSummary.mempoolTxCount ?? 0 > 0 ? " +\(info.walletSummary.mempoolTxCount!) 内存池" : "")" } ?? "",
                    tint: .accentColor
                )
            } else {
                metricBox(
                    title: "Witness / 脚本",
                    value: "\(info.witnessInfo.maxStackItems) 项",
                    sub: "\(info.witnessInfo.totalWitnessBytes) B\(info.witnessInfo.leafScriptBytes > 0 ? " · 叶 \(info.witnessInfo.leafScriptBytes) B" : "")",
                    tint: info.witnessInfo.deepScript ? .purple : .secondary
                )
            }
        }
    }

    private func metricBox(title: String, value: String, sub: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.system(size: 10, weight: .medium))
                .foregroundStyle(.secondary)
            Text(value)
                .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                .foregroundStyle(tint)
                .lineLimit(1)
            if !sub.isEmpty {
                Text(sub)
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }

    // MARK: - Alkanes Protostone Callstack

    private func alkanesCallstackSection(_ steps: [BtcTxInspection.AlkaneStep]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            sectionTitle("Alkanes Protostone 调用栈 (\(steps.count) 步)", icon: "bolt.horizontal.circle.fill", tint: btcOrange)
            ForEach(steps) { step in
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text("#\(step.index)")
                            .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(btcOrange, in: Capsule())
                        if !step.contract.isEmpty {
                            Text("合约 \(step.contract)")
                                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                                .foregroundStyle(Color.accentColor)
                        }
                        if !step.opcode.isEmpty {
                            Text("op \(step.opcode)")
                                .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1.5)
                                .background(Color.primary.opacity(0.07), in: Capsule())
                        }
                        Spacer()
                        if let ptr = step.pointer {
                            Text("ptr→#\(ptr)\(step.refund != nil ? " · ref→#\(step.refund!)" : "")")
                                .font(.system(size: 10, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                    }
                    Text(step.summary)
                        .font(.system(size: 12.5, weight: .semibold))
                        .textSelection(.enabled)
                    if !step.edicts.isEmpty {
                        ForEach(step.edicts, id: \.self) { ed in
                            HStack(spacing: 6) {
                                Text("Edict")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(.teal)
                                Text("\(ed.amount) \(ed.label) → output #\(ed.output)")
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    if !step.cellpack.isEmpty {
                        Text("Cellpack: [\(step.cellpack.joined(separator: ", "))]")
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.tertiary)
                            .textSelection(.enabled)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            }
        }
    }

    // MARK: - Runestone Section

    private func runestoneSection(_ rs: BtcTxInspection.Runestone) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            sectionTitle("Runestone 符文解码", icon: "diamond.fill", tint: .purple)
            VStack(alignment: .leading, spacing: 5) {
                if let e = rs.etching {
                    Text("部署新符文：\(e.name) \(e.symbol)")
                        .font(.system(size: 12.5, weight: .bold))
                    Text("公开铸造: \(e.terms ? "是" : "否") · 精度: \(e.divisibility)\(e.cap.map { " · 上限: \($0)" } ?? "")\(e.amount.map { " · 单次: \($0)" } ?? "")\(e.premine.map { " · 预挖: \($0)" } ?? "")")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(.secondary)
                }
                if let m = rs.mint {
                    HStack(spacing: 6) {
                        Text("Mint \(m.defaultAmount ?? "") \(m.symbol) \(m.name)")
                            .font(.system(size: 12.5, weight: .bold))
                        Text(m.id)
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button("复制 ID") { onCopyText(m.id, "Rune ID") }
                            .buttonStyle(.bordered)
                            .controlSize(.mini)
                    }
                }
                ForEach(rs.edicts, id: \.self) { ed in
                    HStack(spacing: 6) {
                        Text("转账 \(ed.symbol) \(ed.name) (\(ed.id))")
                            .font(.system(size: 11.5, weight: .semibold))
                        Text("×\(ed.amount) → out #\(ed.output)")
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.purple.opacity(0.06), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
        }
    }

    // MARK: - Ordinals Inscriptions (with inline PNG image + JSON/Text preview!)

    private func inscriptionsSection(_ list: [BtcTxInspection.Inscription]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            sectionTitle("Ordinals 铭文内容 (\(list.count))", icon: "photo.on.rectangle.angled", tint: .teal)
            ForEach(list.prefix(3)) { ins in
                HStack(alignment: .top, spacing: 12) {
                    if let b64 = ins.imageBase64, let data = Data(base64Encoded: b64), let nsImg = NSImage(data: data) {
                        Image(nsImage: nsImg)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 72, height: 72)
                            .background(Color.black.opacity(0.2), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 8, style: .continuous)
                                    .stroke(Color.teal.opacity(0.35), lineWidth: 1)
                            )
                    }
                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 6) {
                            Text(ins.contentTypeShort)
                                .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                .foregroundStyle(.teal)
                            if let sz = ins.pngSize {
                                Text(sz)
                                    .font(.system(size: 10.5, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                            Text("\(ins.bodySize) B")
                                .font(.system(size: 10.5, design: .monospaced))
                                .foregroundStyle(.secondary)
                            if let enc = ins.contentEncoding {
                                Text(enc)
                                    .font(.system(size: 10, design: .monospaced))
                                    .foregroundStyle(.orange)
                            }
                            if let mp = ins.metaprotocol {
                                Text("meta:\(mp)")
                                    .font(.system(size: 10, design: .monospaced))
                                    .foregroundStyle(.purple)
                            }
                        }
                        if let pretty = ins.jsonPretty ?? ins.textPreview {
                            Text(pretty)
                                .font(.system(size: 11.5, design: .monospaced))
                                .textSelection(.enabled)
                                .padding(8)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        }
                        if let parent = ins.parent {
                            Text("Parent: \(parent.prefix(20))…")
                                .font(.system(size: 10, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                    }
                }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.teal.opacity(0.06), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            }
        }
    }

    // MARK: - Transferred Assets (Ordinal Theory FIFO multi-hop provenance)

    private func transferredAssetsSection(_ list: [BtcTxInspection.TransferredAsset]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            sectionTitle("追溯到的链上资产（非 Mint · 原铭刻溯源）", icon: "sparkles.rectangle.stack", tint: .indigo)
            ForEach(list) { asset in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top, spacing: 12) {
                        if let b64 = asset.inscription?.imageBase64,
                           let data = Data(base64Encoded: b64),
                           let nsImg = NSImage(data: data) {
                            Image(nsImage: nsImg)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 84, height: 84)
                                .background(Color.black.opacity(0.22), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        .stroke(Color.indigo.opacity(0.45), lineWidth: 1)
                                )
                        }
                        VStack(alignment: .leading, spacing: 5) {
                            HStack(spacing: 6) {
                                Text("追溯 \(asset.hops) 跳")
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundStyle(.indigo)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.indigo.opacity(0.14), in: Capsule())
                                if let h = asset.originBlockHeight {
                                    Text("原铭刻 #\(h)")
                                        .font(.system(size: 10.5, design: .monospaced))
                                        .foregroundStyle(.secondary)
                                }
                                Text("vout #\(asset.voutIndex) · \(asset.sats) sats")
                                    .font(.system(size: 10.5, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                            Text(asset.summary)
                                .font(.system(size: 12.5, weight: .semibold))
                                .textSelection(.enabled)
                            if let insId = asset.inscriptionId {
                                HStack(spacing: 6) {
                                    Text("Inscription: \(insId.prefix(16))…\(insId.suffix(8))")
                                        .font(.system(size: 10.5, design: .monospaced))
                                        .foregroundStyle(.secondary)
                                        .textSelection(.enabled)
                                    Button {
                                        onCopyText("Inscription ID", insId)
                                    } label: {
                                        Image(systemName: "doc.on.doc")
                                            .font(.system(size: 10))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            if let pretty = asset.inscription?.jsonPretty ?? asset.inscription?.textPreview {
                                Text(pretty)
                                    .font(.system(size: 11.5, design: .monospaced))
                                    .textSelection(.enabled)
                                    .padding(8)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            }
                            if !asset.recipient.isEmpty {
                                Text("接收方: \(asset.recipient)")
                                    .font(.system(size: 10.5, design: .monospaced))
                                    .foregroundStyle(.secondary)
                                    .textSelection(.enabled)
                            }
                            Button {
                                drillTxHash = asset.originTxid
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "arrow.uturn.left.circle")
                                        .font(.system(size: 11))
                                    Text("穿透查看原铭刻交易 (\(asset.originTxid.prefix(10))…)")
                                        .font(.system(size: 11, weight: .semibold))
                                }
                                .foregroundStyle(.indigo)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.indigo.opacity(0.06), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .stroke(Color.indigo.opacity(0.22), lineWidth: 1)
                )
            }
        }
    }

    // MARK: - OP_RETURN Protocols (SHORD / CRC-20 / SATFLOW)

    private func opReturnSection(_ list: [BtcTxInspection.OpReturn]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            sectionTitle("OP_RETURN 协议载荷", icon: "doc.text.fill", tint: .accentColor)
            ForEach(list, id: \.self) { op in
                VStack(alignment: .leading, spacing: 5) {
                    Text("\(op.protocolName) · \(op.summary)")
                        .font(.system(size: 12, weight: .semibold))
                        .textSelection(.enabled)
                    if let pretty = op.jsonPretty {
                        Text(pretty)
                            .font(.system(size: 11, design: .monospaced))
                            .textSelection(.enabled)
                            .padding(8)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            }
        }
    }

    // MARK: - Commit <-> Reveal Lineage

    private func lineageSection(_ lineage: BtcTxInspection.Lineage) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            sectionTitle(
                lineage.role == "reveal" ? "父 Commit 血缘追溯（本地自动拉取）" : "Commit → Reveal 进度追踪",
                icon: "arrow.triangle.branch",
                tint: lineage.zeroPlatformFee ? greenTint : btcOrange
            )
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    Text(lineage.platformFeeLabel)
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(lineage.zeroPlatformFee ? greenTint : btcOrange)
                    if lineage.splitCount >= 5 {
                        Text("Split 1 拆 \(lineage.splitCount)")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                            .foregroundStyle(.teal)
                    }
                    if let rate = lineage.commitFeeRate {
                        Text("Commit \(String(format: "%g", rate)) sat/vB (\(lineage.commitFeeSats) sats)")
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(.secondary)
                    }
                }

                if lineage.role == "reveal", let parent = lineage.parentTxid {
                    HStack(spacing: 8) {
                        if let funder = lineage.funderAddress, !funder.isEmpty {
                            Text("真实出资方 \(AlertTextParser.abbreviate(funder, head: 8, tail: 6))")
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(.primary)
                                .help(funder)
                            Button("复制") { onCopyText(funder, "出资地址") }
                                .buttonStyle(.bordered).controlSize(.mini)
                        }
                        Spacer()
                        Button("穿透查看父 Commit") {
                            drillTxHash = parent
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(btcOrange)
                        .controlSize(.mini)
                    }
                } else if lineage.role == "commit" {
                    HStack(spacing: 8) {
                        Text("已 Reveal：\(lineage.revealedCount) / \(lineage.trackedOutputsCount)")
                            .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                        if let sum = lineage.firstRevealSummary {
                            Text("· \(sum)")
                                .font(.system(size: 11.5))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer()
                        if let firstRev = lineage.sampleRevealTxids.first {
                            Button("穿透查看 Reveal") {
                                drillTxHash = firstRev
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.teal)
                            .controlSize(.mini)
                        }
                    }
                    if let b64 = lineage.firstRevealImageBase64, let data = Data(base64Encoded: b64), let nsImg = NSImage(data: data) {
                        HStack(spacing: 8) {
                            Image(nsImage: nsImg)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 48, height: 48)
                                .background(Color.black.opacity(0.2), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                            Text("已自动拉取子 Reveal 铭文预览")
                                .font(.system(size: 11))
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
        }
    }

    // MARK: - Collapsible Annotated UTXO Flow

    private func utxoFlowSection(_ info: BtcTxInspection) -> some View {
        DisclosureGroup(isExpanded: $showUtxoFlow) {
            VStack(alignment: .leading, spacing: 8) {
                Text("输入 Inputs (\(info.totalInputs))")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.secondary)
                ForEach(info.inputs) { inp in
                    HStack(spacing: 6) {
                        Text("#\(inp.index)")
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.tertiary)
                            .frame(width: 24, alignment: .leading)
                        Text(inp.address.isEmpty ? "(coinbase/unknown)" : AlertTextParser.abbreviate(inp.address, head: 8, tail: 6))
                            .font(.system(size: 11, weight: inp.isActor ? .bold : .regular, design: .monospaced))
                            .foregroundStyle(inp.isActor ? btcOrange : .primary)
                            .help(inp.address)
                        Text(inp.scriptType)
                            .font(.system(size: 9.5, design: .monospaced))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text("\(inp.btc) BTC")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                        Text("(\(inp.sats))")
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.secondary)
                    }
                }

                Divider()

                Text("输出 Outputs (\(info.totalOutputs))")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.secondary)
                ForEach(info.outputs) { out in
                    HStack(spacing: 6) {
                        Text("#\(out.vout)")
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.tertiary)
                            .frame(width: 24, alignment: .leading)
                        Text(out.address.isEmpty ? "OP_RETURN" : AlertTextParser.abbreviate(out.address, head: 8, tail: 6))
                            .font(.system(size: 11, weight: out.isActor ? .bold : .regular, design: .monospaced))
                            .foregroundStyle(out.isActor ? btcOrange : .primary)
                            .help(out.address)
                        if !out.roleTag.isEmpty {
                            Text(out.roleTag)
                                .font(.system(size: 9.5, weight: .semibold))
                                .foregroundStyle(.teal)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1.5)
                                .background(Color.teal.opacity(0.12), in: Capsule())
                        }
                        Spacer()
                        Text(out.sats > 0 ? "\(out.btc) BTC" : "0 BTC")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                        if out.sats > 0 {
                            Text("(\(out.sats))")
                                .font(.system(size: 10, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .padding(.top, 8)
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "arrow.left.arrow.right.square")
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                Text("UTXO 资金流明细 (\(info.totalInputs) 进 → \(info.totalOutputs) 出)")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }

    // MARK: - Fallback Summary (when offline or error)

    private var fallbackSummary: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !digest.reasonNote.isEmpty {
                Text(digest.reasonNote)
                    .font(.system(size: 13, weight: .medium))
                    .textSelection(.enabled)
            }
            if let err = inspectError {
                Text(err)
                    .font(.system(size: 11))
                    .foregroundStyle(.orange)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }

    // MARK: - Explorer Toolbar

    private var explorerToolbar: some View {
        HStack(spacing: 7) {
            if !activeTxHash.isEmpty {
                btcLinkButton(title: "Mempool", icon: "waveform.path.ecg", tint: btcOrange) {
                    onOpenUrl("https://mempool.space/tx/\(activeTxHash)")
                }
                btcLinkButton(title: "Ordiscan", icon: "sparkles", tint: .teal) {
                    onOpenUrl("https://ordiscan.com/tx/\(activeTxHash)")
                }
                btcLinkButton(title: "Ordpool", icon: "tray.2", tint: .purple) {
                    onOpenUrl("https://ordpool.space/tx/\(activeTxHash)")
                }
                btcLinkButton(title: "UniSat", icon: "cube.transparent", tint: .accentColor) {
                    onOpenUrl("https://unisat.io/tx/\(activeTxHash)")
                }
            }
            let wAddr = inspection?.walletSummary.address.isEmpty == false ? inspection!.walletSummary.address : digest.payerWallet
            if !wAddr.isEmpty {
                btcLinkButton(title: "钱包资产", icon: "person.text.rectangle", tint: .secondary) {
                    onOpenUrl("https://ordiscan.com/address/\(wAddr)")
                }
            }
            Spacer(minLength: 0)
        }
    }

    private func sectionTitle(_ text: String, icon: String, tint: Color) -> some View {
        HStack(spacing: 5) {
            Image(systemName: icon)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(tint)
            Text(text)
                .font(.system(size: 11.5, weight: .bold))
                .foregroundStyle(.secondary)
        }
    }

    private func btcLinkButton(title: String, icon: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 10.5, weight: .semibold))
                Text(title)
                    .font(.system(size: 11, weight: .semibold))
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 8)
            .padding(.vertical, 5)
            .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
