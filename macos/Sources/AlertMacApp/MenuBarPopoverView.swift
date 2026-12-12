import AlertCore
import AppKit
import SwiftUI

struct MenuBarPopoverView: View {
    @ObservedObject var appState: AppState
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Alert · Mac")
                        .font(.system(size: 14, weight: .bold))
                    Text(appState.mqttStatus.shortLabel)
                        .font(.system(size: 11.5))
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    if appState.isEffectivelySilent {
                        appState.setMuteNormal()
                    } else {
                        appState.setMuteTemporary(minutes: 30)
                    }
                } label: {
                    Label(
                        appState.isEffectivelySilent ? "恢复通知" : "静音 30m",
                        systemImage: appState.isEffectivelySilent ? "bell.fill" : "bell.slash"
                    )
                    .font(.system(size: 11.5))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
            .padding(12)

            Divider()

            if appState.history.isEmpty {
                VStack(spacing: 6) {
                    Image(systemName: "bell")
                        .font(.system(size: 24))
                        .foregroundStyle(.secondary)
                    Text("暂无最近告警")
                        .font(.system(size: 12.5))
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 36)
            } else {
                ScrollView {
                    LazyVStack(spacing: 6) {
                        ForEach(appState.history.prefix(8)) { item in
                            Button {
                                appState.selectAlert(item.id)
                                openWindow(id: "main")
                                NSApp.activate(ignoringOtherApps: true)
                            } label: {
                                HStack(alignment: .top, spacing: 8) {
                                    RoundedRectangle(cornerRadius: 2)
                                        .fill(item.level.style.accent)
                                        .frame(width: 3, height: 34)
                                    VStack(alignment: .leading, spacing: 2) {
                                        HStack {
                                            Text(item.title)
                                                .font(.system(size: 12.5, weight: item.read ? .medium : .bold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(1)
                                            Spacer()
                                            Text(AlertTextParser.formatRelativeTime(item.createdAt, nowMillis: appState.nowMillis))
                                                .font(.system(size: 10.5))
                                                .foregroundStyle(.secondary)
                                        }
                                        Text(item.message)
                                            .font(.system(size: 11.5))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .background(
                                    Color(nsColor: .controlBackgroundColor).opacity(item.read ? 0.5 : 1.0),
                                    in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(10)
                }
                .frame(maxHeight: 300)
            }

            Divider()

            HStack {
                Button("打开主窗口") {
                    openWindow(id: "main")
                    NSApp.activate(ignoringOtherApps: true)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)

                Button("本地测试") {
                    appState.sendLocalTest(level: .warning)
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                Spacer()

                Button("退出") {
                    NSApp.terminate(nil)
                }
                .buttonStyle(.borderless)
                .foregroundStyle(.secondary)
                .font(.system(size: 12))
            }
            .padding(12)
        }
        .frame(width: 350)
    }
}
