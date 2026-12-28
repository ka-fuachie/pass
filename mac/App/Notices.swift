import AppKit
import UserNotifications

/// Tells about what arrived while the popup is closed, with the Mac's own notifications.
final class Notices: NSObject, UNUserNotificationCenterDelegate {
    // Without an app around it, as in the checks, macOS has no notifications.
    private let center: UNUserNotificationCenter? = Bundle.main.bundleIdentifier == nil ? nil : UNUserNotificationCenter.current()

    override init() {
        super.init()
        center?.delegate = self
    }

    func ask() {
        center?.requestAuthorization(options: [.alert, .sound]) { allowed, error in
            if !allowed { Log.add("Notifications are off" + (error.map { ": \($0.localizedDescription)" } ?? "")) }
        }
    }

    func show(_ entry: Entry, _ title: String, sound: Bool) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = entry.kind == "image" ? "Image" : entry.label
        content.sound = sound ? .default : nil
        if entry.kind != "text", entry.kind != "image" { content.userInfo = ["link": entry.kind == "link" ? entry.text ?? "" : "", "files": entry.files.map(\.path)] }
        center?.add(UNNotificationRequest(identifier: entry.id, content: content, trigger: nil))
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        let info = response.notification.request.content.userInfo
        DispatchQueue.main.async {
            if let link = info["link"] as? String, isLink(link), let url = URL(string: link) { NSWorkspace.shared.open(url) }
            else if let files = info["files"] as? [String], !files.isEmpty { NSWorkspace.shared.activateFileViewerSelecting(files.map { URL(fileURLWithPath: $0) }) }
            done()
        }
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        done([.banner, .sound])
    }
}
