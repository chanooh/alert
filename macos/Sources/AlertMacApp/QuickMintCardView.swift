import AlertCore
import SwiftUI

struct QuickMintCardView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem
    let digest: AlertSummaryDigest

    @State private var isAnalyzing = false
    @State private var isExecuting = false
    @State private var snapshot: MintAnalysisSnapshot?
    @State private var selectedGas: GasPreset = .fast
    @State private var burstHistory: [MintBurstTxResult] = []
    @State private var lastError: String?

    private let burstCounts = [1, 3, 5, 10]

    private var chainId: Int? {
        guard let chain = digest.chain, chain.isEvm else { return nil }
        return digest.chainId
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Header
            HStack(spacing: 8) {
                HStack(spacing: 5) {
                    Image(systemName: "wand.and.stars")
                        .font(.system(size: 12, weight: .bold))
                    Text("一键跟打 Mint")
                        .font(.system(size: 13.5, weight: .bold))
                }
                .foregroundStyle(.teal)

                if let snap = snapshot {
                    let fnText = !snap.methodSignature.isEmpty ? snap.methodSignature : snap.selector
                    if !fnText.isEmpty {
                        Text(fnText)
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2.5)
                            .background(Color.primary.opacity(0.07), in: Capsule())
                            .lineLimit(1)
                    }

                    let isFree = snap.valueWei == "0" || snap.valueFormatted == "0"
                    Text(isFree ? "Free Mint · 0 \(snap.nativeSymbol)" : "单笔 \(AlertAmountFormatter.compactDecimal(snap.valueFormatted)) \(snap.nativeSymbol)")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundStyle(isFree ? Color(red: 0.14, green: 0.72, blue: 0.40) : .orange)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2.5)
                        .background((isFree ? Color(red: 0.14, green: 0.72, blue: 0.40) : Color.orange).opacity(0.14), in: Capsule())
                }

                Spacer(minLength: 4)

                Picker("", selection: $selectedGas) {
                    ForEach(GasPreset.allCases) { preset in
                        Text(preset == .standard ? "1.0x" : preset == .fast ? "1.3x" : "1.8x").tag(preset)
                    }
                }
                .pickerStyle(.segmented)
                .fixedSize()
                .controlSize(.small)
                .help("Gas 档位：1.0x 标准 / 1.3x 快速 / 1.8x 抢跑")

                Button {
                    Task { await runAnalyze() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 11.5, weight: .semibold))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(isAnalyzing || isExecuting)
                .help("重新解析 Calldata 并模拟 eth_call")
            }

            // Status / Simulation Banner
            if isAnalyzing {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("正在分析原交易 Calldata 并使用主钱包模拟 eth_call…")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 2)
            } else if let snap = snapshot {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        if !snap.replayable {
                            Image(systemName: "xmark.shield.fill")
                                .foregroundStyle(.orange)
                            Text(snap.reason.isEmpty ? "当前交易不支持直接构造跟打" : snap.reason)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundStyle(.orange)
                        } else if snap.simOk {
                            Image(systemName: "checkmark.seal.fill")
                                .foregroundStyle(Color(red: 0.14, green: 0.72, blue: 0.40))
                            Text("eth_call 模拟通过")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(Color(red: 0.14, green: 0.72, blue: 0.40))
                            if !snap.estimatedGas.isEmpty {
                                Text("Gas ≈ \(snap.estimatedGas)")
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                        } else {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(.orange)
                            Text("模拟回滚：\(snap.simError.isEmpty ? "未知原因" : snap.simError)（可按需强打）")
                                .font(.system(size: 11.5, weight: .medium))
                                .foregroundStyle(.orange)
                                .lineLimit(2)
                        }
                        Spacer()
                        if let bal = snap.myNativeBalance {
                            Text("余额 \(bal) \(snap.nativeSymbol)")
                                .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                    }

                    if snap.replayable {
                        HStack(spacing: 8) {
                            if snap.replacedWalletCount > 0 {
                                Label("已自动将原钱包地址替换为你的主钱包", systemImage: "arrow.left.arrow.right")
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(Color.accentColor)
                            } else if snap.mode == "zero-arg" {
                                Label("无参直调（原样复放 selector + value）", systemImage: "bolt.fill")
                                    .font(.system(size: 11))
                                    .foregroundStyle(.secondary)
                            } else {
                                Label("静态参数直调（原样复放 calldata + value）", systemImage: "bolt.fill")
                                    .font(.system(size: 11))
                                    .foregroundStyle(.secondary)
                            }
                            if !snap.methodArgsSummary.isEmpty {
                                Text("参数：\(snap.methodArgsSummary)")
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                    }
                }

                // Burst Execution Buttons
                if snap.replayable {
                    HStack(spacing: 8) {
                        ForEach(burstCounts, id: \.self) { count in
                            Button {
                                Task { await fireMint(count: count) }
                            } label: {
                                HStack(spacing: 4) {
                                    if isExecuting {
                                        ProgressView().controlSize(.mini)
                                    } else {
                                        Image(systemName: count == 1 ? "bolt.fill" : "bolt.horizontal.fill")
                                            .font(.system(size: 11, weight: .bold))
                                    }
                                    Text(count == 1 ? "Mint ×1" : "连打 ×\(count)")
                                        .font(.system(size: 12.5, weight: .bold))
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(count == 1 ? .teal : (snap.simOk ? Color(red: 0.08, green: 0.56, blue: 0.54) : .orange))
                            .disabled(isExecuting || snap.analysisId.isEmpty)
                        }
                    }
                }
            }

            if let lastError, !lastError.isEmpty {
                Text(lastError)
                    .font(.system(size: 11.5))
                    .foregroundStyle(.red)
                    .textSelection(.enabled)
            }

            // Broadcasted Burst Results
            if !burstHistory.isEmpty {
                VStack(alignment: .leading, spacing: 5) {
                    Text("已广播记录 (\(burstHistory.count))")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)

                    ForEach(burstHistory) { row in
                        HStack(spacing: 8) {
                            Text("#\(row.index)")
                                .font(.system(size: 11, weight: .bold, design: .monospaced))
                                .foregroundStyle(.teal)
                            Text("nonce \(row.nonce)")
                                .font(.system(size: 10.5, design: .monospaced))
                                .foregroundStyle(.secondary)
                            Text(AlertTextParser.abbreviate(row.txHash, head: 10, tail: 8))
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(.primary)
                            Text(row.status == "pending" ? "已广播" : "失败")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(row.status == "pending" ? Color(red: 0.14, green: 0.72, blue: 0.40) : .red)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1.5)
                                .background((row.status == "pending" ? Color.green : Color.red).opacity(0.14), in: Capsule())
                            if !row.error.isEmpty {
                                Text(row.error)
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(.red)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Button {
                                MacSystemActions.copyToPasteboard(row.txHash)
                                appState.showToast("已复制 TxHash")
                            } label: {
                                Image(systemName: "doc.on.doc")
                                    .font(.system(size: 10.5))
                            }
                            .buttonStyle(.borderless)
                            if !row.explorerUrl.isEmpty {
                                Button {
                                    _ = MacSystemActions.openUrl(row.explorerUrl)
                                } label: {
                                    Image(systemName: "arrow.up.right.square")
                                        .font(.system(size: 10.5))
                                }
                                .buttonStyle(.borderless)
                            }
                        }
                        .padding(.horizontal, 9)
                        .padding(.vertical, 5)
                        .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 8))
                    }
                }
            }
        }
        .padding(14)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(Color.teal.opacity(0.32), lineWidth: 1.1)
        )
        .task(id: item.id) {
            selectedGas = appState.config.trade.defaultGas
            burstHistory = []
            lastError = nil
            await runAnalyze()
        }
    }

    private func runAnalyze() async {
        guard let cid = chainId, !digest.txHash.isEmpty else { return }
        isAnalyzing = true
        lastError = nil
        snapshot = await appState.analyzeMint(chainId: cid, txHash: digest.txHash, wallet: digest.payerWallet)
        isAnalyzing = false
    }

    private func fireMint(count: Int) async {
        guard let snap = snapshot, let cid = chainId, !snap.analysisId.isEmpty else { return }
        isExecuting = true
        lastError = nil
        let result = await appState.executeMint(analysisId: snap.analysisId, chainId: cid, count: count, gas: selectedGas)
        isExecuting = false
        if let err = result.error, !err.isEmpty {
            lastError = err
            appState.showToast("Mint 失败：\(err)")
        } else {
            burstHistory = result.results + burstHistory
            let okCount = result.results.filter { $0.status == "pending" }.count
            appState.showToast("已连发 \(okCount)/\(result.count) 笔 Mint 交易")
        }
    }
}
