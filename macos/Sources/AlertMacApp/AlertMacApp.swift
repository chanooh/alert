import AppKit
import SwiftUI

final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        // Keep running in the menu bar when the main window is closed.
        false
    }
}

@main
struct AlertMacApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @StateObject private var appState = AppState()
    @Environment(\.openWindow) private var openWindow

    var body: some Scene {
        Window("Alert", id: "main") {
            MainWindowView(appState: appState)
                .frame(minWidth: 780, minHeight: 520)
                .onAppear {
                    appState.openMainWindowHandler = {
                        openWindow(id: "main")
                        NSApp.activate(ignoringOtherApps: true)
                    }
                }
        }
        .defaultSize(width: 1080, height: 700)
        .commands {
            CommandGroup(replacing: .appSettings) {
                Button("设置…") {
                    openWindow(id: "main")
                    NSApp.activate(ignoringOtherApps: true)
                    appState.showSettingsSheet = true
                }
                .keyboardShortcut(",", modifiers: .command)
            }
            CommandMenu("导航") {
                Button("通知列表") {
                    appState.activeWorkspace = .alerts
                }
                .keyboardShortcut("1", modifiers: .command)

                Button("交易 / 持仓") {
                    appState.activeWorkspace = .tradeDesk
                }
                .keyboardShortcut("2", modifiers: .command)

                Divider()

                Button("上一条告警") {
                    appState.selectRelative(offset: -1)
                }
                .keyboardShortcut(.upArrow, modifiers: .command)

                Button("下一条告警") {
                    appState.selectRelative(offset: 1)
                }
                .keyboardShortcut(.downArrow, modifiers: .command)

                Divider()

                Button("全部标为已读") {
                    appState.markAllRead()
                }
                .keyboardShortcut("e", modifiers: [.command, .shift])

                Button("重新连接 MQTT") {
                    appState.reconnectMqtt()
                }
                .keyboardShortcut("r", modifiers: .command)
            }
        }

        MenuBarExtra {
            MenuBarPopoverView(appState: appState)
        } label: {
            HStack(spacing: 3) {
                Image(systemName: menuBarIconName)
                if appState.unreadCount > 0 {
                    Text("\(min(appState.unreadCount, 99))")
                        .font(.system(size: 11, weight: .bold))
                }
            }
        }
        .menuBarExtraStyle(.window)
    }

    private var menuBarIconName: String {
        if appState.isEffectivelySilent {
            return "bell.slash.fill"
        }
        if appState.unreadCount > 0 {
            return "bell.badge.fill"
        }
        return "bell.fill"
    }
}
