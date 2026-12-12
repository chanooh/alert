import AlertCore
import AppKit
import Foundation
import UserNotifications

final class NotificationManager: NSObject, UNUserNotificationCenterDelegate, @unchecked Sendable {
    private let isAppBundle: Bool
    var onOpenAlert: (@MainActor (String) -> Void)?
    var onOpenUrl: (@MainActor (String) -> Void)?

    private static let categoryWithLink = "ALERT_WITH_LINK"
    private static let actionOpenLink = "OPEN_LINK"

    override init() {
        self.isAppBundle = Bundle.main.bundleURL.pathExtension == "app"
        super.init()
        if isAppBundle {
            let center = UNUserNotificationCenter.current()
            center.delegate = self
            let openAction = UNNotificationAction(
                identifier: Self.actionOpenLink,
                title: "打开链接",
                options: [.foreground]
            )
            let category = UNNotificationCategory(
                identifier: Self.categoryWithLink,
                actions: [openAction],
                intentIdentifiers: [],
                options: []
            )
            center.setNotificationCategories([category])
        }
    }

    func requestAuthorization() async -> Bool {
        guard isAppBundle else { return false }
        let center = UNUserNotificationCenter.current()
        return (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
    }

    func authorizationStatus() async -> UNAuthorizationStatus {
        guard isAppBundle else { return .notDetermined }
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        return settings.authorizationStatus
    }

    func post(item: AlertHistoryItem, playSound: Bool) {
        if isAppBundle {
            let content = UNMutableNotificationContent()
            if item.walletEvent != nil {
                let digest = AlertSummaryDigest.parse(item)
                let titleLabel = digest.actionKind == .generic ? item.title : digest.actionKind.label
                content.title = "[\(item.level.shortLabel)] \(titleLabel)"
                let flow = [digest.outLeg?.displayText, digest.inLeg?.displayText].compactMap { $0 }.joined(separator: " → ")
                content.body = String(([digest.chainDisplayName, digest.protocolLabel, digest.groups.joined(separator: " / "), flow, digest.reasonNote]
                    .filter { !$0.isEmpty }.joined(separator: "\n")).prefix(260))
            } else {
                content.title = "[\(item.level.shortLabel)] \(item.title)"
                content.body = String(item.message.prefix(260))
            }
            if playSound && item.level != .info {
                content.sound = .default
            }
            var userInfo: [AnyHashable: Any] = ["eventId": item.id]
            if let firstUrl = AlertTextParser.findUrls(in: item.message).first?.url {
                userInfo["firstUrl"] = firstUrl
                content.categoryIdentifier = Self.categoryWithLink
            }
            content.userInfo = userInfo

            let request = UNNotificationRequest(
                identifier: item.id,
                content: content,
                trigger: nil
            )
            UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
        } else if playSound && item.level != .info {
            DispatchQueue.main.async {
                NSSound(named: "Glass")?.play()
            }
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let info = response.notification.request.content.userInfo
        let eventId = info["eventId"] as? String
        let firstUrl = info["firstUrl"] as? String

        if response.actionIdentifier == Self.actionOpenLink, let firstUrl {
            await MainActor.run {
                self.onOpenUrl?(firstUrl)
                if let eventId { self.onOpenAlert?(eventId) }
            }
            return
        }

        if let eventId {
            await MainActor.run {
                self.onOpenAlert?(eventId)
            }
        }
    }
}
