import AppKit

final class App: NSObject, NSApplicationDelegate {
    private let model = Model()
    private let drags = DragWatcher()
    private var item: NSStatusItem!
    private var panel: PopupPanel!
    private var shortcut: Shortcut?
    private var outside: [Any] = []
    private var openedByDrag = false
    private var board: Timer?
    private var hidden = Date.distantPast

    func applicationDidFinishLaunching(_ notification: Notification) {
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        item.button?.target = self
        item.button?.action = #selector(clicked)
        item.button?.sendAction(on: [.leftMouseUp, .rightMouseUp])
        model.icon.button = item.button
        panel = PopupPanel(model)
        model.open = { [weak self] in self?.show() }
        model.isOpen = { [weak self] in self?.panel.isVisible ?? false }
        if let i = CommandLine.arguments.firstIndex(of: "--shots") { return Shots.take(model, panel, to: URL(fileURLWithPath: CommandLine.arguments[i + 1])) }
        model.start()
        shortcut = Shortcut { [weak self] in self?.model.sendClipFromAnywhere() }
        drags.near = { [weak self] in
            guard let self, self.model.now.paired != nil else { return }
            if !self.panel.isVisible { self.openedByDrag = true; self.show() }
            self.model.showsSettings = false
            self.model.drag = .near
        }
        drags.ended = { [weak self] in
            // The drop itself lands just after the button is released.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                guard let self else { return }
                let dropped = self.model.drag == .none
                self.model.drag = .none
                // After a drop it stays a moment, to show that it is on its way.
                if self.openedByDrag { DispatchQueue.main.asyncAfter(deadline: .now() + (dropped ? 2.5 : 0)) { if self.openedByDrag { self.hide() } } }
            }
        }
        drags.begin()
        offerSharing()
        // Somebody who starts it for the first time has nothing to look for in the menu bar yet.
        if model.settings.paired == nil { DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in self?.show() } }
    }

    /// macOS leaves new entries of the Share menu off until somebody turns them on.
    private func offerSharing() {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "", store = UserDefaults.standard
        guard let share = Bundle.main.builtInPlugInsURL?.appendingPathComponent("PassShare.appex"), store.string(forKey: "offeredSharing") != version + share.path else { return }
        store.set(version + share.path, forKey: "offeredSharing")
        DispatchQueue.global().async {
            for arguments in [["-a", share.path], ["-e", "use", "-i", "dev.fuachie.pass.share"]] {
                let tool = Process()
                tool.executableURL = URL(fileURLWithPath: "/usr/bin/pluginkit")
                tool.arguments = arguments
                try? tool.run()
                tool.waitUntilExit()
            }
        }
    }

    /// Starting it again shows it, because the icon can be hidden behind the notch.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows: Bool) -> Bool { show(front: true); return false }

    /// The Share menu sends through an address, see mac/Share.
    func application(_ application: NSApplication, open urls: [URL]) { urls.forEach { model.take($0) } }

    @objc private func clicked() {
        if NSApp.currentEvent?.type == .rightMouseUp { return menu() }
        openedByDrag = false
        // The same click may have closed it already, as one outside of it.
        if panel.isVisible { hide() } else if Date().timeIntervalSince(hidden) > 0.25 { show(front: true) }
    }

    private func menu() {
        hide()
        let menu = NSMenu()
        menu.addItem(withTitle: "Quit Pass", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "")
        item.menu = menu
        item.button?.performClick(nil)
        item.menu = nil
    }

    /// With `front` it takes the keyboard, so Escape closes it and switches look alive. Not while something is dragged.
    private func show(front: Bool = false) {
        guard let button = item.button, let window = button.window else { return }
        let icon = window.convertToScreen(button.convert(button.bounds, to: nil))
        // On more than one screen, open where the pointer is.
        let pointer = NSEvent.mouseLocation
        let screen = NSScreen.screens.first { NSMouseInRect(pointer, $0.frame, false) } ?? window.screen ?? NSScreen.main
        guard let area = screen?.visibleFrame else { return }
        let half = PopupView.width / 2
        let middle = area.minX...area.maxX ~= icon.midX ? icon.midX : area.maxX
        panel.anchor = NSPoint(x: min(max(middle, area.minX + half + 8), area.maxX - half - 8), y: area.maxY - 6)
        model.showsSettings = false
        model.readClip()
        model.openPairing()
        if front { panel.makeKeyAndOrderFront(nil) } else { panel.orderFrontRegardless() }
        button.highlight(true)
        guard outside.isEmpty else { return }
        outside = [NSEvent.addGlobalMonitorForEvents(matching: [.leftMouseDown, .rightMouseDown]) { [weak self] _ in self?.hide() },
                   NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
                       if event.keyCode == 53 { self?.hide(); return nil } // Escape
                       return event
                   }].compactMap { $0 }
        board = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in self?.model.readClip() }
    }

    private func hide() {
        panel.orderOut(nil)
        hidden = Date()
        item.button?.highlight(false)
        outside.forEach(NSEvent.removeMonitor)
        outside = []
        board?.invalidate()
        openedByDrag = false
        model.closePairing()
    }
}
